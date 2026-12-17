package ide.revision;

import ide.pr.SimpleJson;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Lee la respuesta del agente: un objeto JSON entre una línea «&lt;&lt;&lt;REVISION» y otra «REVISION&gt;&gt;&gt;».
 * Todo lo demás de su texto se ignora; cada campo es texto y nunca se interpreta.
 */
public final class RevisionResponse {

    public static final String START = "<<<REVISION";
    public static final String END = "REVISION>>>";

    public record Hallazgo(String regla, String fichero, String lado, long linea, String cita, String quePasa) {}

    public record Parsed(List<Hallazgo> hallazgos, String falta) {}

    /** La respuesta no se puede leer; el motivo es lo que se le dice al agente en el reintento. */
    public static final class FormatException extends Exception {
        public FormatException(String message) {
            super(message);
        }
    }

    private RevisionResponse() {}

    public static Parsed parse(String text) throws FormatException {
        String json = lastBlock(text);
        if (json == null) {
            throw new FormatException("faltan las marcas " + START + " y " + END);
        }
        Map<String, Object> root;
        try {
            root = SimpleJson.parseObject(json);
        } catch (RuntimeException e) {
            throw new FormatException("el JSON entre las marcas no se lee (" + e.getMessage() + ")");
        }
        if (!(root.get("hallazgos") instanceof List<?> raw)) {
            throw new FormatException("falta la lista \"hallazgos\"");
        }
        List<Hallazgo> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            out.add(hallazgo(raw.get(i), i + 1));
        }
        Object falta = root.get("falta");
        if (falta != null && !(falta instanceof String)) {
            throw new FormatException("el campo \"falta\" no es texto");
        }
        return new Parsed(List.copyOf(out), falta == null ? "" : ((String) falta).trim());
    }

    private static Hallazgo hallazgo(Object raw, int n) throws FormatException {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new FormatException("el hallazgo " + n + " no es un objeto");
        }
        String regla = text(map, "regla", n);
        if (RevisionRule.of(regla).isEmpty()) {
            throw new FormatException("hallazgo " + n + ": \"regla\" debe ser de R1 a R8");
        }
        String fichero = text(map, "fichero", n);
        if (fichero.isBlank()) {
            throw new FormatException("hallazgo " + n + ": \"fichero\" está vacío");
        }
        String lado = text(map, "lado", n);
        if (!"nuevo".equals(lado) && !"antes".equals(lado)) {
            throw new FormatException("hallazgo " + n + ": \"lado\" debe ser nuevo o antes");
        }
        if (!(map.get("linea") instanceof Long linea) || linea < 1) {
            throw new FormatException("hallazgo " + n + ": \"linea\" debe ser un entero desde 1");
        }
        String cita = text(map, "cita", n);
        int sinEspacios = cita.replaceAll("(?U)\\s", "").length();
        if (sinEspacios < 6 || cita.length() > 120) {
            throw new FormatException("hallazgo " + n + ": \"cita\" debe tener al menos 6 caracteres sin espacios y 120 como mucho");
        }
        String quePasa = text(map, "que_pasa", n);
        if (quePasa.isBlank() || quePasa.length() > 300) {
            throw new FormatException("hallazgo " + n + ": \"que_pasa\" debe tener de 1 a 300 caracteres");
        }
        return new Hallazgo(regla, fichero, lado, linea, cita, quePasa);
    }

    private static String text(Map<?, ?> map, String key, int n) throws FormatException {
        if (map.get(key) instanceof String s) {
            return s;
        }
        throw new FormatException("hallazgo " + n + ": falta el campo \"" + key + "\" o no es texto");
    }

    /** El último bloque completo: una línea de inicio, y después una línea de fin. */
    private static String lastBlock(String text) {
        if (text == null) {
            return null;
        }
        String[] lines = text.split("\\R", -1);
        String found = null;
        int start = -1;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (START.equals(line)) {
                start = i;
            } else if (END.equals(line) && start >= 0) {
                found = String.join("\n", List.of(lines).subList(start + 1, i));
                start = -1;
            }
        }
        return found;
    }
}
