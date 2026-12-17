package ide.bench;

import ide.AgentErrorClassifier;
import ide.AgentInvocation;
import ide.AgentProfile;
import ide.AgentRunner;
import ide.AppConfig;
import ide.CommandLine;
import ide.ExternalProcess;
import ide.GitClient;
import ide.ProcessTree;
import ide.RepoConfig;
import ide.RepoPathRules;
import ide.RepoStore;
import ide.ToolLauncher;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Ejecuta un banco: para cada tarea y repeticion corre todos los brazos (rotando el orden de
 * inicio) en worktrees desechables, y apunta una linea por brazo en su propio jsonl.
 */
public final class BenchExecutor {

    private static final String FICHA_HEADER = "Ficha de contexto (ide mapa):\n";

    private BenchExecutor() {}

    private record PreparedArm(
            BenchArm arm,
            AgentProfile profile,
            String agentVersion,
            String preambleName,
            String preambleSha,
            String preambleText,
            String suffixText,
            Path outJsonl) {}

    private record TaskContext(RepoConfig repo, BenchTask task, int timeoutSec, List<String> changedFiles,
                               StrongTest strong, Path strongDir) {}

    /** Si la ejecucion del agente cuenta como fallo de entorno (y de que familia), no como fallo del agente. */
    record EnvOutcome(boolean failure, String type) {}

    private record FichaOutcome(BenchFicha ficha, String error) {}

    public record RunOptions(Path tmpDir, List<String> taskFilter, long maxTmpMib, double minFreeGib) {
        public static final RunOptions DEFAULT = new RunOptions(
                null, List.of(), BenchRunGuard.DEFAULT_MAX_TMP_MIB, BenchRunGuard.DEFAULT_MIN_FREE_GIB);

        public RunOptions {
            taskFilter = taskFilter == null ? List.of() : List.copyOf(taskFilter);
        }
    }

    /**
     * Corre el banco con los brazos dados. Para si el coste acumulado de la pasada supera usdCap
     * (null = sin tope). Devuelve las ejecuciones hechas.
     */
    public static List<BenchRunRecord> runBank(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            String benchName,
            List<BenchArm> arms,
            String effortOverride,
            int repeat,
            int timeoutOverrideSec,
            Double usdCap,
            PrintStream out) throws IOException, InterruptedException {
        return runBank(config, repoStore, git, runner, benchName, arms, effortOverride,
                repeat, timeoutOverrideSec, usdCap, RunOptions.DEFAULT, out);
    }

    /**
     * Corre el banco con opciones de aislamiento de temporales, cuota de disco y filtro de tareas.
     */
    public static List<BenchRunRecord> runBank(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            String benchName,
            List<BenchArm> arms,
            String effortOverride,
            int repeat,
            int timeoutOverrideSec,
            Double usdCap,
            RunOptions options,
            PrintStream out) throws IOException, InterruptedException {
        if (repeat <= 0) {
            throw new IllegalArgumentException("--repeat debe ser > 0: " + repeat);
        }
        RunOptions effectiveOptions = options == null ? RunOptions.DEFAULT : options;
        Path benchDir = config.benchDir(benchName);
        List<BenchTask> allTasks = BenchTask.loadAll(benchDir);
        if (allTasks.isEmpty()) {
            throw new IllegalArgumentException("El banco '" + benchName + "' no tiene tareas en " + benchDir);
        }
        List<BenchTask> tasks = filterTasks(allTasks, effectiveOptions.taskFilter());
        for (BenchTask t : tasks) {
            if (!"agente".equals(t.mode())) {
                throw new IllegalArgumentException(
                        "La tarea '" + t.id() + "' usa modo '" + t.mode() + "'; A0 solo ejecuta modo 'agente'.");
            }
        }

        Path tmpBase = (effectiveOptions.tmpDir() != null
                ? effectiveOptions.tmpDir()
                : config.homeDir().resolve("tmp")).toAbsolutePath().normalize();
        long minFreeBytes = Math.round(effectiveOptions.minFreeGib() * BenchRunGuard.GIB);
        long maxTmpBytes = effectiveOptions.maxTmpMib() * BenchRunGuard.MIB;
        BenchRunGuard.checkFreeSpace(tmpBase, minFreeBytes);

        Map<String, String> versions = new HashMap<>();
        List<PreparedArm> prepared = new ArrayList<>();
        for (BenchArm arm : arms) {
            prepared.add(prepare(config, benchName, arm, versions));
        }
        checkPromptSizes(prepared, tasks);
        Map<String, StrongTest> strongByTask = loadStrongTests(config, benchName, arms, tasks);

        boolean anyFicha = arms.stream().anyMatch(BenchArm::ficha);
        List<String> launcher = anyFicha ? ToolLauncher.command(config) : List.of();

        List<BenchRunRecord> created = new ArrayList<>(tasks.size() * repeat * arms.size());
        double spentUsd = 0.0;
        for (int taskIndex = 0; taskIndex < tasks.size(); taskIndex++) {
            BenchTask task = tasks.get(taskIndex);
            RepoConfig repo = repoStore.load(task.repoId());
            TaskContext ctx = new TaskContext(
                    repo, task,
                    timeoutOverrideSec > 0 ? timeoutOverrideSec : task.timeoutSec(),
                    git.changedNonDeletedFiles(repo.path(), task.baseCommit(), task.sourceCommit()),
                    strongByTask.get(task.id()),
                    config.benchStrongTestsDir(benchName).resolve(task.id()));
            FichaOutcome ficha = anyFicha ? computeFicha(config, git, ctx, launcher, out) : null;

            for (int rep = 1; rep <= repeat; rep++) {
                int k = taskIndex * repeat + (rep - 1);
                for (PreparedArm pa : BenchArm.rotate(prepared, k)) {
                    if (usdCap != null && spentUsd > usdCap) {
                        out.printf(Locale.ROOT,
                                "Tope de %.2f USD superado (acumulado %.4f USD): paro antes de [%s] rep %d/%d [%s].%n",
                                usdCap, spentUsd, task.id(), rep, repeat, pa.arm().label());
                        return created;
                    }
                    BenchRunRecord rec = runSingleAttempt(config, git, runner, ctx, rep, pa, effortOverride,
                            pa.arm().ficha() ? ficha : null, tmpBase, minFreeBytes, maxTmpBytes, out);
                    BenchRunRecord.append(pa.outJsonl(), rec);
                    created.add(rec);
                    spentUsd += rec.costUsd() == null ? 0.0 : rec.costUsd();
                    printStatus(out, rec, repeat);
                }
            }
        }
        return created;
    }

    /**
     * Los tests del modelo fuerte de cada tarea, si algun brazo los usa. Falla antes de gastar nada si falta
     * alguno, si no esta validado o si el brazo lo combina con un juez visible.
     */
    private static Map<String, StrongTest> loadStrongTests(
            AppConfig config, String benchName, List<BenchArm> arms, List<BenchTask> tasks) throws IOException {
        Map<String, StrongTest> byTask = new HashMap<>();
        if (arms.stream().noneMatch(BenchArm::strongTest)) {
            return byTask;
        }
        for (BenchTask t : tasks) {
            for (BenchArm arm : arms) {
                if (arm.strongTest() && arm.effectiveOracleVisible(t)) {
                    throw new IllegalArgumentException("El brazo '" + arm.label() + "' lleva test.fuerte y la tarea '"
                            + t.id() + "' tiene el oraculo visible: el agente veria dos tests que deciden.");
                }
            }
            Path taskDir = config.benchStrongTestsDir(benchName).resolve(t.id());
            if (!Files.isRegularFile(StrongTest.propertiesFile(taskDir))) {
                throw new IllegalArgumentException("Falta el test del modelo fuerte de la tarea '" + t.id()
                        + "': corra primero bench test-escribir y bench test-validar.");
            }
            StrongTest strong = StrongTest.load(taskDir);
            if (strong.kind() == null) {
                throw new IllegalArgumentException("El test del modelo fuerte de la tarea '" + t.id()
                        + "' no esta validado: corra bench test-validar.");
            }
            byTask.put(t.id(), strong);
        }
        return byTask;
    }

    static List<BenchTask> filterTasks(List<BenchTask> allTasks, List<String> taskFilter) {
        if (taskFilter == null || taskFilter.isEmpty()) {
            return allTasks;
        }
        Set<String> wanted = new LinkedHashSet<>(taskFilter);
        List<BenchTask> filtered = new ArrayList<>();
        Set<String> found = new LinkedHashSet<>();
        for (BenchTask t : allTasks) {
            if (wanted.contains(t.id())) {
                filtered.add(t);
                found.add(t.id());
            }
        }
        if (found.size() != wanted.size()) {
            List<String> missing = wanted.stream().filter(id -> !found.contains(id)).toList();
            throw new IllegalArgumentException("Tareas no encontradas en el banco: " + String.join(", ", missing));
        }
        return filtered;
    }

    private static void printStatus(PrintStream out, BenchRunRecord rec, int repeat) {
        String status = rec.envFailure()
                ? "ENTORNO (" + rec.envFailureType() + ")"
                : (rec.passed() ? "OK" : "FALLO") + (rec.suspicious() ? " [SOSPECHOSA]" : "");
        String costPart = rec.costUsd() == null ? ""
                : String.format(Locale.ROOT, " | $%.4f", rec.costUsd());
        String suitePart = rec.suitePassed() == null ? ""
                : " | suite " + (rec.suitePassed() ? "OK" : "FALLO");
        out.printf(Locale.ROOT, "[%s] rep %d/%d [%s] -> %s (%.2f s%s%s)%n",
                rec.taskId(), rec.repeat(), repeat, rec.arm(), status, rec.seconds(), costPart, suitePart);
    }

    private static PreparedArm prepare(AppConfig config, String benchName, BenchArm arm, Map<String, String> versions)
            throws IOException {
        AgentProfile jsonProfile = resolveAgentProfile(config, arm.agent()).withJsonOutput();
        String preambleName = "";
        String preambleSha = "";
        String preambleText = "";
        if (arm.preamble() != null) {
            if (!Files.isRegularFile(arm.preamble())) {
                throw new IllegalArgumentException("No existe el fichero de preámbulo: " + arm.preamble());
            }
            byte[] bytes = Files.readAllBytes(arm.preamble());
            preambleText = new String(bytes, StandardCharsets.UTF_8);
            preambleName = arm.preamble().getFileName().toString();
            preambleSha = sha256Hex12(bytes);
        }
        String suffixText = "";
        if (arm.suffix() != null) {
            if (!Files.isRegularFile(arm.suffix())) {
                throw new IllegalArgumentException("No existe el fichero de sufijo: " + arm.suffix());
            }
            suffixText = Files.readString(arm.suffix(), StandardCharsets.UTF_8);
        }
        String version = versions.computeIfAbsent(arm.agent(), a -> detectAgentVersion(jsonProfile));
        return new PreparedArm(arm, jsonProfile, version, preambleName, preambleSha, preambleText, suffixText,
                config.benchRunFile(benchName, arm.label()));
    }

    private static void checkPromptSizes(List<PreparedArm> prepared, List<BenchTask> tasks) {
        for (PreparedArm pa : prepared) {
            if (!pa.profile().usesPromptArg()) {
                continue;
            }
            for (BenchTask t : tasks) {
                String prompt = buildPrompt(pa.preambleText(), "", t.instruction(), renderSuffix(pa.suffixText(), t.oracleCmd()));
                int promptBytes = prompt.getBytes(StandardCharsets.UTF_8).length;
                if (promptBytes > AgentProfile.MAX_PROMPT_ARG_BYTES) {
                    throw new IllegalArgumentException(
                            "El prompt de la tarea '" + t.id() + "' en el brazo '" + pa.arm().label() + "' ("
                                    + promptBytes + " B) supera el limite de 100 KB ("
                                    + AgentProfile.MAX_PROMPT_ARG_BYTES
                                    + " B) para pasarlo por argumento (" + pa.profile().promptFlag() + ")");
                }
            }
        }
    }

    /** La ficha se calcula una vez por tarea, sobre la base limpia (sin oraculo), y la usan todos los brazos. */
    private static FichaOutcome computeFicha(
            AppConfig config, GitClient git, TaskContext ctx, List<String> launcher, PrintStream out)
            throws InterruptedException {
        BenchTask task = ctx.task();
        Path wt = BenchWorktree.newPath(config, "ficha-" + task.id());
        Path instructionFile = null;
        try {
            git.addDetachedWorktree(ctx.repo().path(), wt, task.baseCommit());
            instructionFile = Files.createTempFile(config.benchWorktreesDir(), "ficha-", ".txt");
            Files.writeString(instructionFile, task.instruction(), StandardCharsets.UTF_8);
            return new FichaOutcome(BenchFicha.fetch(launcher, wt, instructionFile, ctx.timeoutSec()), "");
        } catch (IOException | IllegalArgumentException e) {
            out.printf("[%s] La ficha falló: %s%n", task.id(), e.getMessage());
            return new FichaOutcome(null, e.getMessage());
        } finally {
            if (instructionFile != null) {
                try {
                    Files.deleteIfExists(instructionFile);
                } catch (IOException ignored) {
                    // el fichero temporal queda en el scratch del banco
                }
            }
            git.removeWorktreeForce(ctx.repo().path(), wt);
        }
    }

    private static BenchRunRecord runSingleAttempt(
            AppConfig config,
            GitClient git,
            AgentRunner runner,
            TaskContext ctx,
            int rep,
            PreparedArm pa,
            String effortOverride,
            FichaOutcome ficha,
            Path tmpBase,
            long minFreeBytes,
            long maxTmpBytes,
            PrintStream out) throws IOException, InterruptedException {
        BenchTask task = ctx.task();
        RepoConfig repo = ctx.repo();
        BenchArm arm = pa.arm();
        String model = firstNonBlank(arm.model(), repo.model(), config.agentModel());
        String effort = firstNonBlank(effortOverride, repo.effort(), config.agentEffort());
        if (ficha != null && ficha.ficha() == null) {
            return fichaFailureRecord(task, rep, pa, model);
        }
        String fichaText = ficha == null ? "" : ficha.ficha().text();
        StrongTest strong = arm.strongTest() ? ctx.strong() : null;
        boolean withStrongTest = strong != null && strong.entersStrongArm();
        String visibleCommand = arm.strongTest() ? strong.command() : task.oracleCmd();
        String suffix = arm.strongTest() && !withStrongTest ? "" : renderSuffix(pa.suffixText(), visibleCommand);
        String prompt = buildPrompt(pa.preambleText(), fichaText, task.instruction(), suffix);
        Boolean fichaCubre = ficha == null ? null : ficha.ficha().covers(ctx.changedFiles());
        Integer fichaChars = ficha == null ? null : fichaText.length();

        BenchRunGuard.checkFreeSpace(tmpBase, minFreeBytes);
        String runId = task.id() + "-r" + rep + "-" + UUID.randomUUID().toString().substring(0, 8);
        Path runTmp = BenchRunGuard.allocateRunTmp(tmpBase, runId);
        Map<String, String> extraEnv = BenchRunGuard.buildEnv(runTmp, runId);

        Path wt = BenchWorktree.newPath(config, task.id());
        AtomicReference<Path> runDirRef = new AtomicReference<>();
        AtomicReference<Process> activeProcRef = new AtomicReference<>();
        BenchRunGuard.Watcher watcher = new BenchRunGuard.Watcher(runTmp, runId, wt, maxTmpBytes);
        long startNs = System.nanoTime();
        boolean effectiveOracleVisible = arm.effectiveOracleVisible(task);
        try {
            git.addDetachedWorktree(repo.path(), wt, task.baseCommit());
            if (effectiveOracleVisible) {
                git.checkoutFilesFromCommit(wt, task.sourceCommit(), task.oracleFiles());
            }
            if (withStrongTest) {
                strong.copyFilesTo(ctx.strongDir(), wt);
            }
            if (arm.tool()) {
                git.addToInfoExclude(repo.path(), ".idefalso/");
            }
            String baselineCommit = git.commitAllBaseline(wt, "bench-base");

            AgentInvocation invocation = new AgentInvocation(
                    repo.id(),
                    "bench-" + task.id() + "-r" + rep,
                    prompt,
                    wt,
                    repo.javaHome(),
                    pa.profile(),
                    model,
                    effort,
                    repo.agent(),
                    true,
                    ctx.timeoutSec(),
                    0,
                    arm.tool(),
                    extraEnv);
            AgentRunner.RunResult agentRes = runner.execute(
                    invocation,
                    runDirRef::set,
                    proc -> {
                        activeProcRef.set(proc);
                        watcher.setActiveProcess(proc);
                    },
                    null);
            watcher.close();
            boolean tmpExceeded = watcher.exceeded();

            AgentUsage usage = AgentUsage.parse(arm.agent(), agentRes.runDir().resolve("stdout.log"));
            EnvOutcome env = classifyEnvFailure(tmpExceeded, agentRes, usage, arm.agent());
            boolean envFailure = env.failure();
            String envType = env.type();

            List<String> touchedFiles = git.touchedFilesSince(wt, baselineCommit);
            boolean suspicious = task.isSuspicious(touchedFiles, effectiveOracleVisible)
                    || (withStrongTest && RepoPathRules.touchesAnyPath(touchedFiles, strong.files()));
            Path runDir = agentRes.runDir();
            runDirRef.set(runDir);
            BenchEvidence.writeAgentDiff(wt, baselineCommit, runDir, out);
            MapaUsage mapa = arm.tool() ? MapaUsage.collect(wt, runDir) : null;
            boolean passed = false;
            Boolean suitePassed = null;
            String oracleOutcome = "";
            Integer oracleTests = null;
            Boolean strongPassed = null;
            if (!envFailure && withStrongTest) {
                strongPassed = runStrongTest(wt, repo, task, strong, ctx, extraEnv, runDir, out);
            }
            if (!envFailure) {
                // Pone (o reaplica) el oraculo para que el agente no pueda alterar los tests que lo evaluan
                git.checkoutFilesFromCommit(wt, task.sourceCommit(), task.oracleFiles());
                ide.SurefireReportReader.Snapshot snap = ide.SurefireReportReader.Snapshot.capture(wt);
                ExternalProcess.Result oracleRes = BenchProcess.run(wt, repo.javaHome(), task.oracleDir(),
                        CommandLine.splitCommand(task.oracleCmd()), ctx.timeoutSec(), extraEnv);
                ide.SurefireReportReader.Summary summary = ide.SurefireReportReader.Summary.EMPTY;
                OracleOutcome outcome;
                if (oracleRes.timedOut()) {
                    outcome = OracleOutcome.TIEMPO;
                } else {
                    try {
                        summary = snap.readNewReports();
                        outcome = OracleOutcome.of(oracleRes, summary);
                    } catch (ide.SurefireReportReader.UnreadableReportException e) {
                        outcome = OracleOutcome.FALLO_BUILD;
                    }
                }
                oracleOutcome = outcome.name();
                oracleTests = summary.executedTests();
                passed = (outcome == OracleOutcome.PASA);
                BenchEvidence.writeProcessLog(runDir, BenchEvidence.ORACLE_LOG, oracleRes, out);
                Optional<List<String>> suiteCmd = SuiteSpec.command(task, touchedFiles);
                if (suiteCmd.isPresent()) {
                    SuiteRun.Outcome suite = SuiteRun.run(wt, repo.javaHome(), task.oracleDir(), suiteCmd.get(),
                            ctx.timeoutSec(), task.knownFailures(), extraEnv);
                    suitePassed = suite.passed();
                    BenchEvidence.writeProcessLog(runDir, BenchEvidence.SUITE_LOG, suite.process(), out);
                }
            }
            double seconds = (System.nanoTime() - startNs) / 1_000_000_000.0;
            String recordedModel = !model.isBlank() ? model
                    : (usage.model() != null ? usage.model() : "");
            return new BenchRunRecord(
                    task.id(),
                    rep,
                    passed,
                    envFailure,
                    envType,
                    seconds,
                    usage.nanoAiu(),
                    usage.premiumRequests(),
                    recordedModel,
                    pa.agentVersion(),
                    touchedFiles,
                    suspicious,
                    arm.agent(),
                    usage.inputTokens(),
                    usage.cacheReadTokens(),
                    usage.cacheWriteTokens(),
                    usage.outputTokens(),
                    usage.turns(),
                    usage.costUsd(),
                    usage.agentStatus(),
                    pa.preambleName(),
                    pa.preambleSha(),
                    arm.label(),
                    fichaCubre,
                    fichaChars,
                    mapa == null ? null : mapa.queries(),
                    mapa == null ? null : mapa.types(),
                    suitePassed,
                    runDir.toAbsolutePath().normalize().toString(),
                    oracleOutcome,
                    oracleTests,
                    strong == null ? "" : strong.kind().id(),
                    strongPassed);
        } finally {
            watcher.close();
            Process proc = activeProcRef.get();
            if (proc != null && proc.isAlive()) {
                ProcessTree.kill(proc);
            }
            BenchRunGuard.killStrayProcesses(runId, runTmp, wt);
            long tmpBytes = BenchRunGuard.measureAndClean(
                    runTmp, runDirRef.get(), watcher.peakBytes(), watcher.exceeded());
            out.printf(Locale.ROOT, "[%s] rep %d [%s] tmp=%.2f MiB%s%n",
                    task.id(), rep, arm.label(), tmpBytes / (double) BenchRunGuard.MIB,
                    watcher.exceeded() ? " (tmp_excedido)" : "");
            git.removeWorktreeForce(repo.path(), wt);
        }
    }

    /** Un fallo de entorno es de la maquina o del servicio, no del agente: tmp excedido, cuota, red, sesion. */
    static EnvOutcome classifyEnvFailure(boolean tmpExceeded, AgentRunner.RunResult agentRes, AgentUsage usage, String agent) {
        if (tmpExceeded) {
            return new EnvOutcome(true, "tmp_excedido");
        }
        Optional<AgentErrorClassifier.Match> envMatch = AgentErrorClassifier.classify(agentRes);
        if (envMatch.isEmpty() && usage.agentError()) {
            envMatch = AgentErrorClassifier.classify(agentRes.stdout(), agentRes.stderr(), 1, agentRes.timedOut());
        }
        return new EnvOutcome(envMatch.isPresent(), envMatch.map(AgentErrorClassifier.Match::family).orElse(""));
    }

    /**
     * Corre el test del modelo fuerte tal como lo escribio (el agente pudo tocarlo) y lo quita del worktree: el
     * juez no ha de depender de que ese test compile. Devuelve si paso.
     */
    private static boolean runStrongTest(
            Path wt, RepoConfig repo, BenchTask task, StrongTest strong, TaskContext ctx,
            Map<String, String> extraEnv, Path runDir, PrintStream out) throws IOException, InterruptedException {
        strong.copyFilesTo(ctx.strongDir(), wt);
        ide.SurefireReportReader.Snapshot snap = ide.SurefireReportReader.Snapshot.capture(wt);
        ExternalProcess.Result res = BenchProcess.run(wt, repo.javaHome(), task.oracleDir(),
                CommandLine.splitCommand(strong.command()), ctx.timeoutSec(), extraEnv);
        strong.deleteFilesFrom(wt);
        BenchEvidence.writeProcessLog(runDir, BenchEvidence.STRONG_LOG, res, out);
        ide.SurefireReportReader.Summary summary = ide.SurefireReportReader.Summary.EMPTY;
        if (!res.timedOut()) {
            try {
                summary = snap.readNewReports();
            } catch (ide.SurefireReportReader.UnreadableReportException e) {
                return false;
            }
        }
        return OracleOutcome.of(res, summary) == OracleOutcome.PASA;
    }

    /** Sin ficha no se gasta el agente: la ejecucion cuenta como fallo de entorno de tipo «ficha». */
    private static BenchRunRecord fichaFailureRecord(BenchTask task, int rep, PreparedArm pa, String model) {
        return new BenchRunRecord(
                task.id(), rep, false, true, "ficha", 0.0, null, null, model, pa.agentVersion(),
                List.of(), false, pa.arm().agent(), null, null, null, null, null, null, "",
                pa.preambleName(), pa.preambleSha(), pa.arm().label(), null, null, null, null, null);
    }

    public static String normalizeAgentName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "copilot";
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (!"copilot".equals(norm) && !"claude".equals(norm) && !"agy".equals(norm)) {
            throw new IllegalArgumentException("Agente desconocido (use copilot|claude|agy): " + raw);
        }
        return norm;
    }

    public static AgentProfile resolveAgentProfile(AppConfig config, String agentName) throws IOException {
        AgentProfile base;
        if ("claude".equals(agentName)) {
            Path settingsFile = ensureClaudeSandboxSettings(config);
            base = AgentProfile.named("claude", settingsFile);
        } else {
            base = "copilot".equals(agentName)
                    ? config.agentProfile()
                    : AgentProfile.named(agentName);
        }
        String override = config.agentCommandOverride(agentName);
        if (!override.isBlank()) {
            return base.withCommand(override);
        }
        return base;
    }

    private static Path ensureClaudeSandboxSettings(AppConfig config) throws IOException {
        Files.createDirectories(config.homeDir());
        Path settingsFile = config.claudeSandboxSettingsFile();
        String expected = AgentProfile.CLAUDE_SANDBOX_SETTINGS_JSON;
        if (!Files.isRegularFile(settingsFile)
                || !expected.equals(Files.readString(settingsFile, StandardCharsets.UTF_8))) {
            Files.writeString(settingsFile, expected, StandardCharsets.UTF_8);
        }
        return settingsFile;
    }

    private static String renderSuffix(String suffixTemplate, String visibleCommand) {
        if (suffixTemplate == null || suffixTemplate.isBlank()) {
            return "";
        }
        return suffixTemplate.replace("{{oraculo.cmd}}", visibleCommand);
    }

    static String buildPrompt(String preambleText, String fichaText, String instruction, String suffixText) {
        StringBuilder sb = new StringBuilder();
        if (preambleText != null && !preambleText.isEmpty()) {
            sb.append(preambleText).append(preambleText.endsWith("\n") ? "---\n" : "\n---\n");
        }
        if (fichaText != null && !fichaText.isBlank()) {
            sb.append(FICHA_HEADER).append(fichaText.strip()).append("\n---\n");
        }
        sb.append(instruction);
        if (suffixText != null && !suffixText.isBlank()) {
            sb.append("\n---\n").append(suffixText.strip());
        }
        return sb.toString();
    }

    private static String sha256Hex12(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(12);
            for (int i = 0; i < 6; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    private static String detectAgentVersion(AgentProfile profile) {
        try {
            List<String> base = new ArrayList<>(CommandLine.splitCommand(profile.command()));
            if (base.isEmpty()) {
                return "";
            }
            base.add("--version");
            List<String> finalCmd = CommandLine.prepareForExecution(base, List.of());
            ExternalProcess.Result res = ExternalProcess.run(finalCmd, Path.of("").toAbsolutePath(), 10_000L);
            if (!res.timedOut() && res.exitCode() == 0) {
                String line = res.stdout().trim().split("\\R", 2)[0].trim();
                if (!line.isEmpty()) {
                    return line;
                }
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
        return "";
    }

    static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }
}
