package ide.server;

import ide.AgentErrorClassifier;
import ide.AgentMetrics;
import ide.AgentRunner;
import ide.AgentWorkflow;
import ide.AppConfig;
import ide.ArregloService;
import ide.ChatStore;
import ide.EscrituraLock;
import ide.FotoStore;
import ide.GitClient;
import ide.HandoffStore;
import ide.ProcessTree;
import ide.RepoConfig;
import ide.SecretRedactor;
import ide.SkillCatalog;
import ide.TaskRegistry;
import ide.TaskRunner;
import ide.UltimoStore;
import ide.VeredictoService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Orquesta llamadas asincronas al agente (una por repo a la vez), lectura incremental de stdout.log
 * y propuestas pendientes de handoff sin consola.
 */
public final class AgentSessionManager {

    public static final class BusyException extends RuntimeException {
        public BusyException(String message) {
            super(message);
        }
    }

    public record AskLaunch(
            String runId, String repoId, int redactions, String fotoId, String fotoWarning, ArregloService.Plan plan) {
        public AskLaunch(String runId, String repoId, int redactions, String fotoId, String fotoWarning) {
            this(runId, repoId, redactions, fotoId, fotoWarning, null);
        }

        public AskLaunch(String runId, String repoId, int redactions) {
            this(runId, repoId, redactions, "", "", null);
        }
    }

    public record OutputSnapshot(
            String runId,
            String repoId,
            String status,
            boolean done,
            int exitCode,
            boolean timedOut,
            LogTailReader.Chunk chunk,
            int replyRedactions,
            String handoffStatus,
            boolean handoffPending,
            String handoffError,
            AgentMetrics metrics,
            ArregloService.Resultado arreglo) {}

    public record PendingProposal(
            String repoId,
            String runId,
            String proposedContent,
            String diff,
            Path runDir,
            int removedTrampas,
            int removedDecisiones,
            boolean replacedPrevious,
            String notice) {}

    public record ContextSnapshot(
            String repoId,
            String model,
            String effort,
            String defaultSkill,
            String writeDefaultSkill,
            List<String> availableModels,
            List<String> availableEfforts,
            String globalInstructions,
            String globalUpdatedAt,
            String repoInstructions,
            String repoInstructionsUpdatedAt,
            String handoff,
            String handoffUpdatedAt,
            String tasksContent,
            String tasksUpdatedAt,
            List<ChatStore.Turn> chat,
            boolean pendingHandoff) {}

    public record DocSaveResult(String kind, String content, String updatedAt) {}

    public record CancelResult(String runId, String repoId, boolean cancelled, List<Long> pids) {}

    public static final class AskRun {
        final String runId;
        final String repoId;
        private String status = "running";
        private boolean done;
        volatile int exitCode;
        volatile boolean timedOut;
        volatile Path stdoutLog;
        volatile int replyRedactions;
        volatile AgentMetrics metrics = AgentMetrics.empty();
        volatile ArregloService.Resultado arreglo;
        private String handoffStatus = "NONE";
        private boolean handoffPending;
        private String handoffError = "";
        private boolean cancelRequested;
        volatile Thread workerThread;
        private Process activeProcess;

        public AskRun(String runId, String repoId) {
            this.runId = runId;
            this.repoId = repoId;
        }

        public synchronized boolean requestCancel() {
            if (done) {
                return false;
            }
            this.cancelRequested = true;
            this.status = "cancelled";
            this.handoffStatus = "SKIPPED";
            this.handoffPending = false;
            if (this.handoffError == null || this.handoffError.isBlank()) {
                this.handoffError = "Cancelado por el usuario";
            }
            return true;
        }

        public synchronized boolean transition(
                String newStatus,
                String newHandoffStatus,
                String newHandoffError,
                Boolean newHandoffPending) {
            if (cancelRequested || "cancelled".equals(status)) {
                return false;
            }
            if (newStatus != null) {
                this.status = newStatus;
            }
            if (newHandoffStatus != null) {
                this.handoffStatus = newHandoffStatus;
            }
            if (newHandoffError != null) {
                this.handoffError = newHandoffError;
            }
            if (newHandoffPending != null) {
                this.handoffPending = newHandoffPending;
            }
            return true;
        }

        public synchronized void markDone() {
            this.done = true;
        }

        public synchronized boolean isDone() {
            return done;
        }

        public synchronized String status() {
            return status;
        }

        public synchronized String handoffStatus() {
            return handoffStatus;
        }

        public synchronized String handoffError() {
            return handoffError;
        }

        public synchronized boolean handoffPending() {
            return handoffPending;
        }

        public synchronized boolean isCancelRequested() {
            return cancelRequested;
        }

        void attachProcess(Process process) {
            boolean shouldKill;
            synchronized (this) {
                this.activeProcess = process;
                shouldKill = this.cancelRequested && process != null;
            }
            if (shouldKill) {
                ProcessTree.kill(process);
            }
        }

        synchronized void clearProcess(Process process) {
            if (this.activeProcess == process) {
                this.activeProcess = null;
            }
        }

        synchronized Process currentProcess() {
            return activeProcess;
        }
    }

    private final AppConfig config;
    private final HandoffStore handoffStore;
    private final ChatStore chatStore;
    private final SkillCatalog skillCatalog;
    private final AgentWorkflow workflow;
    private final ArregloService arreglo;
    private final GitWorkspaceService gitWorkspaceService;
    private final GitClient git;
    private final AtomicLong seq = new AtomicLong();
    private final ConcurrentHashMap<String, AskRun> activeByRepo = new ConcurrentHashMap<>();
    private final RunRetention<AskRun> runs = new RunRetention<>(AskRun::isDone);
    private final ConcurrentHashMap<String, PendingProposal> pendingByRepo = new ConcurrentHashMap<>();
    private final UltimoStore ultimoStore;

    public AgentSessionManager(
            AppConfig config,
            HandoffStore handoffStore,
            ChatStore chatStore,
            GitClient git,
            AgentRunner runner) {
        this(config, handoffStore, chatStore, git, runner, null);
    }

    public AgentSessionManager(
            AppConfig config,
            HandoffStore handoffStore,
            ChatStore chatStore,
            GitClient git,
            AgentRunner runner,
            GitWorkspaceService gitWorkspaceService) {
        this.config = config;
        this.ultimoStore = new UltimoStore(config);
        this.handoffStore = handoffStore;
        this.chatStore = chatStore;
        this.skillCatalog = new SkillCatalog(config);
        this.workflow = new AgentWorkflow(config, handoffStore, chatStore, git, runner);
        this.arreglo = new ArregloService(config,
                new VeredictoService(config, new FotoStore(config), new TaskRunner(config, new TaskRegistry(config))));
        this.gitWorkspaceService = gitWorkspaceService;
        this.git = git;
    }

    /** La respuesta con el ultimo resultado de una tarea de escritura de este repo (de la ventana o de la orden); vacio si no hay, o si se descarto, se cerro o salio otra tarea. */
    public Optional<String> ultimo(String repoId) throws IOException {
        return ultimoStore.read(repoId);
    }

    /** Borra el ultimo resultado (cerrar la tarjeta, descartar todo, cerrar la tarea). */
    public void olvidarUltimo(String repoId) throws IOException {
        ultimoStore.forget(repoId);
    }

    public List<SkillCatalog.SkillInfo> listSkills() throws IOException {
        return skillCatalog.listAll();
    }

    public AskLaunch startAsk(
            RepoConfig repo,
            String rawTask,
            boolean write,
            String reqModel,
            String reqEffort,
            boolean noUpdate) throws IOException {
        return startAsk(repo, rawTask, write, reqModel, reqEffort, "", noUpdate);
    }

    public AskLaunch startAsk(
            RepoConfig repo,
            String rawTask,
            boolean write,
            String reqModel,
            String reqEffort,
            String reqSkill,
            boolean noUpdate) throws IOException {
        return startAsk(repo, rawTask, write, reqModel, reqEffort, reqSkill, noUpdate, "", false, false);
    }

    /**
     * test, lanzarIgual y reintentar activan «Arreglar con el test que decide»; en modo escritura sin test
     * el resultado sale como SIN_TEST con su aviso. Con reintentar la tarea sale del intento anterior.
     * {@code test == null} es que no se pidió ninguno; un test vacío o en blanco es un error de uso, como en la orden.
     */
    public AskLaunch startAsk(
            RepoConfig repo,
            String rawTask,
            boolean write,
            String reqModel,
            String reqEffort,
            String reqSkill,
            boolean noUpdate,
            String test,
            boolean lanzarIgual,
            boolean reintentar) throws IOException {
        if (test != null && test.isBlank()) {
            throw new ArregloService.UsageException(ArregloService.TEST_VACIO);
        }
        boolean writeMode = write || reintentar;
        if (!reintentar && (rawTask == null || rawTask.isBlank())) {
            throw new IllegalArgumentException("El cuerpo con la tarea esta vacio");
        }
        if (!writeMode && ((test != null && !test.isBlank()) || lanzarIgual)) {
            throw new ArregloService.UsageException("test y lanzarIgual solo valen con write=true (modo --write)");
        }
        String effectiveSkill = SkillCatalog.resolveEffectiveSkill(repo, writeMode, reqSkill, config);
        SkillCatalog.SkillSelection skillSelection = skillCatalog.resolveById(effectiveSkill);

        String runId = "ask-" + seq.incrementAndGet() + "-" + Long.toHexString(System.nanoTime());
        AskRun run = new AskRun(runId, repo.id());

        AskRun prevActive = activeByRepo.putIfAbsent(repo.id(), run);
        if (prevActive != null) {
            throw new BusyException("Ya hay un ask en curso para el repositorio '" + repo.id() + "' (runId=" + prevActive.runId + ")");
        }

        EscrituraLock escritura = null;
        try {
            // Una tarea de escritura por repo a la vez, tambien frente a la orden: el cerrojo es de fichero.
            if (writeMode) {
                escritura = EscrituraLock.acquire(config.escrituraLockFile(repo.id()), repo.id());
            }
            ArregloService.Plan plan = writeMode
                    ? arreglo.plan(repo, new ArregloService.Peticion(rawTask, test == null ? "" : test, lanzarIgual, reintentar))
                    : null;
            String task = plan == null ? rawTask : plan.tarea();
            // Con test, la foto se saca tras pasar el test por primera vez (si ya pasa, no se gasta nada).
            boolean prepareAfterPrecheck = plan != null && !plan.test().isEmpty();
            AgentWorkflow.PreparedAsk prepared = null;
            int redactions;
            if (prepareAfterPrecheck) {
                redactions = SecretRedactor.redact(task).totalRedactions();
            } else {
                prepared = workflow.prepareAsk(
                        repo, task, skillSelection, reqModel, reqEffort, writeMode, noUpdate, runId);
                run.metrics = new AgentMetrics(
                        0L, prepared.model(), prepared.effort(), prepared.skillId(),
                        null, null, null, null, null, null, null, null);
                redactions = prepared.inputRedaction().totalRedactions();
            }
            if (plan != null) {
                run.arreglo = ArregloService.Resultado.enCurso(plan);
            }
            runs.register(runId, run);

            AgentWorkflow.PreparedAsk preparedNow = prepared;
            AskLauncher launcher = (tail, hooks) -> {
                AgentWorkflow.PreparedAsk p = preparedNow != null ? preparedNow : workflow.prepareAsk(
                        repo, task, skillSelection, reqModel, reqEffort, writeMode, noUpdate, runId, tail);
                return workflow.executeAsk(p, hooks);
            };
            EscrituraLock held = escritura;
            if (plan != null) {
                olvidarUltimo(repo.id());
            }
            Thread.startVirtualThread(() -> executeAskAsync(run, repo, plan, launcher, held));

            ide.FotoStore.CaptureOutcome fo = prepared == null ? null : prepared.fotoOutcome();
            String fotoId = (fo != null && fo.captured()) ? fo.fotoId() : "";
            String fotoWarning = (fo != null && fo.warning() != null) ? fo.warning() : "";
            return new AskLaunch(runId, repo.id(), redactions, fotoId, fotoWarning, plan);
        } catch (RuntimeException | IOException e) {
            if (escritura != null) {
                escritura.close();
            }
            activeByRepo.remove(repo.id(), run);
            runs.remove(runId);
            throw e;
        }
    }

    /** Si hay una tarea de escritura en curso en el repo, de esta ventana, de otra o de `ide ask --write`: el cerrojo real. */
    public boolean escrituraEnCurso(RepoConfig repo) throws IOException {
        return EscrituraLock.enCurso(config.escrituraLockFile(repo.id()));
    }

    public AskLaunch startHandoffUpdate(RepoConfig repo) throws IOException {
        String runId = "handoff-" + seq.incrementAndGet() + "-" + Long.toHexString(System.nanoTime());
        AskRun run = new AskRun(runId, repo.id());

        AskRun prevActive = activeByRepo.putIfAbsent(repo.id(), run);
        if (prevActive != null) {
            throw new BusyException("Ya hay una tarea de agente en curso para el repositorio '" + repo.id() + "' (runId=" + prevActive.runId + ")");
        }

        runs.register(runId, run);
        olvidarUltimo(repo.id());
        Thread.startVirtualThread(() -> executeHandoffUpdateAsync(run, repo));
        return new AskLaunch(runId, repo.id(), 0);
    }

    public OutputSnapshot readOutput(String runId, long offset, int maxBytes) throws IOException {
        AskRun run = runs.get(runId);
        if (run == null) {
            throw new NoSuchFileException("Ejecucion de agente no encontrada: " + runId);
        }
        boolean done;
        String status;
        String handoffStatus;
        boolean handoffPending;
        String handoffError;
        synchronized (run) {
            done = run.isDone();
            status = run.status();
            handoffStatus = run.handoffStatus();
            handoffPending = run.handoffPending();
            handoffError = run.handoffError();
        }
        LogTailReader.Chunk chunk = LogTailReader.read(run.stdoutLog, offset, maxBytes, done);
        return new OutputSnapshot(
                run.runId,
                run.repoId,
                status,
                done,
                run.exitCode,
                run.timedOut,
                chunk,
                run.replyRedactions,
                handoffStatus,
                handoffPending,
                handoffError,
                run.metrics,
                run.arreglo
        );
    }

    public ContextSnapshot readContext(RepoConfig repo) throws IOException {
        String configuredModel = AgentWorkflow.firstNonBlank(repo.model(), config.agentModel());
        String displayModel = AgentWorkflow.firstNonBlank(configuredModel, config.agentCommand());
        String effort = AgentWorkflow.firstNonBlank(repo.effort(), config.agentEffort());
        String defaultSkill = AgentWorkflow.firstNonBlank(repo.skill(), config.agentSkill());
        String writeDefaultSkill = SkillCatalog.resolveEffectiveSkill(repo, true, "", config);
        List<String> models = new ArrayList<>(config.agentModels());
        if (!configuredModel.isBlank() && !models.contains(configuredModel)) {
            models.add(0, configuredModel);
        }
        Path tasksFile = config.tasksFile(repo.id());
        String tasksContent = Files.isRegularFile(tasksFile) ? Files.readString(tasksFile) : "";
        return new ContextSnapshot(
                repo.id(),
                displayModel,
                effort,
                defaultSkill,
                writeDefaultSkill,
                List.copyOf(models),
                config.agentEfforts(),
                handoffStore.readGlobalInstructions(),
                shortModifiedDate(config.globalInstructionsFile()),
                handoffStore.readRepoInstructions(repo.id()),
                shortModifiedDate(config.repoInstructionsFile(repo.id())),
                handoffStore.read(repo.id()),
                shortModifiedDate(config.handoffFile(repo.id())),
                tasksContent,
                shortModifiedDate(tasksFile),
                chatStore.readTurns(repo.id()),
                hasPendingProposal(repo.id())
        );
    }

    public DocSaveResult saveDoc(RepoConfig repo, String kind, String content) throws IOException {
        if (kind == null || kind.isBlank()) {
            throw new IllegalArgumentException("Parametro 'kind' obligatorio");
        }
        String normalizedKind = kind.trim().toLowerCase();
        String body = (content == null ? "" : content).replace("\r\n", "\n");
        Path target;
        String saved;
        switch (normalizedKind) {
            case "global" -> {
                target = config.globalInstructionsFile();
                saved = writeDocFile(target, body);
            }
            case "repo" -> {
                target = config.repoInstructionsFile(repo.id());
                saved = writeDocFile(target, body);
            }
            case "handoff" -> {
                ide.HandoffValidator.ValidationResult validation =
                        new ide.HandoffValidator().validateContent(body, config.handoffMaxBytes());
                if (!validation.valid()) {
                    throw new IllegalArgumentException("Handoff invalido: " + validation.error());
                }
                handoffStore.applyWithHistory(repo.id(), validation.content());
                target = config.handoffFile(repo.id());
                saved = validation.content();
            }
            case "tasks" -> {
                Path tmp = Files.createTempFile("ide-tasks-", ".properties");
                try {
                    Files.writeString(tmp, body);
                    ide.TaskCatalog.load(tmp);
                } finally {
                    Files.deleteIfExists(tmp);
                }
                target = config.tasksFile(repo.id());
                saved = writeDocFile(target, body);
            }
            default -> throw new IllegalArgumentException("Tipo de documento no soportado: " + kind);
        }
        return new DocSaveResult(normalizedKind, saved, shortModifiedDate(target));
    }

    private static String writeDocFile(Path target, String content) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(target, content);
        return content;
    }

    private static final DateTimeFormatter SHORT_DATE =
            DateTimeFormatter.ofPattern("dd-MM").withZone(ZoneId.systemDefault());

    private static String shortModifiedDate(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            return "";
        }
        Instant mtime = Files.getLastModifiedTime(file).toInstant();
        return SHORT_DATE.format(mtime);
    }

    public Path resetChat(String repoId) throws IOException {
        return chatStore.archiveAndReset(repoId);
    }

    public boolean hasPendingProposal(String repoId) {
        return pendingByRepo.containsKey(repoId);
    }

    public PendingProposal getPendingProposal(String repoId) {
        return pendingByRepo.get(repoId);
    }

    public void applyPending(String repoId) throws IOException {
        PendingProposal pending = pendingByRepo.get(repoId);
        if (pending == null) {
            throw new NoSuchElementException("No hay propuesta de handoff pendiente para '" + repoId + "'");
        }
        handoffStore.applyValidatedProposal(repoId, pending.proposedContent(), pending.runDir(), config.handoffMaxBytes());
        pendingByRepo.remove(repoId, pending);
    }

    public boolean discardPending(String repoId) throws IOException {
        PendingProposal pending = pendingByRepo.remove(repoId);
        if (pending == null) {
            return false;
        }
        handoffStore.markProposalDiscarded(pending.runDir());
        return true;
    }

    public CancelResult cancelRun(String runId) throws IOException {
        AskRun run = runs.get(runId);
        if (run == null) {
            throw new NoSuchFileException("Ejecucion de agente no encontrada: " + runId);
        }
        if (!run.requestCancel()) {
            return new CancelResult(run.runId, run.repoId, false, List.of());
        }
        List<Long> pids = new ArrayList<>();
        Process proc = run.currentProcess();
        if (proc != null) {
            ProcessHandle handle = proc.toHandle();
            pids.add(handle.pid());
            handle.descendants().map(ProcessHandle::pid).forEach(pids::add);
            ProcessTree.kill(proc);
        }
        Thread worker = run.workerThread;
        if (worker != null) {
            worker.interrupt();
        }
        return new CancelResult(run.runId, run.repoId, true, List.copyOf(pids));
    }

    public void shutdownAll() {
        List<AskRun> candidates = new ArrayList<>();
        candidates.addAll(activeByRepo.values());
        for (AskRun run : runs.values()) {
            if (!run.isDone() && !candidates.contains(run)) {
                candidates.add(run);
            }
        }
        for (AskRun run : candidates) {
            try {
                cancelRun(run.runId);
            } catch (Exception ignored) {
            }
        }
    }

    /** Lanza el agente (preparando la foto y el prompt si hace falta) con el texto que va al final del prompt. */
    @FunctionalInterface
    private interface AskLauncher {
        AgentWorkflow.AskOutcome launch(String promptTail, AgentWorkflow.Hooks hooks)
                throws IOException, InterruptedException;
    }

    private void executeAskAsync(
            AskRun run, RepoConfig repo, ArregloService.Plan plan, AskLauncher launcher, EscrituraLock escritura) {
        run.workerThread = Thread.currentThread();
        Process[] procHolder = new Process[1];
        ArregloService.Resultado enCurso = run.arreglo;
        try {
            AgentWorkflow.Hooks hooks = new AgentWorkflow.Hooks(
                    dir -> run.stdoutLog = dir.resolve("stdout.log"),
                    proc -> {
                        if (procHolder[0] != null) {
                            run.clearProcess(procHolder[0]);
                        }
                        procHolder[0] = proc;
                        run.attachProcess(proc);
                    },
                    run::isCancelRequested
            );
            AgentWorkflow.AskOutcome outcome;
            if (plan == null) {
                outcome = launcher.launch("", hooks);
            } else {
                var nullReader = new java.io.BufferedReader(new java.io.StringReader(""));
                var nullOut = new java.io.PrintStream(
                        java.io.OutputStream.nullOutputStream(), false, java.nio.charset.StandardCharsets.UTF_8);
                ArregloService.Resultado res = arreglo.ejecutar(
                        plan, tail -> launcher.launch(tail, hooks), nullReader, nullOut, nullOut, TaskRunner.RunHooks.NONE);
                run.arreglo = res;
                outcome = res.outcome();
                if (outcome == null) {
                    run.transition("completed", null, null, null);
                    return;
                }
            }
            if (outcome.cancelled() || run.isCancelRequested()) {
                run.requestCancel();
                return;
            }
            AgentRunner.RunResult taskResult = outcome.taskResult();
            if (taskResult != null) {
                run.exitCode = taskResult.exitCode();
                run.timedOut = taskResult.timedOut();
                if (taskResult.timedOut() || taskResult.exitCode() != 0) {
                    run.metrics = outcome.metrics();
                    run.transition("failed", null, AgentErrorClassifier.describeFailure(taskResult, ""), null);
                    return;
                }
            }
            if (outcome.replyRedaction() != null) {
                run.replyRedactions = outcome.replyRedaction().totalRedactions();
            }
            run.metrics = outcome.metrics();

            if (outcome.proposal() != null) {
                storeProposal(run, repo, outcome.proposal());
                run.transition("completed", null, null, null);
            } else {
                String hs = outcome.handoffStatus();
                String herr = outcome.handoffError();
                run.transition("completed", hs, (herr == null || herr.isEmpty()) ? null : herr, null);
            }
        } catch (InterruptedException e) {
            if (run.isCancelRequested()) {
                run.requestCancel();
            } else {
                Thread.currentThread().interrupt();
                if (plan != null && run.arreglo == enCurso) {
                    run.arreglo = ArregloService.Resultado.interrumpido(plan, procHolder[0] != null, "");
                }
                run.transition("failed", null, "Ejecucion interrumpida", null);
            }
        } catch (Exception e) {
            if (run.isCancelRequested()) {
                run.requestCancel();
            } else {
                String message = e.getMessage() == null ? "Error ejecutando ask" : e.getMessage();
                if (plan != null && run.arreglo == enCurso) {
                    // Una negativa previa (el test no decide nada) no lanza el agente: va como dato, no solo como texto del fallo
                    run.arreglo = ArregloService.Resultado.interrumpido(plan, procHolder[0] != null,
                            e instanceof ArregloService.UsageException ? message : "");
                }
                run.transition("failed", null, message, null);
            }
        } finally {
            run.clearProcess(procHolder[0]);
            if (plan != null && !run.isCancelRequested() && run.arreglo != null && !run.arreglo.esRechazo()) {
                // Antes de soltar el cerrojo: quien ve la escritura acabada ya encuentra el resultado
                try {
                    ultimoStore.write(repo.id(), run.arreglo, git.currentBranch(repo.path()));
                } catch (IOException e) {
                    // Sin resultado guardado la tarjeta no sale; la tarea ya acabo y eso no cambia
                }
            }
            if (escritura != null) {
                escritura.close();
            }
            run.markDone();
            activeByRepo.remove(repo.id(), run);
        }
    }

    private void executeHandoffUpdateAsync(AskRun run, RepoConfig repo) {
        run.workerThread = Thread.currentThread();
        Process[] procHolder = new Process[1];
        try {
            AgentWorkflow.Hooks hooks = new AgentWorkflow.Hooks(
                    dir -> run.stdoutLog = dir.resolve("stdout.log"),
                    proc -> {
                        if (procHolder[0] != null) {
                            run.clearProcess(procHolder[0]);
                        }
                        procHolder[0] = proc;
                        run.attachProcess(proc);
                    },
                    run::isCancelRequested
            );
            AgentWorkflow.HandoffUpdateOutcome outcome = workflow.executeHandoffUpdateFromChat(repo, hooks);
            if (outcome.cancelled() || run.isCancelRequested()) {
                run.requestCancel();
                return;
            }
            AgentRunner.RunResult res = outcome.result();
            if (res != null) {
                run.exitCode = res.exitCode();
                run.timedOut = res.timedOut();
                if (res.timedOut() || res.exitCode() != 0) {
                    run.transition("failed", "UPDATE_FAILED",
                            AgentErrorClassifier.describeFailure(res, "Fallo handoff-update"), null);
                    return;
                }
            }
            if (outcome.proposal() != null) {
                storeProposal(run, repo, outcome.proposal());
            }
            run.transition("completed", null, null, null);
        } catch (InterruptedException e) {
            if (run.isCancelRequested()) {
                run.requestCancel();
            } else {
                Thread.currentThread().interrupt();
                run.transition("failed", null, "Actualizacion de handoff interrumpida", null);
            }
        } catch (Exception e) {
            if (run.isCancelRequested()) {
                run.requestCancel();
            } else {
                run.transition("failed", null,
                        e.getMessage() == null ? "Error actualizando handoff" : e.getMessage(), null);
            }
        } finally {
            run.clearProcess(procHolder[0]);
            run.markDone();
            activeByRepo.remove(repo.id(), run);
        }
    }

    private void storeProposal(AskRun run, RepoConfig repo, HandoffStore.Proposal proposal) {
        switch (proposal) {
            case HandoffStore.Proposal.Rejected r ->
                    run.transition(null, r.statusName(), r.error() == null ? "" : r.error(), null);
            case HandoffStore.Proposal.Pending p -> {
                if (!run.transition(null, p.statusName(), null, true)) {
                    return;
                }
                pendingByRepo.compute(repo.id(), (k, prev) -> {
                    String notice = prev != null
                            ? "La propuesta sustituye a la anterior pendiente (runId=" + prev.runId() + ")."
                            : "";
                    return new PendingProposal(
                            repo.id(),
                            run.runId,
                            p.proposedContent(),
                            p.diff(),
                            p.runDir(),
                            p.removedTrampas(),
                            p.removedDecisiones(),
                            prev != null,
                            notice
                    );
                });
            }
            case HandoffStore.Proposal.NoChanges nc ->
                    run.transition(null, nc.statusName(), null, null);
            case HandoffStore.Proposal.Unchanged u ->
                    run.transition(null, u.statusName(), null, null);
        }
    }
}
