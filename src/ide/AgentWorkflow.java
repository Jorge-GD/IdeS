package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Flujo compartido de ejecucion de ask y handoff-update entre CLI y servidor HTTP.
 */
public final class AgentWorkflow {

    public record Hooks(
            Consumer<Path> onAskRunDir,
            Consumer<Process> onProcessStart,
            BooleanSupplier isCancelled) {
        public static final Hooks NONE = new Hooks(null, null, () -> false);
    }

    public record PreparedAsk(
            RepoConfig repo,
            String rawTask,
            String redactedTask,
            SecretRedactor.Result inputRedaction,
            String globalInstr,
            String repoInstr,
            String handoff,
            String conversation,
            String skillId,
            String skillSha,
            String skillContent,
            String model,
            String effort,
            boolean write,
            boolean noUpdate,
            FotoStore.CaptureOutcome fotoOutcome,
            String promptTail) {}

    public record AskOutcome(
            boolean cancelled,
            AgentRunner.RunResult taskResult,
            SecretRedactor.Result replyRedaction,
            String safeReply,
            AgentMetrics metrics,
            String handoffStatus,
            String handoffError,
            HandoffStore.Proposal proposal) {}

    public record HandoffUpdateOutcome(
            boolean cancelled,
            AgentRunner.RunResult result,
            HandoffStore.Proposal proposal) {}

    private final AppConfig config;
    private final HandoffStore handoffStore;
    private final ChatStore chatStore;
    private final GitClient git;
    private final AgentRunner runner;
    private final FotoStore fotoStore;

    public AgentWorkflow(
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
        this.fotoStore = new FotoStore(config);
    }

    public PreparedAsk prepareAsk(
            RepoConfig repo,
            String rawTask,
            SkillCatalog.SkillSelection skill,
            String reqModel,
            String reqEffort,
            boolean write,
            boolean noUpdate) throws IOException {
        return prepareAsk(repo, rawTask, skill, reqModel, reqEffort, write, noUpdate, "");
    }

    public PreparedAsk prepareAsk(
            RepoConfig repo,
            String rawTask,
            SkillCatalog.SkillSelection skill,
            String reqModel,
            String reqEffort,
            boolean write,
            boolean noUpdate,
            String runId) throws IOException {
        return prepareAsk(repo, rawTask, skill, reqModel, reqEffort, write, noUpdate, runId, "");
    }

    /**
     * promptTail se anade al final de la tarea en el prompt (por ejemplo el test que decide), sin pasar por el chat ni el handoff.
     */
    public PreparedAsk prepareAsk(
            RepoConfig repo,
            String rawTask,
            SkillCatalog.SkillSelection skill,
            String reqModel,
            String reqEffort,
            boolean write,
            boolean noUpdate,
            String runId,
            String promptTail) throws IOException {
        FotoStore.CaptureOutcome fotoOutcome = null;
        if (write) {
            try {
                fotoOutcome = fotoStore.capture(repo, runId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Captura de foto previa interrumpida", e);
            }
        }
        SecretRedactor.Result redaction = SecretRedactor.redact(rawTask);
        String task = redaction.text();
        String globalInstr = handoffStore.readGlobalInstructions();
        String repoInstr = handoffStore.readRepoInstructions(repo.id());
        String handoff = handoffStore.read(repo.id());
        String conversation = chatStore.formatForPrompt(repo.id(), config.chatTurns(), config.chatMaxBytes());
        String model = firstNonBlank(reqModel, repo.model(), config.agentModel());
        String effort = firstNonBlank(reqEffort, repo.effort(), config.agentEffort());
        SkillCatalog.SkillSelection effSkill = skill == null ? SkillCatalog.SkillSelection.EMPTY : skill;
        return new PreparedAsk(
                repo,
                rawTask,
                task,
                redaction,
                globalInstr,
                repoInstr,
                handoff,
                conversation,
                effSkill.id(),
                effSkill.sha12(),
                effSkill.content(),
                model,
                effort,
                write,
                noUpdate,
                fotoOutcome,
                promptTail == null ? "" : promptTail
        );
    }

    public AskOutcome executeAsk(PreparedAsk prepared, Hooks hooks) throws IOException, InterruptedException {
        Hooks effectiveHooks = hooks == null ? Hooks.NONE : hooks;
        BooleanSupplier cancelledFn = effectiveHooks.isCancelled() == null
                ? () -> false
                : effectiveHooks.isCancelled();
        RepoConfig repo = prepared.repo();
        if (cancelledFn.getAsBoolean()) {
            return new AskOutcome(true, null, null, "", AgentMetrics.empty(), "SKIPPED", "Cancelado por el usuario", null);
        }

        String diffBefore = git.diffStat(repo.path());
        if (cancelledFn.getAsBoolean()) {
            return new AskOutcome(true, null, null, "", AgentMetrics.empty(), "SKIPPED", "Cancelado por el usuario", null);
        }

        String prompt = HandoffTemplate.askPrompt(
                prepared.globalInstr(),
                prepared.repoInstr(),
                prepared.handoff(),
                prepared.conversation(),
                prepared.skillContent(),
                prepared.redactedTask() + prepared.promptTail());

        AgentInvocation taskCall = new AgentInvocation(
                repo.id(),
                "ask",
                prompt,
                repo.path(),
                repo.javaHome(),
                config.agentProfile(),
                prepared.model(),
                prepared.effort(),
                repo.agent(),
                prepared.write(),
                config.agentTimeoutSec(),
                config.agentRetries()
        );

        AgentRunner.RunResult taskResult = runner.execute(
                taskCall,
                effectiveHooks.onAskRunDir(),
                effectiveHooks.onProcessStart(),
                cancelledFn);
        saveAskMeta(taskResult.runDir(), prepared);

        if (cancelledFn.getAsBoolean()) {
            return new AskOutcome(true, taskResult, null, "", AgentMetrics.empty(), "SKIPPED", "Cancelado por el usuario", null);
        }

        AgentMetrics metrics = AgentMetrics.fromRun(
                taskResult, prepared.model(), prepared.effort(), prepared.skillId());

        if (taskResult.timedOut() || taskResult.exitCode() != 0) {
            return new AskOutcome(false, taskResult, null, "", metrics, "NONE", "", null);
        }

        SecretRedactor.Result replyRedaction = SecretRedactor.redact(taskResult.stdout());
        String safeReply = replyRedaction.text();
        if (cancelledFn.getAsBoolean()) {
            return new AskOutcome(true, taskResult, replyRedaction, safeReply, metrics, "SKIPPED", "Cancelado por el usuario", null);
        }

        chatStore.appendTurn(repo.id(), prepared.redactedTask(), safeReply, config.chatTurns());

        String diffAfter = git.diffStat(repo.path());
        boolean changedDuringTask = !diffAfter.equals(diffBefore);
        if (!config.handoffUpdatePolicy().shouldUpdate(prepared.noUpdate(), prepared.write(), changedDuringTask)) {
            return new AskOutcome(false, taskResult, replyRedaction, safeReply, metrics, "SKIPPED", "", null);
        }
        if (cancelledFn.getAsBoolean()) {
            return new AskOutcome(true, taskResult, replyRedaction, safeReply, metrics, "SKIPPED", "Cancelado por el usuario", null);
        }

        String updatePrompt = HandoffTemplate.updatePrompt(
                prepared.globalInstr(),
                prepared.repoInstr(),
                prepared.handoff(),
                prepared.redactedTask(),
                safeReply,
                diffAfter,
                config.handoffMaxBytes());
        String updateModel = firstNonBlank(config.handoffModel(), prepared.model());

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

        AgentRunner.RunResult updateResult = runner.execute(
                updateCall,
                null,
                effectiveHooks.onProcessStart(),
                cancelledFn);

        if (cancelledFn.getAsBoolean()) {
            return new AskOutcome(true, taskResult, replyRedaction, safeReply, metrics, "SKIPPED", "Cancelado por el usuario", null);
        }
        if (updateResult.timedOut() || updateResult.exitCode() != 0) {
            String err = AgentErrorClassifier.describeFailure(updateResult, "Fallo handoff-update");
            return new AskOutcome(false, taskResult, replyRedaction, safeReply, metrics, "UPDATE_FAILED", err, null);
        }

        HandoffStore.Proposal proposal = handoffStore.prepareProposal(
                repo.id(), updateResult.stdout(), updateResult.runDir(), config.handoffMaxBytes(), git);
        if (cancelledFn.getAsBoolean()) {
            return new AskOutcome(true, taskResult, replyRedaction, safeReply, metrics, "SKIPPED", "Cancelado por el usuario", null);
        }
        return new AskOutcome(false, taskResult, replyRedaction, safeReply, metrics, proposal.statusName(), "", proposal);
    }

    public HandoffUpdateOutcome executeHandoffUpdateFromChat(RepoConfig repo, Hooks hooks)
            throws IOException, InterruptedException {
        Hooks effectiveHooks = hooks == null ? Hooks.NONE : hooks;
        BooleanSupplier cancelledFn = effectiveHooks.isCancelled() == null
                ? () -> false
                : effectiveHooks.isCancelled();
        if (cancelledFn.getAsBoolean()) {
            return new HandoffUpdateOutcome(true, null, null);
        }

        String globalInstr = handoffStore.readGlobalInstructions();
        String repoInstr = handoffStore.readRepoInstructions(repo.id());
        String handoff = handoffStore.read(repo.id());
        String conversation = chatStore.formatForPrompt(repo.id(), config.chatTurns(), config.chatMaxBytes());
        String effectiveModel = firstNonBlank(config.handoffModel(), repo.model(), config.agentModel());
        String diffStat = git.diffStat(repo.path());
        if (cancelledFn.getAsBoolean()) {
            return new HandoffUpdateOutcome(true, null, null);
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
        AgentRunner.RunResult res = runner.execute(
                updateCall,
                effectiveHooks.onAskRunDir(),
                effectiveHooks.onProcessStart(),
                cancelledFn);
        if (cancelledFn.getAsBoolean()) {
            return new HandoffUpdateOutcome(true, res, null);
        }
        if (res.timedOut() || res.exitCode() != 0) {
            return new HandoffUpdateOutcome(false, res, null);
        }
        HandoffStore.Proposal proposal = handoffStore.prepareProposal(
                repo.id(), res.stdout(), res.runDir(), config.handoffMaxBytes(), git);
        if (cancelledFn.getAsBoolean()) {
            return new HandoffUpdateOutcome(true, res, null);
        }
        return new HandoffUpdateOutcome(false, res, proposal);
    }

    public static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static void saveAskMeta(Path runDir, PreparedAsk prepared) {
        if (runDir == null) {
            return;
        }
        Path metaFile = runDir.resolve("meta.properties");
        if (!Files.isRegularFile(metaFile)) {
            return;
        }
        try {
            var props = new java.util.Properties();
            try (var reader = Files.newBufferedReader(metaFile, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
            if (!prepared.model().isBlank()) {
                props.setProperty("model", prepared.model());
            }
            if (!prepared.effort().isBlank()) {
                props.setProperty("effort", prepared.effort());
            }
            if (!prepared.skillId().isBlank()) {
                props.setProperty("skill", prepared.skillId());
            }
            if (!prepared.skillSha().isBlank()) {
                props.setProperty("skillSha", prepared.skillSha());
            }
            try (var writer = Files.newBufferedWriter(metaFile, StandardCharsets.UTF_8)) {
                props.store(writer, null);
            }
        } catch (IOException ignored) {
        }
    }
}
