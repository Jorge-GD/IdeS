package ide.pr;

import java.util.List;

/**
 * Resultado completo de las 8 comprobaciones previas al push y propuesta de titulo y cuerpo de PR.
 */
public record PrepushReport(
        String repo,
        String branch,
        List<Check> checks,
        String tituloPropuesto,
        String cuerpoPropuesto,
        boolean configPresent,
        boolean hasOwnCommits) {

    public PrepushReport(
            String repo,
            String branch,
            List<Check> checks,
            String tituloPropuesto,
            String cuerpoPropuesto) {
        this(repo, branch, checks, tituloPropuesto, cuerpoPropuesto, true, true);
    }

    public PrepushReport(
            String repo,
            String branch,
            List<Check> checks,
            String tituloPropuesto,
            String cuerpoPropuesto,
            boolean configPresent) {
        this(repo, branch, checks, tituloPropuesto, cuerpoPropuesto, configPresent, true);
    }

    public enum Status {
        BIEN,
        MAL,
        SIN_MEDIR
    }

    public record Check(String id, Status estado, String detalle, String ubicacion) {
        public Check {
            id = id == null ? "" : id;
            estado = estado == null ? Status.SIN_MEDIR : estado;
            detalle = detalle == null ? "" : detalle;
            ubicacion = ubicacion == null ? "" : ubicacion;
        }
    }

    public boolean hasFailures() {
        return checks.stream().anyMatch(c -> c.estado() == Status.MAL);
    }

    public int exitCode() {
        return hasFailures() ? 1 : 0;
    }
}
