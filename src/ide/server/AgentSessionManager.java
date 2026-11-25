package ide.server;

import ide.AgentErrorClassifier;
import ide.AgentInvocation;
import ide.AgentRunner;
import ide.AppConfig;
import ide.ChatStore;
import ide.GitClient;
import ide.HandoffStore;
import ide.HandoffTemplate;
import ide.ProcessTree;
import ide.RepoConfig;
import ide.SecretRedactor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Orquesta llamadas asincronas al agente (una por repo a la vez), lectura incremental de stdout.log
 * y propuestas pendientes de handoff sin consola.
 */
public final class AgentSessionManager {

    private static final int MAX_RETAINED_RUNS = 50;

    public static final class BusyException extends RuntimeException {
        public BusyException(String message) {
            super(message);
        }
    }

    public record AskLaunch(String runId, String repoId, int redactions) {}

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
            String handoffError) {}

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
            String globalInstructions,
            String globalUpdatedAt,
            String repoInstructions,
            String repoInstructionsUpdatedAt,
            String handoff,
            String handoffUpdatedAt,
            List<ChatStore.Turn> chat,
            boolean pendingHandoff) {}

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
    private final GitClient git;
    private final AgentRunner runner;
    private final AtomicLong seq = new AtomicLong();
    private final ConcurrentHashMap<String, AskRun> activeByRepo = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AskRun> runsById = new ConcurrentHashMap<>();
    private final ConcurrentLinkedDeque<String> runOrder = new ConcurrentLinkedDeque<>();
    private final ConcurrentHashMap<String, PendingProposal> pendingByRepo = new ConcurrentHashMap<>();

    public AgentSessionManager(
            AppConfig config,
            HandoffStore handoffStore,
            ChatStore chatStore,
            GitClient git,
            AgentRunner runner) {
        this.config = config;
        this.handoffStore = handoffStore;
        this.chatStore = chatStore;
        this.git = git;
        this.runner = runner;
    }

    public AskLaunch startAsk(
            RepoConfig repo,
            String rawTask,
            boolean write,
            String reqModel,
            String reqEffort,
            boolean noUpdate) throws IOException {
        if (rawTask == null || rawTask.isBlank()) {
            throw new IllegalArgumentException("El cuerpo con la tarea esta vacio");
        }
        String runId = "ask-" + seq.incrementAndGet() + "-" + Long.toHexString(System.nanoTime());
        AskRun run = new AskRun(runId, repo.id());

        AskRun prevActive = activeByRepo.putIfAbsent(repo.id(), run);
        if (prevActive != null) {
            throw new BusyException("Ya hay un ask en curso para el repositorio '" + repo.id() + "' (runId=" + prevActive.runId + ")");
        }

        try {
            SecretRedactor.Result redaction = SecretRedactor.redact(rawTask);
            String task = redaction.text();

            String globalInstr = handoffStore.readGlobalInstructions();
            String repoInstr = handoffStore.readRepoInstructions(repo.id());
            String handoff = handoffStore.read(repo.id());
            String conversation = chatStore.formatForPrompt(repo.id(), config.chatTurns(), config.chatMaxBytes());
            String model = firstNonBlank(reqModel, repo.model(), config.agentModel());
            String effort = firstNonBlank(reqEffort, repo.effort(), config.agentEffort());

            registerRun(run);

            Thread.startVirtualThread(() -> executeAskAsync(
                    run, repo, task, write, model, effort, noUpdate,
                    globalInstr, repoInstr, handoff, conversation));

            return new AskLaunch(runId, repo.id(), redaction.totalRedactions());
        } catch (RuntimeException | IOException e) {
            activeByRepo.remove(repo.id(), run);
            runsById.remove(runId);
            throw e;
        }
    }

    public AskLaunch startHandoffUpdate(RepoConfig repo) throws IOException {
        String runId = "handoff-" + seq.incrementAndGet() + "-" + Long.toHexString(System.nanoTime());
        AskRun run = new AskRun(runId, repo.id());

        AskRun prevActive = activeByRepo.putIfAbsent(repo.id(), run);
        if (prevActive != null) {
            throw new BusyException("Ya hay una tarea de agente en curso para el repositorio '" + repo.id() + "' (runId=" + prevActive.runId + ")");
        }

        try {
            String globalInstr = handoffStore.readGlobalInstructions();
            String repoInstr = handoffStore.readRepoInstructions(repo.id());
            String handoff = handoffStore.read(repo.id());
            String conversation = chatStore.formatForPrompt(repo.id(), config.chatTurns(), config.chatMaxBytes());
            String effectiveModel = firstNonBlank(config.handoffModel(), repo.model(), config.agentModel());

            registerRun(run);
            Thread.startVirtualThread(() -> executeHandoffUpdateAsync(
                    run, repo, effectiveModel, globalInstr, repoInstr, handoff, conversation));
            return new AskLaunch(runId, repo.id(), 0);
        } catch (RuntimeException | IOException e) {
            activeByRepo.remove(repo.id(), run);
            runsById.remove(runId);
            throw e;
        }
    }

    public OutputSnapshot readOutput(String runId, long offset, int maxBytes) throws IOException {
        AskRun run = runsById.get(runId);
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
                handoffError
        );
    }

    public ContextSnapshot readContext(RepoConfig repo) throws IOException {
        String model = firstNonBlank(repo.model(), config.agentModel(), config.agentCommand());
        return new ContextSnapshot(
                repo.id(),
                model,
                handoffStore.readGlobalInstructions(),
                shortModifiedDate(config.globalInstructionsFile()),
                handoffStore.readRepoInstructions(repo.id()),
                shortModifiedDate(config.repoInstructionsFile(repo.id())),
                handoffStore.read(repo.id()),
                shortModifiedDate(config.handoffFile(repo.id())),
                chatStore.readTurns(repo.id()),
                hasPendingProposal(repo.id())
        );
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
        AskRun run = runsById.get(runId);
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
        for (AskRun run : runsById.values()) {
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

    private void executeAskAsync(
            AskRun run,
            RepoConfig repo,
            String task,
            boolean write,
            String model,
            String effort,
            boolean noUpdate,
            String globalInstr,
            String repoInstr,
            String handoff,
            String conversation) {
        run.workerThread = Thread.currentThread();
        try {
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            String diffBefore = git.diffStat(repo.path());
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            AgentInvocation taskCall = new AgentInvocation(
                    repo.id(),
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

            AgentRunner.RunResult taskResult = executeTracked(run, taskCall, true);

            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }

            run.exitCode = taskResult.exitCode();
            run.timedOut = taskResult.timedOut();
            if (taskResult.timedOut() || taskResult.exitCode() != 0) {
                run.transition("failed", null, AgentErrorClassifier.describeFailure(taskResult, ""), null);
                return;
            }

            SecretRedactor.Result replyRedaction = SecretRedactor.redact(taskResult.stdout());
            run.replyRedactions = replyRedaction.totalRedactions();
            String safeReply = replyRedaction.text();
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            chatStore.appendTurn(repo.id(), task, safeReply, config.chatTurns());

            if (noUpdate || "nunca".equals(config.handoffUpdate())) {
                run.transition("completed", "SKIPPED", null, null);
                return;
            }

            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            String diffAfter = git.diffStat(repo.path());
            boolean changedDuringTask = !diffAfter.equals(diffBefore);
            if ("auto".equals(config.handoffUpdate()) && !write && !changedDuringTask) {
                run.transition("completed", "SKIPPED", null, null);
                return;
            }

            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            String updatePrompt = HandoffTemplate.updatePrompt(
                    globalInstr, repoInstr, handoff, task, safeReply, diffAfter, config.handoffMaxBytes());
            String updateModel = firstNonBlank(config.handoffModel(), model);

            AgentInvocation updateCall = new AgentInvocation(
                    repo.id(),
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
            AgentRunner.RunResult updateResult = executeTracked(run, updateCall, false);

            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            if (updateResult.timedOut() || updateResult.exitCode() != 0) {
                run.transition("completed", "UPDATE_FAILED",
                        AgentErrorClassifier.describeFailure(updateResult, "Fallo handoff-update"), null);
                return;
            }

            HandoffStore.Proposal proposal = handoffStore.prepareProposal(
                    repo.id(), updateResult.stdout(), updateResult.runDir(), config.handoffMaxBytes(), git);
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            storeProposal(run, repo, proposal);
            run.transition("completed", null, null, null);
        } catch (InterruptedException e) {
            if (run.isCancelRequested()) {
                markCancelled(run);
            } else {
                Thread.currentThread().interrupt();
                run.transition("failed", null, "Ejecucion interrumpida", null);
            }
        } catch (Exception e) {
            if (run.isCancelRequested()) {
                markCancelled(run);
            } else {
                run.transition("failed", null,
                        e.getMessage() == null ? "Error ejecutando ask" : e.getMessage(), null);
            }
        } finally {
            run.markDone();
            activeByRepo.remove(repo.id(), run);
        }
    }

    private void executeHandoffUpdateAsync(
            AskRun run,
            RepoConfig repo,
            String effectiveModel,
            String globalInstr,
            String repoInstr,
            String handoff,
            String conversation) {
        run.workerThread = Thread.currentThread();
        try {
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            String diffStat = git.diffStat(repo.path());
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            String updatePrompt = HandoffTemplate.updateFromChatPrompt(
                    globalInstr, repoInstr, handoff, conversation, diffStat, config.handoffMaxBytes());
            AgentInvocation updateCall = new AgentInvocation(
                    repo.id(),
                    "handoff-update",
                    updatePrompt,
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
            AgentRunner.RunResult res = executeTracked(run, updateCall, true);
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            run.exitCode = res.exitCode();
            run.timedOut = res.timedOut();
            if (res.timedOut() || res.exitCode() != 0) {
                run.transition("failed", "UPDATE_FAILED",
                        AgentErrorClassifier.describeFailure(res, "Fallo handoff-update"), null);
                return;
            }
            HandoffStore.Proposal proposal = handoffStore.prepareProposal(
                    repo.id(), res.stdout(), res.runDir(), config.handoffMaxBytes(), git);
            if (run.isCancelRequested()) {
                markCancelled(run);
                return;
            }
            storeProposal(run, repo, proposal);
            run.transition("completed", null, null, null);
        } catch (InterruptedException e) {
            if (run.isCancelRequested()) {
                markCancelled(run);
            } else {
                Thread.currentThread().interrupt();
                run.transition("failed", null, "Actualizacion de handoff interrumpida", null);
            }
        } catch (Exception e) {
            if (run.isCancelRequested()) {
                markCancelled(run);
            } else {
                run.transition("failed", null,
                        e.getMessage() == null ? "Error actualizando handoff" : e.getMessage(), null);
            }
        } finally {
            run.markDone();
            activeByRepo.remove(repo.id(), run);
        }
    }

    private AgentRunner.RunResult executeTracked(AskRun run, AgentInvocation call, boolean captureStdoutLog)
            throws IOException, InterruptedException {
        Process[] procHolder = new Process[1];
        try {
            return runner.execute(
                    call,
                    captureStdoutLog ? dir -> run.stdoutLog = dir.resolve("stdout.log") : null,
                    proc -> {
                        procHolder[0] = proc;
                        run.attachProcess(proc);
                    },
                    run::isCancelRequested
            );
        } finally {
            run.clearProcess(procHolder[0]);
        }
    }

    private void storeProposal(AskRun run, RepoConfig repo, HandoffStore.Proposal proposal) {
        if ("REJECTED".equals(proposal.status())) {
            run.transition(null, proposal.status(), proposal.error() == null ? "" : proposal.error(), null);
        } else if ("PENDING".equals(proposal.status())) {
            if (!run.transition(null, proposal.status(), null, true)) {
                return;
            }
            pendingByRepo.compute(repo.id(), (k, prev) -> {
                String notice = prev != null
                        ? "La propuesta sustituye a la anterior pendiente (runId=" + prev.runId() + ")."
                        : "";
                return new PendingProposal(
                        repo.id(),
                        run.runId,
                        proposal.proposedContent(),
                        proposal.diff(),
                        proposal.runDir(),
                        proposal.removedTrampas(),
                        proposal.removedDecisiones(),
                        prev != null,
                        notice
                );
            });
        } else {
            run.transition(null, proposal.status(), null, null);
        }
    }

    private static void markCancelled(AskRun run) {
        run.requestCancel();
    }

    private void registerRun(AskRun run) {
        runsById.put(run.runId, run);
        runOrder.addLast(run.runId);
        while (runOrder.size() > MAX_RETAINED_RUNS) {
            String oldest = runOrder.pollFirst();
            if (oldest != null) {
                AskRun candidate = runsById.get(oldest);
                if (candidate != null && candidate.isDone()) {
                    runsById.remove(oldest, candidate);
                } else if (candidate != null) {
                    runOrder.addLast(oldest);
                    break;
                }
            }
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }
}
