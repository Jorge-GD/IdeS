package ide.bench;

import ide.BuildVerdictClassifier;
import ide.ExternalProcess;
import ide.SurefireReportReader;

/**
 * Resultado de correr el oraculo de una tarea: distingue «no compila» de «fallo de build»,
 * «compila y falla», «sin tests» y «pasa».
 */
public enum OracleOutcome {
    NO_COMPILA,
    FALLO_BUILD,
    FALLA,
    PASA,
    TIEMPO,
    SIN_TESTS;

    public static OracleOutcome of(ExternalProcess.Result result) {
        return of(result, SurefireReportReader.Summary.EMPTY);
    }

    public static OracleOutcome of(ExternalProcess.Result result, SurefireReportReader.Summary summary) {
        BuildVerdictClassifier.Decision d = BuildVerdictClassifier.classify(
                result.timedOut(), result.exitCode(), result.stdout(), result.stderr(), summary);
        return switch (d.kind()) {
            case TIEMPO -> TIEMPO;
            case NO_COMPILA -> NO_COMPILA;
            case FALLO_BUILD -> FALLO_BUILD;
            case ROJO -> FALLA;
            case SIN_TESTS -> SIN_TESTS;
            case VERDE -> PASA;
        };
    }

    public static boolean hasCompileError(ExternalProcess.Result result) {
        return BuildVerdictClassifier.hasCompileError(result.stdout(), result.stderr());
    }

    /** Primera linea de error de compilacion de la salida, sin la ruta, para explicar por que no compila. */
    public static String firstCompileError(ExternalProcess.Result result) {
        return BuildVerdictClassifier.firstCompileError(result.stdout(), result.stderr());
    }
}
