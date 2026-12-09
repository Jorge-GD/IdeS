package ide.pr;

import java.util.List;

/**
 * Resultado completo de los checks de una PR (PR2).
 */
public record PrChecksReport(
        String repo,
        String branch,
        Status estado,
        boolean ghAvailable,
        String ghError,
        boolean hasPr,
        int prNumber,
        String prTitle,
        String prUrl,
        boolean draft,
        String baseBranch,
        boolean noChecksReported,
        List<CheckDetail> checks,
        List<MissingCheck> missingChecks,
        List<FailedLog> failedLogs) {

    public enum Status {
        SIN_PR,
        VERDE,
        PENDIENTE,
        SIN_CLASIFICAR,
        SIN_CHECKS,
        ROJO,
        FALTA_CHECK
    }

    public record CheckDetail(String name, String state, String bucket, String workflow, String link) {
        /** Un bucket que gh no da o que no se conoce no se puede contar como verde. */
        public boolean clasificado() {
            return GhClient.isKnownBucket(bucket);
        }
    }

    public record MissingCheck(String name, String hint) {}

    /** Sin {@code savedPath} no hay log: {@code lines} lleva solo la explicacion de por que no se bajo. */
    public record FailedLog(String checkName, String runId, String savedPath, int totalLines, List<String> lines) {}

    public int exitCode() {
        if (!ghAvailable) {
            return 2;
        }
        return switch (estado) {
            case SIN_PR, VERDE -> 0;
            case PENDIENTE, SIN_CLASIFICAR, SIN_CHECKS -> 3;
            case ROJO, FALTA_CHECK -> 1;
        };
    }
}
