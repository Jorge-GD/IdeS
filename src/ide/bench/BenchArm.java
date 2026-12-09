package ide.bench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un brazo de una pasada del banco: agente, modelo y que se le da (preambulo, ficha, herramienta, sufijo).
 * Se lee de un fichero con claves brazo.N.campo.
 */
public record BenchArm(
        String label,
        String agent,
        String model,
        Path preamble,
        boolean ficha,
        boolean tool,
        Path suffix,
        Boolean oracleVisible,
        boolean strongTest) {

    public BenchArm(
            String label,
            String agent,
            String model,
            Path preamble,
            boolean ficha,
            boolean tool,
            Path suffix) {
        this(label, agent, model, preamble, ficha, tool, suffix, null, false);
    }

    public BenchArm(
            String label,
            String agent,
            String model,
            Path preamble,
            boolean ficha,
            boolean tool,
            Path suffix,
            Boolean oracleVisible) {
        this(label, agent, model, preamble, ficha, tool, suffix, oracleVisible, false);
    }

    private static final Pattern KEY = Pattern.compile("brazo\\.(\\d+)\\.([a-z_.]+)");
    private static final Set<String> FIELDS =
            Set.of("etiqueta", "agente", "modelo", "preambulo", "ficha", "herramienta", "sufijo", "oraculo.visible",
                    "test.fuerte");

    public boolean effectiveOracleVisible(BenchTask task) {
        return oracleVisible != null ? oracleVisible : task.oracleVisible();
    }

    public static List<BenchArm> load(Path file) throws IOException {
        Properties props = new Properties();
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        Map<Integer, Map<String, String>> byNumber = new TreeMap<>();
        for (String key : props.stringPropertyNames()) {
            Matcher m = KEY.matcher(key);
            if (!m.matches() || !FIELDS.contains(m.group(2))) {
                throw new IllegalArgumentException("Clave desconocida en " + file + ": " + key
                        + " (use brazo.N.etiqueta|agente|modelo|preambulo|ficha|herramienta|sufijo|oraculo.visible|test.fuerte)");
            }
            byNumber.computeIfAbsent(Integer.parseInt(m.group(1)), n -> new TreeMap<>())
                    .put(m.group(2), props.getProperty(key).trim());
        }
        if (byNumber.isEmpty()) {
            throw new IllegalArgumentException("El fichero " + file + " no define ningun brazo (brazo.1.etiqueta=...).");
        }
        List<BenchArm> arms = new ArrayList<>();
        Set<String> labels = new HashSet<>();
        for (Map.Entry<Integer, Map<String, String>> e : byNumber.entrySet()) {
            BenchArm arm = fromFields(e.getKey(), e.getValue());
            if (!labels.add(arm.label())) {
                throw new IllegalArgumentException("Etiqueta repetida en " + file + ": " + arm.label());
            }
            arms.add(arm);
        }
        return List.copyOf(arms);
    }

    /** Orden de una ejecucion: empieza en el elemento k mod n, para que ninguno vaya siempre primero. */
    public static <T> List<T> rotate(List<T> items, int k) {
        int start = Math.floorMod(k, items.size());
        List<T> out = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            out.add(items.get((start + i) % items.size()));
        }
        return out;
    }

    private static BenchArm fromFields(int number, Map<String, String> f) {
        String label = required(number, f, "etiqueta");
        String agent = BenchExecutor.normalizeAgentName(required(number, f, "agente"));
        Boolean oracleVisible = optionalYesNo(number, "oraculo.visible", f.get("oraculo.visible"));
        boolean strongTest = yesNo(number, "test.fuerte", f.get("test.fuerte"));
        if (strongTest && Boolean.TRUE.equals(oracleVisible)) {
            throw new IllegalArgumentException("brazo." + number
                    + ".test.fuerte=si no se combina con oraculo.visible=si: el agente veria dos tests que deciden");
        }
        return new BenchArm(
                label,
                agent,
                f.getOrDefault("modelo", ""),
                optionalPath(f.get("preambulo")),
                yesNo(number, "ficha", f.get("ficha")),
                yesNo(number, "herramienta", f.get("herramienta")),
                optionalPath(f.get("sufijo")),
                oracleVisible,
                strongTest);
    }

    private static String required(int number, Map<String, String> f, String field) {
        String value = f.get(field);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Falta brazo." + number + "." + field);
        }
        return value;
    }

    private static Path optionalPath(String raw) {
        return raw == null || raw.isBlank() ? null : Path.of(raw);
    }

    private static boolean yesNo(int number, String field, String raw) {
        Boolean parsed = optionalYesNo(number, field, raw);
        return parsed != null && parsed;
    }

    private static Boolean optionalYesNo(int number, String field, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "si", "sí", "true" -> Boolean.TRUE;
            case "no", "false" -> Boolean.FALSE;
            default -> throw new IllegalArgumentException(
                    "brazo." + number + "." + field + " debe ser si|no: " + raw);
        };
    }
}
