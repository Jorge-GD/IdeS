package ide.bench;

import ide.AppConfig;
import ide.CommandLine;
import ide.ExternalProcess;
import ide.GitClient;
import ide.RepoConfig;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Comprueba, sin agentes, cuantas tareas de un banco valen como oraculo oculto: sus tests deben
 * compilar contra el src/main de la base y fallar al ejecutarse. No cambia ninguna tarea.
 */
public final class BenchCheck {

    private BenchCheck() {}

    private record Verdict(BenchTask task, OracleOutcome outcome, String detail) {
        boolean valid() {
            return outcome == OracleOutcome.FALLA;
        }
    }

    public static int run(
            AppConfig config, RepoStore repoStore, GitClient git, String benchName, PrintStream out)
            throws IOException, InterruptedException {
        List<BenchTask> tasks = BenchTask.loadAll(config.benchDir(benchName));
        if (tasks.isEmpty()) {
            throw new IllegalArgumentException(
                    "El banco '" + benchName + "' no tiene tareas en " + config.benchDir(benchName));
        }
        List<Verdict> verdicts = new ArrayList<>();
        for (BenchTask task : tasks) {
            Verdict verdict = check(config, repoStore, git, task);
            verdicts.add(verdict);
            out.printf("[%s] %s%s%n", task.id(), verdict.valid() ? "vale como oculta" : "NO vale: " + verdict.detail(),
                    task.oracleVisible() ? "" : " (ya es oculta)");
        }
        long valid = verdicts.stream().filter(Verdict::valid).count();
        out.println();
        out.println("Valen como ocultas: " + valid + " de " + verdicts.size() + ".");
        for (Verdict v : verdicts) {
            if (!v.valid()) {
                out.println("  NO vale " + v.task().id() + ": " + v.detail());
            }
        }
        return 0;
    }

    private static Verdict check(AppConfig config, RepoStore repoStore, GitClient git, BenchTask task)
            throws IOException, InterruptedException {
        RepoConfig repo = repoStore.load(task.repoId());
        Path wt = BenchWorktree.newPath(config, "check-" + task.id());
        try {
            git.addDetachedWorktree(repo.path(), wt, task.baseCommit());
            git.checkoutFilesFromCommit(wt, task.sourceCommit(), task.oracleFiles());
            ide.SurefireReportReader.Snapshot snap = ide.SurefireReportReader.Snapshot.capture(wt);
            ExternalProcess.Result res = BenchProcess.run(wt, repo.javaHome(), task.oracleDir(),
                    CommandLine.splitCommand(task.oracleCmd()), task.timeoutSec());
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
            return new Verdict(task, outcome, switch (outcome) {
                case FALLA -> "compila contra la base y falla";
                case NO_COMPILA -> "no compila contra el src/main de la base: " + firstError(res);
                case FALLO_BUILD -> "fallo de build/infraestructura en el oráculo: " + firstBuildErr(res);
                case PASA -> "el oráculo pasa en la base: no mide nada";
                case TIEMPO -> "el oráculo agota el tiempo (" + task.timeoutSec() + " s)";
                case SIN_TESTS -> "el oráculo no ejecutó ningún test en XMLs frescos";
            });
        } finally {
            git.removeWorktreeForce(repo.path(), wt);
        }
    }

    private static String firstError(ExternalProcess.Result res) {
        String error = OracleOutcome.firstCompileError(res);
        return error.isEmpty() ? "sin línea de error reconocible" : error;
    }

    private static String firstBuildErr(ExternalProcess.Result res) {
        String error = ide.BuildVerdictClassifier.firstBuildError(res.stdout(), res.stderr());
        return error.isEmpty() ? "sin detalle de error" : error;
    }
}
