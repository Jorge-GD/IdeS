package ide.mapa;

import java.util.List;

/**
 * Lo que `ide mapa` escribe por la salida estandar y cuantos resultados tenia.
 */
record Answer(String text, int results) {

    /** Tope de resultados que se escriben; el resto se resume en una linea. */
    static final int MAX_RESULTS = 30;

    static final Answer NO_RESULTS = new Answer("Sin resultados.\n", 0);

    static Answer ofLines(List<String> lines) {
        if (lines.isEmpty()) {
            return NO_RESULTS;
        }
        StringBuilder text = new StringBuilder();
        for (String line : lines.subList(0, Math.min(lines.size(), MAX_RESULTS))) {
            text.append(line).append('\n');
        }
        if (lines.size() > MAX_RESULTS) {
            text.append('+').append(lines.size() - MAX_RESULTS).append(" más\n");
        }
        return new Answer(text.toString(), lines.size());
    }

    static Answer message(String text) {
        return new Answer(text + "\n", 0);
    }
}
