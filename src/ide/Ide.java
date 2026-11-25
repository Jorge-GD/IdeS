package ide;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Ide {

    private static final DateTimeFormatter LIST_DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter PS_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public static void main(String[] args) {
        int code = run(args, System.in, System.out, System.err);
        System.exit(code);
    }

    static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        if (args == null || args.length == 0) {
            printUsage(out);
            return 1;
        }
        try {
            AppConfig config = AppConfig.load();
            RepoStore repoStore = new RepoStore(config);
            HandoffStore handoffStore = new HandoffStore(config);
            ChatStore chatStore = new ChatStore(config);
            GitClient git = new GitClient();
            AgentRunner runner = new AgentRunner(config);
            TaskRegistry registry = new TaskRegistry(config);
            TaskRunner taskRunner = new TaskRunner(config, registry);
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            Path cwd = Path.of("").toAbsolutePath().normalize();

            return switch (args[0]) {
                case "repo" -> handleRepo(args, repoStore, config, git, out, err);
                case "handoff" -> handleHandoff(args, config, repoStore, handoffStore, chatStore, git, runner, cwd, reader, out, err);
                case "ask" -> handleAsk(args, config, repoStore, handoffStore, chatStore, git, runner, cwd, reader, out, err);
                case "chat" -> handleChat(args, repoStore, chatStore, cwd, out, err);
                case "run" -> handleRun(args, config, repoStore, taskRunner, cwd, reader, out, err);
                case "ps" -> handlePs(registry, out);
                case "stop" -> handleStop(args, registry, out, err);
                case "tasks" -> handleTasks(args, config, repoStore, cwd, out, err);
                case "bench" -> ide.bench.BenchCommand.handle(args, config, repoStore, git, runner, out, err);
                case "serve" -> handleServe(args, config, cwd, out, err);
                case "-h", "--help", "help" -> {
                    printUsage(out);
                    yield 0;
                }
                default -> {
                    err.println("Comando desconocido: " + args[0]);
                    printUsage(err);
                    yield 1;
                }
            };
        } catch (IllegalArgumentException e) {
            err.println("Error: " + e.getMessage());
            return 1;
        } catch (Exception e) {
            err.println("Error interno: " + e.getMessage());
            return 1;
        }
    }

    private static int handleRepo(
            String[] args,
            RepoStore repoStore,
            AppConfig config,
            GitClient git,
            PrintStream out,
            PrintStream err) throws IOException {
        if (args.length < 2) {
            err.println("Uso: repo <add|list> ...");
            return 1;
        }
        return switch (args[1]) {
            case "add" -> {
                if (args.length < 4) {
                    err.println("Uso: repo add <id> <ruta> [--java-home X]");
                    yield 1;
                }
                String id = args[2];
                Path path = Path.of(args[3]);
                String javaHome = "";
                for (int i = 4; i < args.length; i++) {
                    if ("--java-home".equals(args[i])) {
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("Falta valor para --java-home");
                        }
                        javaHome = args[++i];
                    } else {
                        throw new IllegalArgumentException("Opción desconocida en repo add: " + args[i]);
                    }
                }
                RepoStore.AddResult added = repoStore.addWithDetection(id, path, javaHome);
                RepoConfig repo = added.repo();
                out.println("Repo '" + repo.id() + "' añadido: " + repo.path());
                RepoDetector.Detection d = added.detection();
                if (d.maven()) {
                    StringBuilder info = new StringBuilder("Detectado pom.xml");
                    if (!d.javaVersion().isBlank()) {
                        info.append(" | Java ").append(d.javaVersion());
                    }
                    if (!added.explicitJavaHome() && !d.detectedJavaHome().isBlank()) {
                        info.append(" -> javaHome=").append(d.detectedJavaHome());
                    }
                    if (d.springBoot()) {
                        info.append(" | Spring Boot (puerto ").append(d.port()).append(")");
                    }
                    out.println(info);
                    if (added.tasksPreexisted()) {
                        out.println("tareas.properties ya existía; no se ha sobrescrito.");
                    } else if (added.tasksWritten()) {
                        List<String> names = d.tasks().stream().map(TaskDefinition::name).toList();
                        out.println("Generado tareas.properties con: " + String.join(", ", names));
                    }
                }
                yield 0;
            }
            case "list" -> {
                List<RepoConfig> repos = repoStore.listAll();
                if (repos.isEmpty()) {
                    out.println("(sin repositorios registrados)");
                    yield 0;
                }
                for (RepoConfig repo : repos) {
                    Path handoff = config.handoffFile(repo.id());
                    long bytes = Files.isRegularFile(handoff) ? Files.size(handoff) : 0L;
                    Instant modified = Files.isRegularFile(handoff)
                            ? Files.getLastModifiedTime(handoff).toInstant()
                            : Instant.EPOCH;
                    String branch = git.currentBranch(repo.path());
                    out.printf("%s\t%s\t%s\t%d B\t%s%n",
                            repo.id(), repo.path(), branch, bytes, LIST_DATE.format(modified));
                }
                yield 0;
            }
            default -> {
                err.println("Subcomando repo desconocido: " + args[1]);
                yield 1;
            }
        };
    }

    private static int handleHandoff(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            HandoffStore handoffStore,
            ChatStore chatStore,
            GitClient git,
            AgentRunner runner,
            Path cwd,
            BufferedReader reader,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length < 2 || args.length > 3) {
            err.println("Uso: handoff <init|show|update|compact|history|link> [<id>]");
            return 1;
        }
        String action = args[1];
        if (!Set.of("init", "show", "update", "compact", "history", "link").contains(action)) {
            err.println("Subcomando handoff desconocido: " + action);
            return 1;
        }
        RepoConfig repo = args.length == 3
                ? repoStore.load(args[2])
                : repoStore.resolveFromDirectory(cwd);
        String id = repo.id();

        return switch (action) {
            case "show" -> {
                out.print(handoffStore.read(id));
                yield 0;
            }
            case "history" -> {
                List<Path> versions = handoffStore.listHistory(id);
                if (versions.isEmpty()) {
                    out.println("(sin versiones anteriores en history/)");
                } else {
                    for (Path version : versions) {
                        out.println(version.getFileName());
                    }
                }
                yield 0;
            }
            case "link" -> {
                String current = handoffStore.read(id);
                HandoffLinker.LinkResult result = new HandoffLinker().link(repo, current, git);
                out.println("Enlazado en: " + result.targetFile());
                if (result.addedToGitExclude()) {
                    out.println("Añadido a .git/info/exclude");
                }
                yield 0;
            }
            case "init" -> {
                String globalInstr = handoffStore.readGlobalInstructions();
                String repoInstr = handoffStore.readRepoInstructions(id);
                String current = handoffStore.read(id);
                String prompt = HandoffTemplate.initPrompt(globalInstr, repoInstr, current, config.handoffMaxBytes());
                AgentInvocation invocation = new AgentInvocation(
                        id,
                        "handoff-init",
                        prompt,
                        repo.path(),
                        repo.javaHome(),
                        config.agentProfile(),
                        firstNonBlank(repo.model(), config.agentModel()),
                        firstNonBlank(repo.effort(), config.agentEffort()),
                        repo.agent(),
                        false,
                        config.agentTimeoutSec(),
                        config.agentRetries()
                );
                AgentRunner.RunResult res = runner.execute(invocation);
                warnIfTruncated(res, err);
                if (!checkAgentSuccess(res, "handoff init", err)) {
                    yield 1;
                }
                handoffStore.reviewAndApply(
                        id, res.stdout(), res.runDir(), config.handoffMaxBytes(), git, reader, out, err);
                yield 0;
            }
            case "update" -> {
                String globalInstr = handoffStore.readGlobalInstructions();
                String repoInstr = handoffStore.readRepoInstructions(id);
                String current = handoffStore.read(id);
                String conversation = chatStore.formatForPrompt(id, config.chatTurns(), config.chatMaxBytes());
                String diffStat = git.diffStat(repo.path());
                String prompt = HandoffTemplate.updateFromChatPrompt(
                        globalInstr, repoInstr, current, conversation, diffStat, config.handoffMaxBytes());
                String effectiveModel = firstNonBlank(config.handoffModel(), repo.model(), config.agentModel());
                AgentInvocation invocation = new AgentInvocation(
                        id,
                        "handoff-update",
                        prompt,
                        repo.path(),
                        repo.javaHome(),
                        config.agentProfile(),
                        effectiveModel,
                        config.handoffEffort(),
                        "",
                        false,
                        config.agentTimeoutSec(),
                        config.agentRetries()
                );
                AgentRunner.RunResult res = runner.execute(invocation);
                warnIfTruncated(res, err);
                if (!checkAgentSuccess(res, "handoff update", err)) {
                    yield 1;
                }
                handoffStore.reviewAndApply(
                        id, res.stdout(), res.runDir(), config.handoffMaxBytes(), git, reader, out, err);
                yield 0;
            }
            case "compact" -> {
                String globalInstr = handoffStore.readGlobalInstructions();
                String repoInstr = handoffStore.readRepoInstructions(id);
                String current = handoffStore.read(id);
                int currentBytes = current.getBytes(StandardCharsets.UTF_8).length;
                String prompt = HandoffTemplate.compactPrompt(
                        globalInstr, repoInstr, current, currentBytes, config.handoffMaxBytes());
                String effectiveModel = firstNonBlank(config.handoffModel(), repo.model(), config.agentModel());
                AgentInvocation invocation = new AgentInvocation(
                        id,
                        "handoff-compact",
                        prompt,
                        repo.path(),
                        repo.javaHome(),
                        config.agentProfile(),
                        effectiveModel,
                        config.handoffEffort(),
                        "",
                        false,
                        config.agentTimeoutSec(),
                        config.agentRetries()
                );
                AgentRunner.RunResult res = runner.execute(invocation);
                warnIfTruncated(res, err);
                if (!checkAgentSuccess(res, "handoff compact", err)) {
                    yield 1;
                }
                handoffStore.reviewAndApply(
                        id, res.stdout(), res.runDir(), config.handoffMaxBytes(), git, reader, out, err);
                yield 0;
            }
            default -> {
                err.println("Subcomando handoff desconocido: " + action);
                yield 1;
            }
        };
    }

    private static int handleAsk(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            HandoffStore handoffStore,
            ChatStore chatStore,
            GitClient git,
            AgentRunner runner,
            Path cwd,
            BufferedReader reader,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        String cliModel = "";
        String cliEffort = "";
        boolean write = false;
        boolean noUpdate = false;
        List<String> positional = new ArrayList<>();
        boolean endOfOptions = false;

        for (int i = 1; i < args.length; i++) {
            String token = args[i];
            if (!endOfOptions && "--".equals(token)) {
                endOfOptions = true;
            } else if (!endOfOptions && "--model".equals(token)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("Falta valor para --model");
                }
                cliModel = args[++i];
            } else if (!endOfOptions && "--effort".equals(token)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("Falta valor para --effort");
                }
                cliEffort = args[++i];
            } else if (!endOfOptions && "--write".equals(token)) {
                write = true;
            } else if (!endOfOptions && "--no-update".equals(token)) {
                noUpdate = true;
            } else if (!endOfOptions && token.startsWith("--")) {
                throw new IllegalArgumentException("Opción desconocida en ask: " + token);
            } else {
                positional.add(token);
            }
        }

        if (positional.isEmpty() || positional.size() > 2) {
            err.println("Uso: ask [<id>] \"<tarea>\" [--model M] [--effort E] [--write] [--no-update]");
            return 1;
        }

        RepoConfig repo = positional.size() == 2
                ? repoStore.load(positional.get(0))
                : repoStore.resolveFromDirectory(cwd);
        String id = repo.id();
        String rawTask = positional.size() == 2 ? positional.get(1) : positional.get(0);

        SecretRedactor.Result redaction = SecretRedactor.redact(rawTask);
        if (redaction.hasRedactions()) {
            err.println("AVISO: Filtro de secretos: " + redaction.totalRedactions()
                    + " secreto(s) redactado(s) (" + redaction.summary() + ").");
        }
        String task = redaction.text();

        String globalInstr = handoffStore.readGlobalInstructions();
        String repoInstr = handoffStore.readRepoInstructions(id);
        String handoff = handoffStore.read(id);
        String conversation = chatStore.formatForPrompt(id, config.chatTurns(), config.chatMaxBytes());
        String model = firstNonBlank(cliModel, repo.model(), config.agentModel());
        String effort = firstNonBlank(cliEffort, repo.effort(), config.agentEffort());
        String diffBefore = git.diffStat(repo.path());

        AgentInvocation taskCall = new AgentInvocation(
                id,
                "ask",
                HandoffTemplate.askPrompt(globalInstr, repoInstr, handoff, conversation, task),
                repo.path(),
                repo.javaHome(),
                config.agentProfile(),
                model,
                effort,
                repo.agent(),
                write,
                config.agentTimeoutSec(),
                config.agentRetries()
        );

        AgentRunner.RunResult taskResult = runner.execute(taskCall);
        warnIfTruncated(taskResult, err);
        if (!checkAgentSuccess(taskResult, "ask", err)) {
            return 1;
        }
        out.print(taskResult.stdout());
        if (!taskResult.stdout().endsWith("\n")) {
            out.println();
        }

        SecretRedactor.Result replyRedaction = SecretRedactor.redact(taskResult.stdout());
        if (replyRedaction.hasRedactions()) {
            err.println("AVISO: Filtro de secretos en respuesta: " + replyRedaction.totalRedactions()
                    + " secreto(s) redactado(s) (" + replyRedaction.summary() + ").");
        }
        String safeReply = replyRedaction.text();

        chatStore.appendTurn(id, task, safeReply, config.chatTurns());

        if (noUpdate || "nunca".equals(config.handoffUpdate())) {
            return 0;
        }

        String diffAfter = git.diffStat(repo.path());
        boolean changedDuringTask = !diffAfter.equals(diffBefore);
        if ("auto".equals(config.handoffUpdate()) && !write && !changedDuringTask) {
            return 0;
        }

        String updatePrompt = HandoffTemplate.updatePrompt(
                globalInstr, repoInstr, handoff, task, safeReply, diffAfter, config.handoffMaxBytes());
        String updateModel = firstNonBlank(config.handoffModel(), model);

        AgentInvocation updateCall = new AgentInvocation(
                id,
                "handoff-update",
                updatePrompt,
                repo.path(),
                repo.javaHome(),
                config.agentProfile(),
                updateModel,
                config.handoffEffort(),
                "",
                false,
                config.agentTimeoutSec(),
                config.agentRetries()
        );
        AgentRunner.RunResult updateResult = runner.execute(updateCall);
        warnIfTruncated(updateResult, err);
        if (!checkAgentSuccess(updateResult, "actualización de handoff", err)) {
            err.println("AVISO: Falló la llamada para actualizar el handoff; el documento no cambia.");
            return 0;
        }
        handoffStore.reviewAndApply(
                id, updateResult.stdout(), updateResult.runDir(), config.handoffMaxBytes(), git, reader, out, err);
        return 0;
    }

    private static int handleChat(
            String[] args,
            RepoStore repoStore,
            ChatStore chatStore,
            Path cwd,
            PrintStream out,
            PrintStream err) throws IOException {
        if (args.length < 2 || args.length > 3 || !"new".equals(args[1])) {
            err.println("Uso: chat new [<id>]");
            return 1;
        }
        RepoConfig repo = args.length == 3
                ? repoStore.load(args[2])
                : repoStore.resolveFromDirectory(cwd);
        Path archived = chatStore.archiveAndReset(repo.id());
        if (archived != null) {
            out.println("Conversación archivada en " + archived.getFileName() + " y reiniciada para '" + repo.id() + "'.");
        } else {
            out.println("Conversación reiniciada para '" + repo.id() + "' (no había turnos previos).");
        }
        return 0;
    }

    private static int handleRun(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            TaskRunner taskRunner,
            Path cwd,
            BufferedReader reader,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        boolean noWait = false;
        boolean portAuto = false;
        List<String> positional = new ArrayList<>();
        boolean endOfOptions = false;

        for (int i = 1; i < args.length; i++) {
            String token = args[i];
            if (!endOfOptions && "--".equals(token)) {
                endOfOptions = true;
            } else if (!endOfOptions && "--no-wait".equals(token)) {
                noWait = true;
            } else if (!endOfOptions && "--port-auto".equals(token)) {
                portAuto = true;
            } else {
                positional.add(token);
            }
        }

        if (positional.isEmpty()) {
            err.println("Uso: run [<id>] <tarea> [--no-wait] [--port-auto] [args...]");
            return 1;
        }

        RepoConfig repo;
        String taskName;
        List<String> taskArgs;
        if (positional.size() == 1) {
            repo = repoStore.resolveFromDirectory(cwd);
            taskName = positional.get(0);
            taskArgs = List.of();
        } else {
            String first = positional.get(0);
            String second = positional.get(1);
            if (repoStore.exists(first)) {
                RepoConfig explicitRepo = repoStore.load(first);
                RepoConfig cwdRepo = repoStore.findByDirectory(cwd).orElse(null);
                if (cwdRepo != null
                        && hasTask(config, cwdRepo.id(), first)
                        && !hasTask(config, explicitRepo.id(), second)) {
                    repo = cwdRepo;
                    taskName = first;
                    taskArgs = positional.subList(1, positional.size());
                } else {
                    repo = explicitRepo;
                    taskName = second;
                    taskArgs = positional.subList(2, positional.size());
                }
            } else {
                RepoConfig cwdRepo = repoStore.findByDirectory(cwd).orElse(null);
                if (cwdRepo == null) {
                    throw new IllegalArgumentException(
                            "Repositorio no registrado '" + first + "' y el directorio actual no pertenece a ningún repositorio registrado: " + cwd);
                }
                repo = cwdRepo;
                taskName = first;
                taskArgs = positional.subList(1, positional.size());
            }
        }

        Map<String, TaskDefinition> catalog = TaskCatalog.load(config.tasksFile(repo.id()));
        if (catalog.isEmpty()) {
            throw new IllegalArgumentException("El repositorio '" + repo.id() + "' no tiene tareas definidas en tareas.properties");
        }
        return taskRunner.execute(repo, catalog, taskName, taskArgs, noWait, portAuto, reader, out, err);
    }

    private static boolean hasTask(AppConfig config, String repoId, String taskName) throws IOException {
        return TaskCatalog.load(config.tasksFile(repoId)).containsKey(taskName);
    }

    private static int handleTasks(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            Path cwd,
            PrintStream out,
            PrintStream err) throws IOException {
        if (args.length > 2) {
            err.println("Uso: tasks [<id>]");
            return 1;
        }
        RepoConfig repo = args.length == 2
                ? repoStore.load(args[1])
                : repoStore.resolveFromDirectory(cwd);
        String id = repo.id();
        Map<String, TaskDefinition> catalog = TaskCatalog.load(config.tasksFile(id));
        if (catalog.isEmpty()) {
            out.println("(sin tareas en tareas.properties)");
            return 0;
        }
        for (TaskDefinition task : catalog.values()) {
            StringBuilder line = new StringBuilder();
            line.append(task.name()).append('\t').append(task.kind());
            if (task.port() > 0) {
                line.append("\tport=").append(task.port());
            }
            if (!task.dir().isBlank()) {
                line.append("\tdir=").append(task.dir());
            }
            if (!task.defaultArgs().isEmpty()) {
                line.append("\targs.default=").append(String.join(" ", task.defaultArgs()));
            }
            if (!task.env().isEmpty()) {
                line.append("\tenv=").append(task.env().keySet());
            }
            if (!task.filter().isBlank()) {
                line.append("\tfilter=").append(task.filter());
            }
            if (task.hasSteps()) {
                line.append("\tsteps=").append(String.join(",", task.steps()));
            } else {
                line.append('\t').append(task.cmd());
            }
            out.println(line);
        }
        return 0;
    }

    private static int handlePs(TaskRegistry registry, PrintStream out) throws IOException {
        List<TaskRegistry.RunningTask> active = registry.listActive();
        out.println("== Tareas y servicios de IdeFalso ==");
        if (active.isEmpty()) {
            out.println("(ninguno activo)");
        } else {
            for (TaskRegistry.RunningTask t : active) {
                String portStr = t.port() > 0 ? Integer.toString(t.port()) : "-";
                String since = t.startedAt().equals(Instant.EPOCH) ? "-" : PS_TIME.format(t.startedAt());
                out.printf("%s\t%s\t%s\tPID=%d\tport=%s\tdesde=%s%n",
                        t.repo(), t.task(), t.kind(), t.pid(), portStr, since);
            }
        }

        Set<Long> managed = registry.managedPids(active);
        List<ProcessInspector.ExternalProcess> external = ProcessInspector.listExternalJavaProcesses(managed);
        out.println("== Otros procesos Java ==");
        if (external.isEmpty()) {
            out.println("(ninguno)");
        } else {
            for (ProcessInspector.ExternalProcess p : external) {
                String since = p.startedAt().equals(Instant.EPOCH) ? "-" : PS_TIME.format(p.startedAt());
                out.printf("PID=%d\tdesde=%s\t%s%n", p.pid(), since, p.commandLine());
            }
        }
        return 0;
    }

    private static int handleStop(
            String[] args,
            TaskRegistry registry,
            PrintStream out,
            PrintStream err) throws IOException {
        if (args.length < 3) {
            err.println("Uso: stop <id> <tarea>");
            return 1;
        }
        String id = args[1];
        String taskName = args[2];
        RepoConfig.validateId(id);

        List<TaskRegistry.RunningTask> matches = registry.findByRepoAndTask(id, taskName);
        if (matches.isEmpty()) {
            err.println("No hay ninguna tarea activa para " + id + ":" + taskName);
            return 1;
        }
        for (TaskRegistry.RunningTask entry : matches) {
            ProcessHandle.of(entry.pid()).ifPresent(ProcessTree::kill);
            registry.unregister(entry);
            out.println("Detenido " + id + ":" + taskName + " (PID " + entry.pid() + ").");
        }
        return 0;
    }

    private static int handleServe(
            String[] args,
            AppConfig config,
            Path cwd,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        boolean openBrowser = false;
        boolean aotTrain = false;
        for (int i = 1; i < args.length; i++) {
            if ("--open".equals(args[i])) {
                openBrowser = true;
            } else if ("--aot-train".equals(args[i])) {
                aotTrain = true;
            } else {
                throw new IllegalArgumentException("Opción desconocida en serve: " + args[i]);
            }
        }
        if (aotTrain) {
            return runServeAotTrain(config, err);
        }
        return new ide.server.IdeServer(config).runBlocking(openBrowser, out, err);
    }

    private static int runServeAotTrain(AppConfig config, PrintStream err) throws IOException, InterruptedException {
        CompletableFuture<String> urlFuture = new CompletableFuture<>();
        CompletableFuture<Integer> exitFuture = new CompletableFuture<>();
        PrintStream captureOut = new PrintStream(new LineDetectStream(urlFuture), true, StandardCharsets.UTF_8);
        Thread serverThread = Thread.ofPlatform().name("idefalso-aot-train").start(() -> {
            try {
                exitFuture.complete(new ide.server.IdeServer(config).runBlocking(false, captureOut, err));
            } catch (Throwable t) {
                urlFuture.completeExceptionally(t);
                exitFuture.completeExceptionally(t);
            }
        });

        try {
            String line = urlFuture.get(10, TimeUnit.SECONDS);
            Matcher m = Pattern.compile("http://127\\.0\\.0\\.1:(\\d+)/\\?token=([0-9a-fA-F]+)").matcher(line);
            if (!m.find()) {
                throw new IllegalStateException("URL inesperada en --aot-train: " + line);
            }
            int port = Integer.parseInt(m.group(1));
            String token = m.group(2);
            exerciseAotTrainRoutes(port, token);
            return 0;
        } catch (TimeoutException | ExecutionException e) {
            throw new IOException("Fallo entrenando AOT del servidor: " + e.getMessage(), e);
        } finally {
            serverThread.interrupt();
            serverThread.join(5_000L);
        }
    }

    private static void exerciseAotTrainRoutes(int port, String token) throws IOException {
        String setCookie = trainHttpGet(port, "/?token=" + token, null);
        String cookie = setCookie == null ? "" : setCookie.split(";", 2)[0].trim();
        trainHttpGet(port, "/api/repos", null);
        for (String path : List.of(
                "/",
                "/web/styles.css",
                "/web/core.js",
                "/web/app.js",
                "/api/repos",
                "/api/status",
                "/api/guardian/status")) {
            trainHttpGet(port, path, cookie);
        }
    }

    private static String trainHttpGet(int port, String path, String cookie) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            socket.setSoTimeout(3000);
            StringBuilder req = new StringBuilder();
            req.append("GET ").append(path).append(" HTTP/1.1\r\n");
            req.append("Host: 127.0.0.1:").append(port).append("\r\n");
            if (cookie != null && !cookie.isEmpty()) {
                req.append("Cookie: ").append(cookie).append("\r\n");
            }
            req.append("Connection: close\r\n\r\n");
            OutputStream os = socket.getOutputStream();
            os.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
            os.flush();
            String raw = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
            Matcher m = Pattern.compile("(?im)^Set-Cookie:\\s*([^\\r\\n]+)$").matcher(raw);
            return m.find() ? m.group(1).trim() : null;
        }
    }

    private static final class LineDetectStream extends OutputStream {
        private final CompletableFuture<String> urlFuture;
        private final ByteArrayOutputStream lineBuf = new ByteArrayOutputStream();

        LineDetectStream(CompletableFuture<String> urlFuture) {
            this.urlFuture = urlFuture;
        }

        @Override
        public void write(int b) {
            if (b == '\n') {
                String line = lineBuf.toString(StandardCharsets.UTF_8);
                lineBuf.reset();
                if (!urlFuture.isDone() && line.contains("http://127.0.0.1:")) {
                    urlFuture.complete(line);
                }
            } else if (b != '\r') {
                lineBuf.write(b);
            }
        }
    }

    private static void warnIfTruncated(AgentRunner.RunResult res, PrintStream err) {
        if (res.stdoutTruncated()) {
            err.println("AVISO: La salida del agente (" + res.stdoutBytes()
                    + " B) superó 2 MB y se recortó en memoria; salida completa en "
                    + res.runDir().resolve("stdout.log"));
        }
    }

    private static boolean checkAgentSuccess(AgentRunner.RunResult res, String label, PrintStream err) {
        if (res.timedOut() || res.exitCode() != 0) {
            var classified = AgentErrorClassifier.classify(res);
            if (classified.isPresent()) {
                err.println(classified.get().formatMessage());
                return false;
            }
        }
        if (res.timedOut()) {
            err.println("Error en " + label + ": " + res.stderr().trim());
            return false;
        }
        if (res.exitCode() != 0) {
            err.println("Error en " + label + " (código " + res.exitCode() + "): " + res.stderr().trim());
            return false;
        }
        return true;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static void printUsage(PrintStream out) {
        out.println("""
                Uso: Ide <comando>
                  repo add <id> <ruta> [--java-home X]
                  repo list
                  handoff init [<id>]
                  handoff show [<id>]
                  handoff update [<id>]
                  handoff compact [<id>]
                  handoff history [<id>]
                  handoff link [<id>]
                  ask [<id>] "<tarea>" [--model M] [--effort E] [--write] [--no-update]
                  chat new [<id>]
                  run [<id>] <tarea> [--no-wait] [--port-auto] [args...]
                  ps
                  stop <id> <tarea>
                  tasks [<id>]
                  bench <new|run|report> ...
                  serve [--open] [--aot-train]""");
    }
}
