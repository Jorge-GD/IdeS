package ide.pr;

import java.util.List;
import java.util.Map;

/**
 * Informe completo de analisis de Sonar .xlsx (PR3).
 */
public record SonarReport(
        String repo,
        String sourceFile,
        String analysisDateIso,
        String rawDateText,
        int ficherosCambiadosTrasFecha,
        int filasEnFicherosCambiados,
        int totalLeidas,
        int totalFiltradas,
        int filasLineaRara,
        int cuadran,
        int noCuadran,
        double porcentajeNoCuadran,
        double umbralPorcentaje,
        boolean pareceViejo,
        String avisoViejo,
        Map<String, Integer> porTipo,
        Map<String, Integer> porGravedad,
        List<XlsxReader.RuleSummary> issuesByRule,
        List<IssueRow> rows,
        List<GroupCount> byFile,
        List<GroupCount> byFamily) {

    public record IssueRow(
            int rowNum,
            String severity,
            String issueType,
            String message,
            String family,
            String path,
            int line,
            boolean rareLine,
            boolean cuadra,
            String motivo) {}

    public record GroupCount(String key, int total, int noCuadran) {}

    public int exitCode() {
        return pareceViejo ? 1 : 0;
    }
}
