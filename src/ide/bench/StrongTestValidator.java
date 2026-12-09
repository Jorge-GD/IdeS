package ide.bench;

import ide.AppConfig;
import ide.BuildVerdictClassifier;
import ide.CommandLine;
import ide.ExternalProcess;
import ide.GitClient;
import ide.RepoConfig;
import ide.RepoStore;
import ide.SurefireReportReader;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Fase 1b de la A2a, sin tokens: decide si el test que escribió el modelo fuerte vale. Debe fallar en
 * commit.base (y se apunta cómo) y pasar en commit.origen con el test puesto.
 */
final class StrongTestValidator {

    private static final int MAX_DETAIL_CHARS = 160;

    private StrongTestValidator() {}

    private record Run(OracleOutcome outcome, SurefireReportReader.Summary summary, ExternalProcess.Result process) {}

    static List<StrongTest> run(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            String benchName,
            int timeoutOverrideSec,
            BenchExecutor.RunOptions options,
            PrintStream out) throws IOException, InterruptedException {
        BenchExecutor.RunOptions opts = options == null ? BenchExecutor.RunOptions.DEFAULT : options;
        List<BenchTask> allTasks = BenchTask.loadAll(config.benchDir(benchName));
        if (allTasks.isEmpty()) {
            throw new IllegalArgumentException("El banco '" + benchName + "' no tiene tareas en " + config.benchDir(benchName));
        }
        Path tmpBase = (opts.tmpDir() != null ? opts.tmpDir() : config.homeDir().resolve("tmp"))
                .toAbsolutePath().normalize();
        BenchRunGuard.checkFreeSpace(tmpBase, Math.round(opts.minFreeGib() * BenchRunGuard.GIB));

        List<StrongTest> validated = new ArrayList<>();
        for (BenchTask task : BenchExecutor.filterTasks(allTasks, opts.taskFilter())) {
            Path taskDir = config.benchStrongTestsDir(benchName).resolve(task.id());
            if (!Files.isRegularFile(StrongTest.propertiesFile(taskDir))) {
                out.printf("[%s] sin test del modelo fuerte: corra bench test-escribir%n", task.id());
                continue;
            }
            StrongTest strong = StrongTest.load(taskDir);
            if (strong.envFailure()) {
                out.printf("[%s] la escritura fallo por el entorno (%s): no se valida%n", task.id(), strong.envFailureType());
                continue;
            }
            RepoConfig repo = repoStore.load(task.repoId());
            int timeoutSec = timeoutOverrideSec > 0 ? timeoutOverrideSec : task.timeoutSec();
            StrongTest result = validate(config, git, repo, task, strong, taskDir, timeoutSec, tmpBase);
            result.save(taskDir);
            validated.add(result);
            out.printf(Locale.ROOT, "[%s] %s%s (base %s, origen %s)%n", task.id(), result.kind().id(),
                    result.red() == null ? "" : ", rojo por " + result.red().id(),
                    result.baseOutcome().isEmpty() ? "-" : result.baseOutcome(),
                    result.originOutcome().isEmpty() ? "-" : result.originOutcome());
        }
        return validated;
    }

    private static StrongTest validate(
            AppConfig config, GitClient git, RepoConfig repo, BenchTask task, StrongTest strong, Path taskDir,
            int timeoutSec, Path tmpBase) throws IOException, InterruptedException {
        if (StrongTest.command(task.oracleCmd(), strong.files()).isEmpty()) {
            return strong.withValidation(StrongTest.Kind.SIN_TEST, null,
                    "no deja ninguna clase de test", "", "");
        }
        Run base = runAt(config, git, repo, task, strong, taskDir, task.baseCommit(), timeoutSec, tmpBase);
        String baseName = base.outcome().name();
        if (base.outcome() == OracleOutcome.PASA) {
            return strong.withValidation(StrongTest.Kind.YA_PASA, null, "pasa en commit.base", baseName, "");
        }
        if (base.outcome() == OracleOutcome.SIN_TESTS) {
            return strong.withValidation(StrongTest.Kind.SIN_TEST, null,
                    "la orden no ejecuta ningun test", baseName, "");
        }
        StrongTest.Red red = redOf(base.outcome(), base.summary());
        String detail = redDetail(base);
        Run origin = runAt(config, git, repo, task, strong, taskDir, task.sourceCommit(), timeoutSec, tmpBase);
        StrongTest.Kind kind = origin.outcome() == OracleOutcome.PASA
                ? StrongTest.Kind.VALE : StrongTest.Kind.NO_PASA_CON_SOLUCION;
        return strong.withValidation(kind, red, detail, baseName, origin.outcome().name());
    }

    /** Asercion si solo falla por una aserción; error si hubo excepcion, fallo de build o se agoto el tiempo. */
    static StrongTest.Red redOf(OracleOutcome outcome, SurefireReportReader.Summary summary) {
        return switch (outcome) {
            case NO_COMPILA -> StrongTest.Red.NO_COMPILA;
            case FALLA -> summary.errors() > 0 ? StrongTest.Red.ERROR : StrongTest.Red.ASERCION;
            default -> StrongTest.Red.ERROR;
        };
    }

    private static String redDetail(Run run) {
        String text = switch (run.outcome()) {
            case NO_COMPILA -> OracleOutcome.firstCompileError(run.process());
            case FALLA -> run.summary().failureDetails().isEmpty() ? "" : run.summary().failureDetails().get(0).message();
            case TIEMPO -> "tiempo agotado";
            default -> BuildVerdictClassifier.classify(run.process().timedOut(), run.process().exitCode(),
                    run.process().stdout(), run.process().stderr(), run.summary()).detail();
        };
        String clean = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        return clean.length() <= MAX_DETAIL_CHARS ? clean : clean.substring(0, MAX_DETAIL_CHARS);
    }

    /** Worktree en el commit con el test puesto; corre la orden del test; lo deja todo limpio. */
    private static Run runAt(
            AppConfig config, GitClient git, RepoConfig repo, BenchTask task, StrongTest strong, Path taskDir,
            String commit, int timeoutSec, Path tmpBase) throws IOException, InterruptedException {
        String runId = "v-" + task.id() + "-" + UUID.randomUUID().toString().substring(0, 8);
        Path runTmp = BenchRunGuard.allocateRunTmp(tmpBase, runId);
        Map<String, String> env = BenchRunGuard.buildEnv(runTmp, runId);
        Path wt = BenchWorktree.newPath(config, "v-" + task.id());
        try {
            git.addDetachedWorktree(repo.path(), wt, commit);
            strong.copyFilesTo(taskDir, wt);
            SurefireReportReader.Snapshot snap = SurefireReportReader.Snapshot.capture(wt);
            ExternalProcess.Result res = BenchProcess.run(wt, repo.javaHome(), task.oracleDir(),
                    CommandLine.splitCommand(strong.command()), timeoutSec, env);
            SurefireReportReader.Summary summary = SurefireReportReader.Summary.EMPTY;
            OracleOutcome outcome;
            if (res.timedOut()) {
                outcome = OracleOutcome.TIEMPO;
            } else {
                try {
                    summary = snap.readNewReports();
                    outcome = OracleOutcome.of(res, summary);
                } catch (SurefireReportReader.UnreadableReportException e) {
                    outcome = OracleOutcome.FALLO_BUILD;
                }
            }
            return new Run(outcome, summary, res);
        } finally {
            BenchRunGuard.killStrayProcesses(runId, runTmp, wt);
            BenchRunGuard.measureAndClean(runTmp, null, 0L, false);
            git.removeWorktreeForce(repo.path(), wt);
        }
    }
}
