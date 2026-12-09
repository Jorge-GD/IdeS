package ide.pr;

import ide.LineClip;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Extrae las lineas clave (Maven, quality gate y patron de pr.properties, 40 como mucho) y las 25 finales de un log
 * fallido, sin repetir. Si sobran lineas clave, lo dice con «… y N más» y la ruta del log guardado.
 * Cada linea que enseña se corta con {@link LineClip}; el log guardado queda entero.
 */
public final class PrLogFilter {

    private static final int TAIL_LINES = 25;
    private static final int MAX_KEY_LINES = 40;
    private static final List<Pattern> BUILTIN_KEY_PATTERNS = List.of(
            Pattern.compile("\\[ERROR\\]"),
            Pattern.compile("\\bBUILD FAILURE\\b"),
            Pattern.compile("\\bCOMPILATION ERROR\\b"),
            Pattern.compile("Tests run:.*(?:Failures:\\s*[1-9]|Errors:\\s*[1-9])"),
            Pattern.compile("<<<\\s*(?:FAILURE|ERROR)!"),
            Pattern.compile("(?:Assertion(?:Failed)?Error|Caused by:|Exception\\b)"),
            Pattern.compile("(?i)Quality Gate.*(?:FAILED|ERROR|RED)"),
            Pattern.compile("(?i)QUALITY GATE STATUS:\\s*(?:FAILED|ERROR)")
    );

    public record Result(int totalLines, List<String> keyLines, List<String> tailLines, List<String> combinedLines) {}

    private PrLogFilter() {}

    public static Result filter(String rawLog, String customPattern, String savedPath) {
        if (rawLog == null || rawLog.isEmpty()) {
            return new Result(0, List.of(), List.of(), List.of());
        }
        String[] lines = rawLog.replace("\r\n", "\n").split("\n", -1);
        int total = lines.length;
        while (total > 0 && lines[total - 1].isEmpty()) {
            total--;
        }
        if (total == 0) {
            return new Result(0, List.of(), List.of(), List.of());
        }

        Pattern custom = compileOptional(customPattern);
        List<Integer> keyIndexes = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            if (matchesKey(lines[i], custom)) {
                keyIndexes.add(i);
            }
        }

        Map<Integer, String> unique = new TreeMap<>();
        List<String> keyOnly = new ArrayList<>();
        for (int i : keyIndexes.subList(0, Math.min(MAX_KEY_LINES, keyIndexes.size()))) {
            String shown = LineClip.clipLines(lines[i]);
            keyOnly.add(shown);
            unique.put(i, shown);
        }
        int tailStart = Math.max(0, total - TAIL_LINES);
        List<String> tailOnly = new ArrayList<>();
        for (int i = tailStart; i < total; i++) {
            String shown = LineClip.clipLines(lines[i]);
            tailOnly.add(shown);
            unique.putIfAbsent(i, shown);
        }

        // Las lineas clave que no salen ni arriba ni en el final: se cuentan y se manda al log guardado
        long hidden = keyIndexes.stream().filter(i -> !unique.containsKey(i)).count();
        List<String> combined = new ArrayList<>(unique.size() + 1);
        boolean markerPending = hidden > 0;
        for (Map.Entry<Integer, String> e : unique.entrySet()) {
            if (markerPending && e.getKey() >= tailStart) {
                combined.add("… y " + hidden + " más (log completo en " + savedPath + ")");
                markerPending = false;
            }
            combined.add(e.getValue());
        }

        return new Result(total, List.copyOf(keyOnly), List.copyOf(tailOnly), List.copyOf(combined));
    }

    private static boolean matchesKey(String line, Pattern custom) {
        for (Pattern p : BUILTIN_KEY_PATTERNS) {
            if (p.matcher(line).find()) {
                return true;
            }
        }
        return custom != null && custom.matcher(line).find();
    }

    private static Pattern compileOptional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Pattern.compile(raw.trim());
        } catch (PatternSyntaxException e) {
            return null;
        }
    }
}
