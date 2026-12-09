package ide.bench;

import ide.AgentInvocation;
import ide.AgentProfile;
import ide.AgentRunner;
import ide.AppConfig;
import ide.GitClient;
import ide.RepoConfig;
import ide.RepoPathRules;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Fase 1 de la A2a: el modelo fuerte escribe, por tarea, un test nuevo que hoy falle y pase cuando la tarea
 * esté hecha. Corre en un worktree en commit.base, sin los ficheros del juez. De lo que deja el agente se
 * guardan, fuera del repo, los ficheros de test nuevos; lo demás se descarta y se apunta.
 */
final class StrongTestWriter {

    static final String WRITE_INSTRUCTION =
            "No cambies código de producción ni tests que ya existen. "
                    + "Escribe un test nuevo que hoy falle y que pase cuando la tarea esté hecha.";
    private static final int MAX_MESSAGE_CHARS = 400;

    private StrongTestWriter() {}

    /** Lo que se pide a la pasada de escribir. */
    record Request(String agent, String model, int timeoutSec, Double usdCap, boolean redo) {}

    /**
     * Escribe el test de cada tarea que lo necesite. Salta las ya escritas (salvo redo, o si fallaron por el
     * entorno) y para si el coste de la pasada supera el tope. Devuelve las fichas escritas en esta pasada.
     */
    static List<StrongTest> run(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            String benchName,
            Request request,
            BenchExecutor.RunOptions options,
            PrintStream out) throws IOException, InterruptedException {
        BenchExecutor.RunOptions opts = options == null ? BenchExecutor.RunOptions.DEFAULT : options;
        List<BenchTask> allTasks = BenchTask.loadAll(config.benchDir(benchName));
        if (allTasks.isEmpty()) {
            throw new IllegalArgumentException("El banco '" + benchName + "' no tiene tareas en " + config.benchDir(benchName));
        }
        List<BenchTask> tasks = BenchExecutor.filterTasks(allTasks, opts.taskFilter());
        for (BenchTask t : tasks) {
            StrongTest.requireTestFlag(t.oracleCmd());
        }
        String agent = BenchExecutor.normalizeAgentName(request.agent());
        AgentProfile profile = BenchExecutor.resolveAgentProfile(config, agent).withJsonOutput();
        Path tmpBase = (opts.tmpDir() != null ? opts.tmpDir() : config.homeDir().resolve("tmp"))
                .toAbsolutePath().normalize();
        long minFreeBytes = Math.round(opts.minFreeGib() * BenchRunGuard.GIB);
        long maxTmpBytes = opts.maxTmpMib() * BenchRunGuard.MIB;
        BenchRunGuard.checkFreeSpace(tmpBase, minFreeBytes);

        List<StrongTest> written = new ArrayList<>();
        double spentUsd = 0.0;
        for (BenchTask task : tasks) {
            Path taskDir = config.benchStrongTestsDir(benchName).resolve(task.id());
            if (!request.redo() && alreadyWritten(taskDir)) {
                out.printf("[%s] ya escrita (--rehacer la vuelve a pedir)%n", task.id());
                continue;
            }
            if (request.usdCap() != null && spentUsd > request.usdCap()) {
                out.printf(Locale.ROOT, "Tope de %.2f USD superado (acumulado %.4f USD): paro antes de [%s].%n",
                        request.usdCap(), spentUsd, task.id());
                break;
            }
            StrongTest strong = writeOne(config, repoStore, git, runner, benchName, task, agent, profile, request,
                    tmpBase, minFreeBytes, maxTmpBytes, taskDir, out);
            written.add(strong);
            spentUsd += strong.costUsd() == null ? 0.0 : strong.costUsd();
            out.printf(Locale.ROOT, "[%s] %s%n", task.id(), describe(strong));
        }
        return written;
    }

    private static boolean alreadyWritten(Path taskDir) throws IOException {
        return Files.isRegularFile(StrongTest.propertiesFile(taskDir)) && !StrongTest.load(taskDir).envFailure();
    }

    private static String describe(StrongTest s) {
        String cost = s.costUsd() == null ? "" : String.format(Locale.ROOT, " | $%.4f", s.costUsd());
        String head = s.envFailure() ? "ENTORNO (" + s.envFailureType() + ")"
                : s.files().isEmpty() ? "sin test nuevo" + (s.message().isEmpty() ? "" : ": " + s.message())
                : s.files().size() + " fichero(s) de test: " + String.join(",", s.files());
        return head + String.format(Locale.ROOT, " (%.2f s%s)%s", s.seconds(), cost,
                s.discarded().isEmpty() ? "" : " | descartado: " + String.join(",", s.discarded()));
    }

    private static StrongTest writeOne(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            String benchName,
            BenchTask task,
            String agent,
            AgentProfile profile,
            Request request,
            Path tmpBase,
            long minFreeBytes,
            long maxTmpBytes,
            Path taskDir,
            PrintStream out) throws IOException, InterruptedException {
        RepoConfig repo = repoStore.load(task.repoId());
        String model = BenchExecutor.firstNonBlank(request.model(), repo.model(), config.agentModel());
        String effort = BenchExecutor.firstNonBlank("", repo.effort(), config.agentEffort());
        int timeoutSec = request.timeoutSec() > 0 ? request.timeoutSec() : task.timeoutSec();
        String prompt = BenchExecutor.buildPrompt("", "", task.instruction(), WRITE_INSTRUCTION);

        BenchRunGuard.checkFreeSpace(tmpBase, minFreeBytes);
        String runId = "w-" + task.id() + "-" + UUID.randomUUID().toString().substring(0, 8);
        Path runTmp = BenchRunGuard.allocateRunTmp(tmpBase, runId);
        Map<String, String> extraEnv = BenchRunGuard.buildEnv(runTmp, runId);
        Path wt = BenchWorktree.newPath(config, "w-" + task.id());
        AtomicReference<Path> runDirRef = new AtomicReference<>();
        AtomicReference<Process> activeProcRef = new AtomicReference<>();
        BenchRunGuard.Watcher watcher = new BenchRunGuard.Watcher(runTmp, runId, wt, maxTmpBytes);
        long startNs = System.nanoTime();
        try {
            git.addDetachedWorktree(repo.path(), wt, task.baseCommit());
            git.commitAllBaseline(wt, "bench-base");
            AgentInvocation invocation = new AgentInvocation(repo.id(), "bench-test-" + task.id(), prompt, wt,
                    repo.javaHome(), profile, model, effort, repo.agent(), true, timeoutSec, 0, false, extraEnv);
            AgentRunner.RunResult agentRes = runner.execute(invocation, runDirRef::set, proc -> {
                activeProcRef.set(proc);
                watcher.setActiveProcess(proc);
            }, null);
            watcher.close();
            Path stdoutLog = agentRes.runDir().resolve("stdout.log");
            AgentUsage usage = AgentUsage.parse(agent, stdoutLog);
            BenchExecutor.EnvOutcome env = BenchExecutor.classifyEnvFailure(watcher.exceeded(), agentRes, usage, agent);

            List<String> files = new ArrayList<>();
            List<String> discarded = new ArrayList<>();
            sortChanges(wt, files, discarded);
            if (env.failure()) {
                discarded.addAll(files.stream().map(f -> "A:" + f).toList());
                files.clear();
            }
            deleteTree(taskDir);
            for (String rel : files) {
                Path target = StrongTest.filesDir(taskDir).resolve(rel);
                Files.createDirectories(target.getParent());
                Files.copy(wt.resolve(rel), target);
            }
            Optional<String> command = env.failure() ? Optional.empty() : StrongTest.command(task.oracleCmd(), files);
            double seconds = (System.nanoTime() - startNs) / 1_000_000_000.0;
            StrongTest strong = new StrongTest(task.id(), model, usage.costUsd(), seconds, usage.turns(),
                    usage.agentStatus(), env.failure(), env.type(), agentRes.runDir().toAbsolutePath().normalize().toString(),
                    finalMessage(stdoutLog), files, discarded, command.orElse(""), null, null, "", "", "");
            strong.save(taskDir);
            return strong;
        } finally {
            watcher.close();
            Process proc = activeProcRef.get();
            if (proc != null && proc.isAlive()) {
                ide.ProcessTree.kill(proc);
            }
            BenchRunGuard.killStrayProcesses(runId, runTmp, wt);
            long tmpBytes = BenchRunGuard.measureAndClean(runTmp, runDirRef.get(), watcher.peakBytes(), watcher.exceeded());
            out.printf(Locale.ROOT, "[%s] escribir tmp=%.2f MiB%s%n", task.id(), tmpBytes / (double) BenchRunGuard.MIB,
                    watcher.exceeded() ? " (tmp_excedido)" : "");
            git.removeWorktreeForce(repo.path(), wt);
        }
    }

    /** Los ficheros nuevos de test se guardan; todo lo demas que cambio el agente se descarta y se apunta. */
    private static void sortChanges(Path wt, List<String> files, List<String> discarded)
            throws IOException, InterruptedException {
        for (GitClient.StatusEntry e : GitClient.statusEntries(wt)) {
            boolean isNew = "??".equals(e.xy()) || e.xy().startsWith("A");
            if (isNew && RepoPathRules.isTestPath(e.path())) {
                files.add(e.path());
            } else {
                discarded.add(e.xy().strip() + ":" + e.path());
            }
        }
    }

    /** El mensaje final del agente (claude lo trae en «result»), cortado: dice por que no dejo test. */
    private static String finalMessage(Path stdoutLog) {
        try {
            if (!Files.isRegularFile(stdoutLog)) {
                return "";
            }
            List<String> lines = Files.readAllLines(stdoutLog, StandardCharsets.UTF_8).stream()
                    .filter(l -> !l.isBlank()).toList();
            for (int i = lines.size() - 1; i >= 0; i--) {
                Object result = BenchJson.parseObject(lines.get(i)).map(m -> m.get("result")).orElse(null);
                if (result instanceof String text) {
                    return text.length() <= MAX_MESSAGE_CHARS ? text : text.substring(0, MAX_MESSAGE_CHARS);
                }
            }
        } catch (IOException ignored) {
            // sin mensaje: la carpeta del run queda enlazada en la ficha
        }
        return "";
    }

    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
