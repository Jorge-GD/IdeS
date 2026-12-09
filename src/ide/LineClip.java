package ide;

/**
 * El corte de las líneas largas que se enseñan (log de tareas y del agente, log de un check de la PR, respuestas
 * guardadas del chat): cada línea pasa de MAX_LINE_CHARS a MAX_LINE_CHARS caracteres y «… (N caracteres más)».
 * Es solo lo que se enseña: lo guardado en disco queda entero. Una sola función para todos.
 */
public final class LineClip {

    /** Lo más que se enseña de una línea. */
    public static final int MAX_LINE_CHARS = 2_000;

    private LineClip() {}

    /** Corta cada línea de text (separadas por \n) a MAX_LINE_CHARS. Una línea corta o un texto sin cortes se devuelve igual. */
    public static String clipLines(String text) {
        StringBuilder out = null;
        int start = 0;
        while (start < text.length()) {
            int nl = text.indexOf('\n', start);
            int end = nl < 0 ? text.length() : nl;
            if (end - start > MAX_LINE_CHARS) {
                if (out == null) {
                    out = new StringBuilder(text.length());
                    out.append(text, 0, start);
                }
                int cut = cutPoint(text, start);
                out.append(text, start, cut).append(moreMarker(end - cut));
                if (nl >= 0) {
                    out.append('\n');
                }
            } else if (out != null) {
                out.append(text, start, nl < 0 ? text.length() : nl + 1);
            }
            start = nl < 0 ? text.length() : nl + 1;
        }
        return out == null ? text : out.toString();
    }

    /** Dónde cortar la línea que empieza en start: MAX_LINE_CHARS después, sin partir una pareja de sustitutos. */
    public static int cutPoint(String text, int start) {
        int cut = start + MAX_LINE_CHARS;
        if (Character.isHighSurrogate(text.charAt(cut - 1)) && Character.isLowSurrogate(text.charAt(cut))) {
            cut--;
        }
        return cut;
    }

    public static String moreMarker(long chars) {
        return "… (" + chars + " caracteres más)";
    }
}
