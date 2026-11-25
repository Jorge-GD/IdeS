package ide.bench;

import ide.AgentErrorClassifier;
import ide.AgentInvocation;
import ide.AgentProfile;
import ide.AgentRunner;
import ide.AppConfig;
import ide.CommandLine;
import ide.ExternalProcess;
import ide.GitClient;
import ide.RepoConfig;
import ide.RepoStore;
import ide.TaskCatalog;
import ide.TaskDefinition;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Crea tareas validadas desde commits reales y ejecuta bancos en worktrees desechables.
 */
public final class BenchExecutor {

    private BenchExecutor() {}

    public static BenchTask createFromCommit(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            String repoId,
            String rev,
            String benchName,
            String explicitId,
            String oracleOverride,
            String instructionOverride,
            String mode,
            int timeoutSec,
            PrintStream out) throws IOException, InterruptedException {
        String effectiveMode = (mode == null || mode.isBlank()) ? "agente" : mode.trim();
        if (!"agente".equals(effectiveMode)) {
            throw new IllegalArgumentException(
                    "En A0 solo existe el modo 'agente' (recibido '" + effectiveMode + "').");
        }

        RepoConfig repo = repoStore.load(repoId);
        String effectiveBench = (benchName == null || benchName.isBlank()) ? repo.id() : benchName.trim();
        int effectiveTimeout = timeoutSec > 0 ? timeoutSec : config.agentTimeoutSec();

        String sourceCommit = git.resolveCommit(repo.path(), rev);
        String baseCommit = git.parentCommit(repo.path(), sourceCommit);
        List<String> changedFiles = git.changedNonDeletedFiles(repo.path(), baseCommit, sourceCommit);
        List<String> oracleFiles = changedFiles.stream()
                .filter(BenchTask::isOracleTestPath)
                .toList();
        if (oracleFiles.isEmpty()) {
            throw new IllegalArgumentException(
                    "El commit " + shortSha(sourceCommit)
                            + " no modifico ficheros dentro de una carpeta 'test' o 'tests'.");
        }

        String instruction = (instructionOverride != null && !instructionOverride.isBlank())
                ? instructionOverride.trim()
                : git.commitMessage(repo.path(), sourceCommit);
        if (instruction.isBlank()) {
            throw new IllegalArgumentException(
                    "El commit " + shortSha(sourceCommit) + " no tiene mensaje y no se paso --instruction.");
        }

        OracleSpec oracle = resolveOracle(config, repo.id(), oracleOverride);
        String taskId = (explicitId != null && !explicitId.isBlank())
                ? explicitId.trim()
                : BenchTask.deriveTaskId(sourceCommit, instruction);
        Path taskFile = config.benchTaskFile(effectiveBench, taskId);
        if (Files.exists(taskFile)) {
            throw new IllegalArgumentException(
                    "La tarea '" + taskId + "' ya existe en el banco '" + effectiveBench + "'.");
        }

        validateOracleOnBaseAndCommit(
                config, repo, git, baseCommit, sourceCommit, oracleFiles, oracle, effectiveTimeout, out);

        BenchTask task = new BenchTask(
                taskId,
                repo.id(),
                baseCommit,
                sourceCommit,
                instruction,
                oracle.cmd(),
                oracle.dir(),
                oracleFiles,
                effectiveMode,
                effectiveTimeout);
        task.save(taskFile);
        return task;
    }

    public static List<BenchRunRecord> runBank(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            String benchName,
            String modelOverride,
            String effortOverride,
            int repeat,
            String labelOverride,
            PrintStream out) throws IOException, InterruptedException {
        if (repeat <= 0) {
            throw new IllegalArgumentException("--repeat debe ser > 0: " + repeat);
        }
        Path benchDir = config.benchDir(benchName);
        List<BenchTask> tasks = BenchTask.loadAll(benchDir);
        if (tasks.isEmpty()) {
            throw new IllegalArgumentException("El banco '" + benchName + "' no tiene tareas en " + benchDir);
        }
        for (BenchTask t : tasks) {
            if (!"agente".equals(t.mode())) {
                throw new IllegalArgumentException(
                        "La tarea '" + t.id() + "' usa modo '" + t.mode() + "'; A0 solo ejecuta modo 'agente'.");
            }
        }

        String effectiveLabel = resolveLabel(labelOverride, modelOverride, config.agentModel());
        Path outJsonl = config.benchRunFile(benchName, effectiveLabel);
        String copilotVersion = detectCopilotVersion(config.agentProfile());
        AgentProfile jsonProfile = config.agentProfile().withJsonOutput();

        List<BenchRunRecord> created = new ArrayList<>(tasks.size() * repeat);
        for (BenchTask task : tasks) {
            RepoConfig repo = repoStore.load(task.repoId());
            String effectiveModel = firstNonBlank(modelOverride, repo.model(), config.agentModel());
            String effectiveEffort = firstNonBlank(effortOverride, repo.effort(), config.agentEffort());

            for (int rep = 1; rep <= repeat; rep++) {
                BenchRunRecord rec = runSingleAttempt(
                        config, git, runner, repo, task, rep, jsonProfile,
                        effectiveModel, effectiveEffort, copilotVersion);
                BenchRunRecord.append(outJsonl, rec);
                created.add(rec);
                String status = rec.envFailure()
                        ? "ENTORNO (" + rec.envFailureType() + ")"
                        : (rec.passed() ? "OK" : "FALLO") + (rec.suspicious() ? " [SOSPECHOSA]" : "");
                out.printf("[%s] rep %d/%d -> %s (%.2f s)%n",
                        task.id(), rep, repeat, status, rec.seconds());
            }
        }
        return created;
    }

    private static BenchRunRecord runSingleAttempt(
            AppConfig config,
            GitClient git,
            AgentRunner runner,
            RepoConfig repo,
            BenchTask task,
            int rep,
            AgentProfile jsonProfile,
            String model,
            String effort,
            String copilotVersion) throws IOException, InterruptedException {
        Path wt = newWorktreePath(config, task.id());
        long startNs = System.nanoTime();
        try {
            git.addDetachedWorktree(repo.path(), wt, task.baseCommit());
            git.checkoutFilesFromCommit(wt, task.sourceCommit(), task.oracleFiles());
            String baselineCommit = git.commitAllBaseline(wt, "bench-base");

            AgentInvocation invocation = new AgentInvocation(
                    repo.id(),
                    "bench-" + task.id() + "-r" + rep,
                    task.instruction(),
                    wt,
                    repo.javaHome(),
                    jsonProfile,
                    model,
                    effort,
                    repo.agent(),
                    true,
                    task.timeoutSec(),
                    0);
            AgentRunner.RunResult agentRes = runner.execute(invocation);
            CopilotUsage usage = CopilotUsage.parse(agentRes.runDir().resolve("stdout.log"));
            Optional<AgentErrorClassifier.Match> envMatch = AgentErrorClassifier.classify(agentRes);

            boolean envFailure = envMatch.isPresent();
            String envType = envMatch.map(AgentErrorClassifier.Match::family).orElse("");
            List<String> touchedFiles = git.touchedFilesSince(wt, baselineCommit);
            boolean suspicious = task.isSuspicious(touchedFiles);
            boolean passed = false;
            if (!envFailure) {
                // Reaplica el oraculo para que el agente no pueda alterar los tests que lo evaluan
                git.checkoutFilesFromCommit(wt, task.sourceCommit(), task.oracleFiles());
                ExternalProcess.Result oracleRes = runOracle(
                        wt, repo.javaHome(), task.oracleDir(), task.oracleCmd(), task.timeoutSec());
                passed = !oracleRes.timedOut() && oracleRes.exitCode() == 0;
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
                    copilotVersion,
                    touchedFiles,
                    suspicious);
        } finally {
            git.removeWorktreeForce(repo.path(), wt);
        }
    }

    private static void validateOracleOnBaseAndCommit(
            AppConfig config,
            RepoConfig repo,
            GitClient git,
            String baseCommit,
            String sourceCommit,
            List<String> oracleFiles,
            OracleSpec oracle,
            int timeoutSec,
            PrintStream out) throws IOException, InterruptedException {
        Path baseWt = newWorktreePath(config, "val-base");
        try {
            git.addDetachedWorktree(repo.path(), baseWt, baseCommit);
            git.checkoutFilesFromCommit(baseWt, sourceCommit, oracleFiles);
            ExternalProcess.Result baseRes = runOracle(
                    baseWt, repo.javaHome(), oracle.dir(), oracle.cmd(), timeoutSec);
            if (baseRes.timedOut()) {
                throw new IllegalArgumentException(
                        "El oráculo agotó el tiempo (" + timeoutSec + " s) en el commit padre "
                                + shortSha(baseCommit) + ".");
            }
            if (baseRes.exitCode() == 0) {
                throw new IllegalArgumentException(
                        "Rechazada: el oráculo pasó en el commit padre (" + shortSha(baseCommit)
                                + ") con los tests del commit; debe fallar en el padre.");
            }
        } finally {
            git.removeWorktreeForce(repo.path(), baseWt);
        }

        Path commitWt = newWorktreePath(config, "val-commit");
        try {
            git.addDetachedWorktree(repo.path(), commitWt, sourceCommit);
            ExternalProcess.Result commitRes = runOracle(
                    commitWt, repo.javaHome(), oracle.dir(), oracle.cmd(), timeoutSec);
            if (commitRes.timedOut()) {
                throw new IllegalArgumentException(
                        "El oráculo agotó el tiempo (" + timeoutSec + " s) en el commit "
                                + shortSha(sourceCommit) + ".");
            }
            if (commitRes.exitCode() != 0) {
                throw new IllegalArgumentException(
                        "Rechazada: el oráculo falló en el commit " + shortSha(sourceCommit)
                                + " (código " + commitRes.exitCode() + "): "
                                + summarizeOutput(commitRes.stderr(), commitRes.stdout()));
            }
        } finally {
            git.removeWorktreeForce(repo.path(), commitWt);
        }
        out.println("Validación del oráculo correcta: falla en padre (" + shortSha(baseCommit)
                + ") y pasa en commit (" + shortSha(sourceCommit) + ").");
    }

    private record OracleSpec(String cmd, String dir) {}

    private static OracleSpec resolveOracle(AppConfig config, String repoId, String oracleOverride)
            throws IOException {
        if (oracleOverride != null && !oracleOverride.isBlank()) {
            return new OracleSpec(oracleOverride.trim(), "");
        }
        Map<String, TaskDefinition> catalog = TaskCatalog.load(config.tasksFile(repoId));
        TaskDefinition testTask = catalog.get("test");
        if (testTask == null || testTask.hasSteps() || testTask.cmd().isBlank()) {
            throw new IllegalArgumentException(
                    "No se indicó --oracle y el repo '" + repoId + "' no define una tarea 'test' directa.");
        }
        List<String> resolvedTokens = CommandLine.substitute(
                CommandLine.splitArgs(testTask.cmd()),
                List.of(),
                testTask.defaultArgs(),
                testTask.port());
        String resolvedCmd = CommandLine.formatWindowsArguments(resolvedTokens);
        return new OracleSpec(resolvedCmd, testTask.dir());
    }

    private static ExternalProcess.Result runOracle(
            Path worktreeDir, String javaHome, String oracleDir, String oracleCmd, int timeoutSec)
            throws IOException, InterruptedException {
        Path execDir = (oracleDir == null || oracleDir.isBlank())
                ? worktreeDir
                : worktreeDir.resolve(oracleDir).toAbsolutePath().normalize();
        if (!Files.isDirectory(execDir)) {
            throw new IllegalArgumentException("El directorio del oráculo no existe en el worktree: " + oracleDir);
        }
        List<String> tokens = CommandLine.splitCommand(oracleCmd);
        List<String> finalCmd = CommandLine.prepareForExecution(tokens, List.of());
        return ExternalProcess.run(new ExternalProcess.Options(
                finalCmd,
                execDir,
                env -> RepoConfig.applyJavaHome(env, javaHome),
                null,
                null,
                null,
                ExternalProcess.DEFAULT_MAX_MEMORY_BYTES,
                timeoutSec * 1000L));
    }

    private static String detectCopilotVersion(AgentProfile profile) {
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

    private static Path newWorktreePath(AppConfig config, String prefix) {
        String safe = prefix.replaceAll("[^a-zA-Z0-9._-]", "-");
        return config.benchWorktreesDir().resolve(safe + "-" + UUID.randomUUID().toString().substring(0, 8));
    }

    private static String resolveLabel(String labelOverride, String modelOverride, String configModel) {
        if (labelOverride != null && !labelOverride.isBlank()) {
            return labelOverride.trim();
        }
        if (modelOverride != null && !modelOverride.isBlank()) {
            return modelOverride.trim();
        }
        if (configModel != null && !configModel.isBlank()) {
            return configModel.trim();
        }
        return "default";
    }

    private static String summarizeOutput(String stderr, String stdout) {
        String raw = (stderr != null && !stderr.isBlank()) ? stderr.trim() : (stdout == null ? "" : stdout.trim());
        if (raw.length() <= 240) {
            return raw;
        }
        return raw.substring(0, 237) + "...";
    }

    private static String shortSha(String sha) {
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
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
