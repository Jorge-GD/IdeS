package ide.pr;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Configuracion de Sonar en .idefalso/pr.properties (sonar.tipos, sonar.gravedades,
 * sonar.viejo.porcentaje y sonar.alias.<columna>).
 */
public record SonarConfig(
        Set<String> tipos,
        Set<String> gravedades,
        double viejoPorcentaje,
        Map<String, List<String>> aliasPorColumna) {

    public static final SonarConfig DEFAULT = new SonarConfig(
            Set.of("BUG", "VULNERABILITY"),
            Set.of("BLOCKER", "CRITICAL", "MAJOR"),
            10.0,
            Map.of());

    public static SonarConfig load(Path repoRoot) throws IOException {
        if (repoRoot == null) {
            return DEFAULT;
        }
        Path file = repoRoot.resolve(".idefalso").resolve("pr.properties");
        if (!Files.isRegularFile(file)) {
            return DEFAULT;
        }
        Properties props = new Properties();
        try (StringReader sr = new StringReader(Files.readString(file, StandardCharsets.UTF_8))) {
            props.load(sr);
        }
        Set<String> tipos = parseUpperSet(props.getProperty("sonar.tipos"), DEFAULT.tipos());
        Set<String> gravedades = parseUpperSet(props.getProperty("sonar.gravedades"), DEFAULT.gravedades());
        double pct = parseDouble(props.getProperty("sonar.viejo.porcentaje"), 10.0);

        Map<String, List<String>> aliases = new LinkedHashMap<>();
        String prefix = "sonar.alias.";
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith(prefix) && key.length() > prefix.length()) {
                String col = key.substring(prefix.length()).trim();
                List<String> list = parseCsv(props.getProperty(key));
                if (!col.isEmpty() && !list.isEmpty()) {
                    aliases.put(col, list);
                }
            }
        }
        return new SonarConfig(tipos, gravedades, pct, Collections.unmodifiableMap(aliases));
    }

    private static Set<String> parseUpperSet(String raw, Set<String> fallback) {
        List<String> list = parseCsv(raw);
        if (list.isEmpty()) {
            return fallback;
        }
        Set<String> set = new LinkedHashSet<>();
        for (String s : list) {
            set.add(s.toUpperCase(Locale.ROOT));
        }
        return Set.copyOf(set);
    }

    private static List<String> parseCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String t = part.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return List.copyOf(out);
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            double v = Double.parseDouble(raw.trim().replace(',', '.'));
            return Double.isFinite(v) && v >= 0.0 ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
