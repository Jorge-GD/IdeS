package ide.pr;

import ide.AppConfig;
import ide.RepoConfig;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;

/**
 * Comando CLI: ide pr <repo> [--json].
 */
public final class PrCommand {

    private PrCommand() {}

    public static int handle(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length >= 2 && "crear".equals(args[1])) {
            return PrDeliveryCommand.handlePrCreate(args, config, repoStore, out, err);
        }
        boolean json = false;
        String repoTarget = "";

        for (int i = 1; i < args.length; i++) {
            String tok = args[i];
            if ("--json".equals(tok)) {
                json = true;
            } else if ("-h".equals(tok) || "--help".equals(tok)) {
                out.println("Uso: ide pr <repo> [--json]");
                return 0;
            } else if (tok.startsWith("-")) {
                err.println("Opción desconocida en pr: " + tok);
                err.println("Uso: ide pr <repo> [--json]");
                return 2;
            } else if (repoTarget.isEmpty()) {
                repoTarget = tok;
            } else {
                err.println("Argumento inesperado en pr: " + tok);
                err.println("Uso: ide pr <repo> [--json]");
                return 2;
            }
        }

        if (repoTarget.isEmpty()) {
            err.println("Falta <repo>. Uso: ide pr <repo> [--json]");
            return 2;
        }

        RepoConfig repo = PrRepoResolver.resolve(repoStore, repoTarget);
        if (repo == null) {
            err.println("Repositorio no encontrado: " + repoTarget);
            return 2;
        }

        PrChecksReport report = new PrChecksService(config).inspect(repo);
        if (!report.ghAvailable()) {
            if (json) {
                out.println(PrChecksJson.toJson(report));
            } else {
                err.println(report.ghError());
            }
            return 2;
        }

        if (json) {
            out.println(PrChecksJson.toJson(report));
            return report.exitCode();
        }

        if (!report.hasPr()) {
            out.println("Sin PR abierta para la rama '" + report.branch() + "'.");
            return 0;
        }

        out.println("PR #" + report.prNumber() + " [" + report.estado().name() + "]"
                + (report.draft() ? " (borrador: no se puede juntar)" : "")
                + " -> " + report.baseBranch() + " | " + report.prTitle());

        if (report.estado() == PrChecksReport.Status.SIN_CHECKS) {
            out.println("sin checks todavía (ningún check reportado en esta rama).");
        } else if (report.noChecksReported()) {
            out.println("Sin checks reportados en esta rama.");
        }

        for (PrChecksReport.MissingCheck m : report.missingChecks()) {
            out.println("FALTA\t" + m.name() + (m.hint().isBlank() ? "" : "\tpista: " + m.hint()));
        }

        for (PrChecksReport.CheckDetail c : report.checks()) {
            out.println((c.clasificado() ? c.bucket() : "sin clasificar") + "\t" + c.name() + "\t" + c.state()
                    + (c.workflow().isBlank() ? "" : "\t" + c.workflow()));
        }

        for (PrChecksReport.FailedLog fl : report.failedLogs()) {
            out.println();
            if (fl.savedPath().isBlank()) {
                out.println("Sin log (" + fl.checkName() + "): " + String.join(" ", fl.lines()));
                continue;
            }
            out.println("Log fallido (" + fl.checkName() + ", " + fl.totalLines() + " líneas, guardado en " + fl.savedPath() + "):");
            for (String line : fl.lines()) {
                out.println("  " + line);
            }
        }
        return report.exitCode();
    }
}
