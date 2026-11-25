package ide.bench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Registro individual de una repeticion en runs/<etiqueta>.jsonl.
 */
public record BenchRunRecord(
        String taskId,
        int repeat,
        boolean passed,
        boolean envFailure,
        String envFailureType,
        double seconds,
        Double nanoAiu,
        Integer premiumRequests,
        String model,
        String copilotVersion,
        List<String> touchedFiles,
        boolean suspicious) {

    public BenchRunRecord {
        touchedFiles = touchedFiles == null ? List.of() : List.copyOf(touchedFiles);
    }

    public Double credits() {
        return nanoAiu == null ? null : nanoAiu / CopilotUsage.NANO_PER_CREDIT;
    }

    public String toJsonLine() {
        BenchJson.Builder b = BenchJson.objectBuilder()
                .field("tarea", taskId)
                .field("repeticion", repeat)
                .field("pasa", passed)
                .field("fallo_entorno", envFailure);
        if (envFailure && envFailureType != null && !envFailureType.isBlank()) {
            b.field("fallo_entorno_tipo", envFailureType);
        }
        b.field("segundos", seconds)
                .field("nanoAiu", nanoAiu)
                .field("creditos", credits())
                .field("premiumRequests", premiumRequests)
                .field("modelo", model == null ? "" : model)
                .field("version_copilot", copilotVersion == null ? "" : copilotVersion)
                .field("ficheros_tocados", touchedFiles)
                .field("sospechosa", suspicious);
        return b.build();
    }

    public static void append(Path jsonlFile, BenchRunRecord record) throws IOException {
        Files.createDirectories(jsonlFile.getParent());
        Files.writeString(
                jsonlFile,
                record.toJsonLine() + "\n",
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }

    public static List<BenchRunRecord> loadAll(Path jsonlFile) throws IOException {
        if (!Files.isRegularFile(jsonlFile)) {
            return List.of();
        }
        List<BenchRunRecord> records = new ArrayList<>();
        for (String line : Files.readAllLines(jsonlFile, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            Optional<Map<String, Object>> parsed = BenchJson.parseObject(line);
            if (parsed.isEmpty()) {
                continue;
            }
            Map<String, Object> m = parsed.get();
            String taskId = asString(m.get("tarea"), "");
            if (taskId.isEmpty()) {
                continue;
            }
            int repeat = asInt(m.get("repeticion"), 1);
            boolean passed = asBoolean(m.get("pasa"));
            boolean envFailure = asBoolean(m.get("fallo_entorno"));
            String envType = asString(m.get("fallo_entorno_tipo"), "");
            double seconds = asDouble(m.get("segundos"), 0.0);
            Double nanoAiu = asNullableDouble(m.get("nanoAiu"));
            Integer premium = asNullableInt(m.get("premiumRequests"));
            String model = asString(m.get("modelo"), "");
            String version = asString(m.get("version_copilot"), "");
            List<String> touchedFiles = asStringList(m.get("ficheros_tocados"));
            boolean suspicious = asBoolean(m.get("sospechosa"));
            records.add(new BenchRunRecord(
                    taskId, repeat, passed, envFailure, envType, seconds, nanoAiu, premium, model, version,
                    touchedFiles, suspicious));
        }
        return records;
    }

    private static List<String> asStringList(Object v) {
        if (!(v instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof String s && !s.isEmpty()) {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    private static String asString(Object v, String fallback) {
        return v instanceof String s ? s : fallback;
    }

    private static boolean asBoolean(Object v) {
        return v instanceof Boolean b && b;
    }

    private static int asInt(Object v, int fallback) {
        return v instanceof Number n ? n.intValue() : fallback;
    }

    private static double asDouble(Object v, double fallback) {
        if (v instanceof Number n && Double.isFinite(n.doubleValue())) {
            return n.doubleValue();
        }
        return fallback;
    }

    private static Double asNullableDouble(Object v) {
        if (v instanceof Number n && Double.isFinite(n.doubleValue())) {
            return n.doubleValue();
        }
        return null;
    }

    private static Integer asNullableInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }
}
