package ide.pr;

import ide.AppConfig;
import ide.RepoConfig;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Comando CLI: ide sonar <repo> <fichero.xlsx> [--json].
 */
public final class SonarCommand {

    private SonarCommand() {}

    public static int handle(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        boolean json = false;
        String repoTarget = "";
        String xlsxTarget = "";

        for (int i = 1; i < args.length; i++) {
            String tok = args[i];
            if ("--json".equals(tok)) {
                json = true;
            } else if ("-h".equals(tok) || "--help".equals(tok)) {
                out.println("Uso: ide sonar <repo> <fichero.xlsx> [--json]");
                return 0;
            } else if (tok.startsWith("-")) {
                err.println("Opción desconocida en sonar: " + tok);
                return 2;
            } else if (repoTarget.isEmpty()) {
                repoTarget = tok;
            } else if (xlsxTarget.isEmpty()) {
                xlsxTarget = tok;
            } else {
                err.println("Argumento inesperado en sonar: " + tok);
                return 2;
            }
        }

        if (repoTarget.isEmpty() || xlsxTarget.isEmpty()) {
            err.println("Uso: ide sonar <repo> <fichero.xlsx> [--json]");
            return 2;
        }

        RepoConfig repo = PrRepoResolver.resolve(repoStore, repoTarget);
        if (repo == null) {
            err.println("Repositorio no encontrado: " + repoTarget);
            return 2;
        }

        Path xlsxPath = Path.of(xlsxTarget).toAbsolutePath().normalize();
        if (!Files.isRegularFile(xlsxPath)) {
            err.println("No existe el fichero .xlsx: " + xlsxTarget);
            return 2;
        }

        SonarReport report;
        try {
            report = new SonarService(config).analyze(repo, xlsxPath, true);
        } catch (XlsxReader.InvalidXlsxException e) {
            err.println(e.getMessage());
            return 2;
        }

        if (json) {
            out.println(SonarJson.toJson(report));
            return report.exitCode();
        }

        out.printf(Locale.ROOT, "Sonar: %d filtradas de %d leídas (línea rara: %d)%n",
                report.totalFiltradas(), report.totalLeidas(), report.filasLineaRara());
        if (!report.analysisDateIso().isBlank()) {
            out.printf(Locale.ROOT, "el análisis es del día %s; desde entonces cambiaron %d ficheros, con %d filas del informe%n",
                    report.analysisDateIso(), report.ficherosCambiadosTrasFecha(), report.filasEnFicherosCambiados());
        } else {
            out.println("Fecha de análisis no legible en Executive Summary.");
        }
        out.printf(Locale.ROOT, "Cuadran: %d | No cuadran: %d (%.1f %%, umbral %.1f %%)%n",
                report.cuadran(), report.noCuadran(), report.porcentajeNoCuadran(), report.umbralPorcentaje());
        if (report.pareceViejo()) {
            out.println("AVISO: " + report.avisoViejo());
        }
        printCountsMap(out, "Por tipo:", report.porTipo());
        printCountsMap(out, "Por gravedad:", report.porGravedad());
        out.println("Issues by Rule:");
        if (report.issuesByRule().isEmpty()) {
            out.println("  (sin datos)");
        } else {
            for (XlsxReader.RuleSummary r : report.issuesByRule()) {
                out.println("  " + r.ruleName() + ": " + r.count());
            }
        }
        printTopGroups(out, "Por fichero (primeros 10):", report.byFile(), 10);
        printTopGroups(out, "Por familia (primeros 10):", report.byFamily(), 10);
        return report.exitCode();
    }

    private static void printCountsMap(PrintStream out, String title, java.util.Map<String, Integer> map) {
        out.println(title);
        if (map == null || map.isEmpty()) {
            out.println("  (sin datos)");
            return;
        }
        for (java.util.Map.Entry<String, Integer> e : map.entrySet()) {
            out.println("  " + e.getKey() + ": " + e.getValue());
        }
    }

    private static void printTopGroups(
            PrintStream out, String title, java.util.List<SonarReport.GroupCount> groups, int limit) {
        out.println(title);
        if (groups == null || groups.isEmpty()) {
            out.println("  (sin datos)");
            return;
        }
        int shown = Math.min(limit, groups.size());
        for (int i = 0; i < shown; i++) {
            SonarReport.GroupCount g = groups.get(i);
            out.println("  " + g.key() + ": " + g.total() + " (no cuadran: " + g.noCuadran() + ")");
        }
    }
}
