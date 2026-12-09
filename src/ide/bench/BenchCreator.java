package ide.bench;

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
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Crea tareas validadas desde commits reales: el oraculo falla en el padre y pasa en el commit,
 * y la suite del modulo pasa en el commit (apuntando los tests que ya fallaban).
 */
public final class BenchCreator {

    private BenchCreator() {}

    public record NewSpec(
            String benchName,
            String id,
            String oracleCmd,
            String instruction,
            String mode,
            int timeoutSec,
            boolean hidden,
            String suiteCmd,
            String suiteMode) {}

    public static BenchTask createFromCommit(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            String repoId,
            String rev,
            NewSpec spec,
            PrintStream out) throws IOException, InterruptedException {
        String effectiveMode = (spec.mode() == null || spec.mode().isBlank()) ? "agente" : spec.mode().trim();
        if (!"agente".equals(effectiveMode)) {
            throw new IllegalArgumentException(
                    "En A0 solo existe el modo 'agente' (recibido '" + effectiveMode + "').");
        }

        RepoConfig repo = repoStore.load(repoId);
        String effectiveBench = (spec.benchName() == null || spec.benchName().isBlank())
                ? repo.id() : spec.benchName().trim();
        int effectiveTimeout = spec.timeoutSec() > 0 ? spec.timeoutSec() : config.agentTimeoutSec();

        String sourceCommit = git.resolveCommit(repo.path(), rev);
        String baseCommit = git.parentCommit(repo.path(), sourceCommit);
        List<String> changedFiles = git.changedNonDeletedFiles(repo.path(), baseCommit, sourceCommit);
        List<String> oracleFiles = changedFiles.stream()
                .filter(BenchTask::isOracleTestPath)
                .toList();
        if (oracleFiles.isEmpty()) {
            throw new IllegalArgumentException(
                    "El commit " + BenchWorktree.shortSha(sourceCommit)
                            + " no modifico ficheros dentro de una carpeta 'test' o 'tests'.");
        }

        String instruction = (spec.instruction() != null && !spec.instruction().isBlank())
                ? spec.instruction().trim()
                : git.commitMessage(repo.path(), sourceCommit);
        if (instruction.isBlank()) {
            throw new IllegalArgumentException(
                    "El commit " + BenchWorktree.shortSha(sourceCommit)
                            + " no tiene mensaje y no se paso --instruction.");
        }

        OracleSpec oracle = resolveOracle(config, repo.id(), spec.oracleCmd());
        String taskId = (spec.id() != null && !spec.id().isBlank())
                ? spec.id().trim()
                : BenchTask.deriveTaskId(sourceCommit, instruction);
        Path taskFile = config.benchTaskFile(effectiveBench, taskId);
        if (Files.exists(taskFile)) {
            throw new IllegalArgumentException(
                    "La tarea '" + taskId + "' ya existe en el banco '" + effectiveBench + "'.");
        }

        BenchTask draft = new BenchTask(taskId, repo.id(), baseCommit, sourceCommit, instruction,
                oracle.cmd(), oracle.dir(), oracleFiles, effectiveMode, effectiveTimeout,
                !spec.hidden(), spec.suiteCmd(), spec.suiteMode(), List.of());
        validateOracleOnBase(config, repo, git, draft);
        List<String> knownFailures = validateOnCommit(config, repo, git, draft, changedFiles, out);

        BenchTask task = new BenchTask(taskId, repo.id(), baseCommit, sourceCommit, instruction,
                oracle.cmd(), oracle.dir(), oracleFiles, effectiveMode, effectiveTimeout,
                !spec.hidden(), spec.suiteCmd(), spec.suiteMode(), knownFailures);
        task.save(taskFile);
        return task;
    }

    private static void validateOracleOnBase(
            AppConfig config, RepoConfig repo, GitClient git, BenchTask task)
            throws IOException, InterruptedException {
        String base = BenchWorktree.shortSha(task.baseCommit());
        Path baseWt = BenchWorktree.newPath(config, "val-base");
        try {
            git.addDetachedWorktree(repo.path(), baseWt, task.baseCommit());
            git.checkoutFilesFromCommit(baseWt, task.sourceCommit(), task.oracleFiles());
            ide.SurefireReportReader.Snapshot snap = ide.SurefireReportReader.Snapshot.capture(baseWt);
            ExternalProcess.Result res = runOracle(baseWt, repo, task);
            OracleOutcome outcome;
            if (res.timedOut()) {
                outcome = OracleOutcome.TIEMPO;
            } else {
                try {
                    outcome = OracleOutcome.of(res, snap.readNewReports());
                } catch (ide.SurefireReportReader.UnreadableReportException e) {
                    outcome = OracleOutcome.FALLO_BUILD;
                }
            }
            switch (outcome) {
                case TIEMPO -> throw new IllegalArgumentException(
                        "El oráculo agotó el tiempo (" + task.timeoutSec() + " s) en el commit padre " + base + ".");
                case PASA -> throw new IllegalArgumentException(
                        "Rechazada: el oráculo pasó en el commit padre (" + base
                                + ") con los tests del commit; debe fallar en el padre.");
                case SIN_TESTS -> throw new IllegalArgumentException(
                        "Rechazada: el oráculo no ejecutó ningún test en el commit padre (" + base + ").");
                case FALLO_BUILD -> throw new IllegalArgumentException(
                        "Rechazada: el oráculo falló el build en el commit padre (" + base + "): "
                                + ide.BuildVerdictClassifier.firstBuildError(res.stdout(), res.stderr()));
                case NO_COMPILA -> {
                    if (!task.oracleVisible()) {
                        throw new IllegalArgumentException(
                                "Rechazada como oculta: los tests del oráculo no compilan contra el src/main del padre ("
                                        + base + "): " + OracleOutcome.firstCompileError(res)
                                        + ". Si usan nombres que aún no existen, el agente no puede adivinarlos.");
                    }
                }
                case FALLA -> { }
            }
        } finally {
            git.removeWorktreeForce(repo.path(), baseWt);
        }
    }

    /** Comprueba oraculo y suite en el commit origen; devuelve los tests que ya fallaban en la suite. */
    private static List<String> validateOnCommit(
            AppConfig config, RepoConfig repo, GitClient git, BenchTask task,
            List<String> changedFiles, PrintStream out) throws IOException, InterruptedException {
        String base = BenchWorktree.shortSha(task.baseCommit());
        String source = BenchWorktree.shortSha(task.sourceCommit());
        Path commitWt = BenchWorktree.newPath(config, "val-commit");
        try {
            git.addDetachedWorktree(repo.path(), commitWt, task.sourceCommit());
            ExternalProcess.Result res = runOracle(commitWt, repo, task);
            if (res.timedOut()) {
                throw new IllegalArgumentException(
                        "El oráculo agotó el tiempo (" + task.timeoutSec() + " s) en el commit " + source + ".");
            }
            if (res.exitCode() != 0) {
                throw new IllegalArgumentException(
                        "Rechazada: el oráculo falló en el commit " + source
                                + " (código " + res.exitCode() + "): "
                                + summarizeOutput(res.stderr(), res.stdout()));
            }
            out.println("Validación del oráculo correcta: falla en padre (" + base
                    + ") y pasa en commit (" + source + ")"
                    + (task.oracleVisible() ? "." : "; compila contra el padre, así que vale como oculta."));
            return checkSuiteOnCommit(repo, task, commitWt, changedFiles, out);
        } finally {
            git.removeWorktreeForce(repo.path(), commitWt);
        }
    }

    private static List<String> checkSuiteOnCommit(
            RepoConfig repo, BenchTask task, Path commitWt, List<String> changedFiles, PrintStream out)
            throws IOException, InterruptedException {
        var command = SuiteSpec.command(task, changedFiles);
        if (command.isEmpty()) {
            out.println("Sin suite: el oráculo no trae -Dtest para quitarlo y no se indicó --suite; suite_pasa quedará vacío.");
            return List.of();
        }
        SuiteRun.Outcome suite = SuiteRun.run(
                commitWt, repo.javaHome(), task.oracleDir(), command.get(), task.timeoutSec(), List.of());
        if (suite.passed() == null) {
            throw new IllegalArgumentException(
                    "La suite agotó el tiempo (" + task.timeoutSec() + " s) en el commit "
                            + BenchWorktree.shortSha(task.sourceCommit())
                            + ". Pruebe --suite-modo paquetes.");
        }
        if (suite.passed()) {
            out.println("Suite correcta en el commit origen.");
            return List.of();
        }
        Set<String> failed = suite.failedTests();
        if (failed.isEmpty()) {
            throw new IllegalArgumentException(
                    "Rechazada: la suite falla en el commit " + BenchWorktree.shortSha(task.sourceCommit())
                            + " y no hay informe de tests para saber cuáles fallan (¿sin red o sin compilar?).");
        }
        out.println("La suite ya falla en el origen en " + failed.size()
                + " test(s); se apuntan y no se contarán: " + String.join(", ", failed));
        return List.copyOf(failed);
    }

    private static ExternalProcess.Result runOracle(Path worktree, RepoConfig repo, BenchTask task)
            throws IOException, InterruptedException {
        return BenchProcess.run(worktree, repo.javaHome(), task.oracleDir(),
                CommandLine.splitCommand(task.oracleCmd()), task.timeoutSec());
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

    private static String summarizeOutput(String stderr, String stdout) {
        String raw = (stderr != null && !stderr.isBlank()) ? stderr.trim() : (stdout == null ? "" : stdout.trim());
        if (raw.length() <= 240) {
            return raw;
        }
        return raw.substring(0, 237) + "...";
    }
}
