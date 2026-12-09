package ide.bench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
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
        String agentVersion,
        List<String> touchedFiles,
        boolean suspicious,
        String agent,
        Long inputTokens,
        Long cacheReadTokens,
        Long cacheWriteTokens,
        Long outputTokens,
        Integer turns,
        Double costUsd,
        String agentStatus,
        String preamble,
        String preambleSha,
        String arm,
        Boolean fichaCubre,
        Integer fichaChars,
        Integer mapaQueries,
        Map<String, Integer> mapaTypes,
        Boolean suitePassed,
        String carpeta,
        String oracleOutcome,
        Integer oracleTests,
        String strongKind,
        Boolean strongPassed) {

    public BenchRunRecord {
        touchedFiles = touchedFiles == null ? List.of() : List.copyOf(touchedFiles);
        agentVersion = agentVersion == null ? "" : agentVersion;
        agent = agent == null ? "" : agent;
        agentStatus = agentStatus == null ? "" : agentStatus;
        preamble = preamble == null ? "" : preamble;
        preambleSha = preambleSha == null ? "" : preambleSha;
        arm = arm == null ? "" : arm;
        carpeta = carpeta == null ? "" : carpeta;
        oracleOutcome = oracleOutcome == null ? "" : oracleOutcome;
        strongKind = strongKind == null ? "" : strongKind;
        mapaTypes = mapaTypes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(mapaTypes));
    }

    public BenchRunRecord(
            String taskId,
            int repeat,
            boolean passed,
            boolean envFailure,
            String envFailureType,
            double seconds,
            Double nanoAiu,
            Integer premiumRequests,
            String model,
            String agentVersion,
            List<String> touchedFiles,
            boolean suspicious,
            String agent,
            Long inputTokens,
            Long cacheReadTokens,
            Long cacheWriteTokens,
            Long outputTokens,
            Integer turns,
            Double costUsd,
            String agentStatus,
            String preamble,
            String preambleSha,
            String arm,
            Boolean fichaCubre,
            Integer fichaChars,
            Integer mapaQueries,
            Map<String, Integer> mapaTypes,
            Boolean suitePassed,
            String carpeta,
            String oracleOutcome,
            Integer oracleTests) {
        this(taskId, repeat, passed, envFailure, envFailureType, seconds, nanoAiu, premiumRequests,
                model, agentVersion, touchedFiles, suspicious, agent, inputTokens, cacheReadTokens,
                cacheWriteTokens, outputTokens, turns, costUsd, agentStatus, preamble, preambleSha,
                arm, fichaCubre, fichaChars, mapaQueries, mapaTypes, suitePassed, carpeta,
                oracleOutcome, oracleTests, "", null);
    }

    public BenchRunRecord(
            String taskId,
            int repeat,
            boolean passed,
            boolean envFailure,
            String envFailureType,
            double seconds,
            Double nanoAiu,
            Integer premiumRequests,
            String model,
            String agentVersion,
            List<String> touchedFiles,
            boolean suspicious,
            String agent,
            Long inputTokens,
            Long cacheReadTokens,
            Long cacheWriteTokens,
            Long outputTokens,
            Integer turns,
            Double costUsd,
            String agentStatus,
            String preamble,
            String preambleSha,
            String arm,
            Boolean fichaCubre,
            Integer fichaChars,
            Integer mapaQueries,
            Map<String, Integer> mapaTypes,
            Boolean suitePassed,
            String carpeta) {
        this(taskId, repeat, passed, envFailure, envFailureType, seconds, nanoAiu, premiumRequests,
                model, agentVersion, touchedFiles, suspicious, agent, inputTokens, cacheReadTokens,
                cacheWriteTokens, outputTokens, turns, costUsd, agentStatus, preamble, preambleSha,
                arm, fichaCubre, fichaChars, mapaQueries, mapaTypes, suitePassed, carpeta, "", null, "", null);
    }

    public BenchRunRecord(
            String taskId,
            int repeat,
            boolean passed,
            boolean envFailure,
            String envFailureType,
            double seconds,
            Double nanoAiu,
            Integer premiumRequests,
            String model,
            String agentVersion,
            List<String> touchedFiles,
            boolean suspicious,
            String agent,
            Long inputTokens,
            Long cacheReadTokens,
            Long cacheWriteTokens,
            Long outputTokens,
            Integer turns,
            Double costUsd,
            String agentStatus,
            String preamble,
            String preambleSha,
            String arm,
            Boolean fichaCubre,
            Integer fichaChars,
            Integer mapaQueries,
            Map<String, Integer> mapaTypes,
            Boolean suitePassed) {
        this(taskId, repeat, passed, envFailure, envFailureType, seconds, nanoAiu, premiumRequests,
                model, agentVersion, touchedFiles, suspicious,
                agent, inputTokens, cacheReadTokens, cacheWriteTokens, outputTokens, turns, costUsd,
                agentStatus, preamble, preambleSha, arm, fichaCubre, fichaChars, mapaQueries, mapaTypes,
                suitePassed, "");
    }

    public BenchRunRecord(
            String taskId,
            int repeat,
            boolean passed,
            boolean envFailure,
            String envFailureType,
            double seconds,
            Double nanoAiu,
            Integer premiumRequests,
            String model,
            String agentVersion,
            List<String> touchedFiles,
            boolean suspicious,
            String agent,
            Long inputTokens,
            Long cacheReadTokens,
            Long cacheWriteTokens,
            Long outputTokens,
            Integer turns,
            Double costUsd,
            String agentStatus,
            String preamble,
            String preambleSha) {
        this(taskId, repeat, passed, envFailure, envFailureType, seconds, nanoAiu, premiumRequests,
                model, agentVersion, touchedFiles, suspicious,
                agent, inputTokens, cacheReadTokens, cacheWriteTokens, outputTokens, turns, costUsd,
                agentStatus, preamble, preambleSha, "", null, null, null, null, null, "");
    }

    public BenchRunRecord(
            String taskId,
            int repeat,
            boolean passed,
            boolean envFailure,
            String envFailureType,
            double seconds,
            Double nanoAiu,
            Integer premiumRequests,
            String model,
            String agentVersion,
            List<String> touchedFiles,
            boolean suspicious) {
        this(taskId, repeat, passed, envFailure, envFailureType, seconds, nanoAiu, premiumRequests,
                model, agentVersion, touchedFiles, suspicious,
                "", null, null, null, null, null, null, "", "", "", "", null, null, null, null, null, "");
    }

    public String copilotVersion() {
        return agentVersion;
    }

    public Double credits() {
        return nanoAiu == null ? null : nanoAiu / CopilotUsage.NANO_PER_CREDIT;
    }

    public Long totalTokens() {
        return AgentUsage.computeTotalTokens(inputTokens, cacheReadTokens, cacheWriteTokens, outputTokens);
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
                .field("version_agente", agentVersion)
                .field("ficheros_tocados", touchedFiles)
                .field("sospechosa", suspicious)
                .field("agente", agent)
                .field("tokens_entrada", inputTokens)
                .field("tokens_cache_lectura", cacheReadTokens)
                .field("tokens_cache_escritura", cacheWriteTokens)
                .field("tokens_salida", outputTokens)
                .field("turnos", turns)
                .field("coste_usd", costUsd)
                .field("estado_agente", agentStatus)
                .field("preambulo", preamble)
                .field("preambulo_sha", preambleSha)
                .field("brazo", arm)
                .field("ficha_cubre", fichaCubre)
                .field("ficha_caracteres", fichaChars)
                .field("mapa_consultas", mapaQueries)
                .fieldCounts("mapa_tipos", mapaTypes)
                .field("suite_pasa", suitePassed)
                .field("oraculo", oracleOutcome.isEmpty() ? null : oracleOutcome)
                .field("oraculo_tests", oracleTests);
        if (!strongKind.isEmpty()) {
            b.field("test_fuerte", strongKind).field("test_fuerte_pasa", strongPassed);
        }
        if (!carpeta.isEmpty()) {
            b.field("carpeta", carpeta);
        }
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
            String version = asString(m.get("version_agente"), "");
            if (version.isEmpty()) {
                version = asString(m.get("version_copilot"), "");
            }
            List<String> touchedFiles = asStringList(m.get("ficheros_tocados"));
            boolean suspicious = asBoolean(m.get("sospechosa"));
            String agent = asString(m.get("agente"), "");
            Long inputTokens = asNullableLong(m.get("tokens_entrada"));
            Long cacheReadTokens = asNullableLong(m.get("tokens_cache_lectura"));
            Long cacheWriteTokens = asNullableLong(m.get("tokens_cache_escritura"));
            Long outputTokens = asNullableLong(m.get("tokens_salida"));
            Integer turns = asNullableInt(m.get("turnos"));
            Double costUsd = asNullableDouble(m.get("coste_usd"));
            String agentStatus = asString(m.get("estado_agente"), "");
            String preamble = asString(m.get("preambulo"), "");
            String preambleSha = asString(m.get("preambulo_sha"), "");
            String arm = asString(m.get("brazo"), "");
            Boolean fichaCubre = asNullableBoolean(m.get("ficha_cubre"));
            Integer fichaChars = asNullableInt(m.get("ficha_caracteres"));
            Integer mapaQueries = asNullableInt(m.get("mapa_consultas"));
            Map<String, Integer> mapaTypes = asCounts(m.get("mapa_tipos"));
            Boolean suitePassed = asNullableBoolean(m.get("suite_pasa"));
            String carpeta = asString(m.get("carpeta"), "");
            String oracleOutcome = asString(m.get("oraculo"), "");
            Integer oracleTests = asNullableInt(m.get("oraculo_tests"));
            String strongKind = asString(m.get("test_fuerte"), "");
            Boolean strongPassed = asNullableBoolean(m.get("test_fuerte_pasa"));
            records.add(new BenchRunRecord(
                    taskId, repeat, passed, envFailure, envType, seconds, nanoAiu, premium, model, version,
                    touchedFiles, suspicious,
                    agent, inputTokens, cacheReadTokens, cacheWriteTokens, outputTokens, turns, costUsd,
                    agentStatus, preamble, preambleSha,
                    arm, fichaCubre, fichaChars, mapaQueries, mapaTypes, suitePassed, carpeta,
                    oracleOutcome, oracleTests, strongKind, strongPassed));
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

    private static Map<String, Integer> asCounts(Object v) {
        if (!(v instanceof Map<?, ?> map)) {
            return null;
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getKey() instanceof String k && e.getValue() instanceof Number n) {
                out.put(k, n.intValue());
            }
        }
        return out;
    }

    private static Boolean asNullableBoolean(Object v) {
        return v instanceof Boolean b ? b : null;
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

    private static Long asNullableLong(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }
}
