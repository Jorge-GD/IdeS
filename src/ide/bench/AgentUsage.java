package ide.bench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Normaliza metricas de uso, tokens, coste y estado de salida para copilot-jsonl, claude-json y agy-json.
 */
public record AgentUsage(
        String agent,
        String model,
        Long inputTokens,
        Long cacheReadTokens,
        Long cacheWriteTokens,
        Long outputTokens,
        Integer turns,
        Double costUsd,
        Double nanoAiu,
        Integer premiumRequests,
        String agentStatus,
        boolean agentError) {

    public Long totalTokens() {
        return computeTotalTokens(inputTokens, cacheReadTokens, cacheWriteTokens, outputTokens);
    }

    /**
     * Definicion unificada para todos los agentes: entrada + cache leida + cache escrita + salida.
     */
    public static Long computeTotalTokens(
            Long inputTokens,
            Long cacheReadTokens,
            Long cacheWriteTokens,
            Long outputTokens) {
        if (inputTokens == null && cacheReadTokens == null && cacheWriteTokens == null && outputTokens == null) {
            return null;
        }
        return zeroIfNull(inputTokens) + zeroIfNull(cacheReadTokens)
                + zeroIfNull(cacheWriteTokens) + zeroIfNull(outputTokens);
    }

    public static AgentUsage parse(String agentName, Path stdoutLog) throws IOException {
        String agent = normalizeAgent(agentName);
        if (stdoutLog == null || !Files.isRegularFile(stdoutLog)) {
            return empty(agent);
        }
        if ("copilot".equals(agent)) {
            return fromCopilot(CopilotUsage.parse(stdoutLog));
        }
        String text = Files.readString(stdoutLog, StandardCharsets.UTF_8);
        return parseText(agent, text);
    }

    public static AgentUsage parseText(String agentName, String text) {
        String agent = normalizeAgent(agentName);
        if (text == null || text.isBlank()) {
            return empty(agent);
        }
        return switch (agent) {
            case "copilot" -> fromCopilot(CopilotUsage.parseText(text));
            case "claude" -> parseClaudeJson(text);
            case "agy" -> parseAgyJson(text);
            default -> throw new IllegalArgumentException("Formato de uso desconocido: " + agentName);
        };
    }

    private static AgentUsage fromCopilot(CopilotUsage u) {
        boolean err = u.exitCode() != null && u.exitCode() != 0;
        String status = u.exitCode() == null ? "" : (err ? "error(" + u.exitCode() + ")" : "ok");
        return new AgentUsage(
                "copilot",
                u.model(),
                u.inputTokens(),
                u.cachedTokens(),
                null,
                u.outputTokens(),
                null,
                null,
                u.nanoAiu(),
                u.premiumRequests(),
                status,
                err);
    }

    private static AgentUsage parseClaudeJson(String text) {
        Optional<Map<String, Object>> parsed = parseLastJsonObject(text);
        if (parsed.isEmpty()) {
            return empty("claude");
        }
        Map<String, Object> root = parsed.get();
        Map<String, Object> usage = asMap(root.get("usage"));
        Long inTok = asLong(usage != null ? usage.get("input_tokens") : null);
        Long cacheRead = asLong(usage != null ? usage.get("cache_read_input_tokens") : null);
        Long cacheWrite = asLong(usage != null ? usage.get("cache_creation_input_tokens") : null);
        Long outTok = asLong(usage != null ? usage.get("output_tokens") : null);
        Integer turns = asInt(root.get("num_turns"));
        Double cost = asDouble(root.get("total_cost_usd"));
        String model = firstMapKey(asMap(root.get("modelUsage")));

        boolean isError = Boolean.TRUE.equals(root.get("is_error"));
        String subtype = asString(root.get("subtype"));
        String status;
        if (isError) {
            status = (subtype != null && !subtype.isBlank()) ? subtype : "error";
        } else {
            status = (subtype != null && !subtype.isBlank()) ? subtype : "ok";
        }

        return new AgentUsage(
                "claude",
                model,
                inTok,
                cacheRead,
                cacheWrite,
                outTok,
                turns,
                cost,
                null,
                null,
                status,
                isError);
    }

    private static AgentUsage parseAgyJson(String text) {
        Optional<Map<String, Object>> parsed = parseLastJsonObject(text);
        if (parsed.isEmpty()) {
            return empty("agy");
        }
        Map<String, Object> root = parsed.get();
        Map<String, Object> usage = asMap(root.get("usage"));
        Long inTok = asLong(usage != null ? usage.get("input_tokens") : null);
        Long cacheRead = asLong(usage != null ? usage.get("cache_read_tokens") : null);
        Long outTok = asLong(usage != null ? usage.get("output_tokens") : null);
        Integer turns = null;

        String statusRaw = asString(root.get("status"));
        String status = statusRaw == null ? "" : statusRaw.trim();
        boolean err = !status.isEmpty() && !"SUCCESS".equalsIgnoreCase(status);

        return new AgentUsage(
                "agy",
                null,
                inTok,
                cacheRead,
                null,
                outTok,
                turns,
                null,
                null,
                null,
                status,
                err);
    }

    private static Optional<Map<String, Object>> parseLastJsonObject(String text) {
        Optional<Map<String, Object>> direct = BenchJson.parseObject(text);
        if (direct.isPresent()) {
            return direct;
        }
        String[] lines = text.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (line.startsWith("{")) {
                Optional<Map<String, Object>> obj = BenchJson.parseObject(line);
                if (obj.isPresent()) {
                    return obj;
                }
            }
        }
        return Optional.empty();
    }

    private static AgentUsage empty(String agent) {
        return new AgentUsage(agent, null, null, null, null, null, null, null, null, null, "", false);
    }

    private static String normalizeAgent(String raw) {
        if (raw == null || raw.isBlank()) {
            return "copilot";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static long zeroIfNull(Long v) {
        return v == null ? 0L : v;
    }

    private static String firstMapKey(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        for (String key : map.keySet()) {
            if (key != null && !key.isBlank()) {
                return key;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }

    private static String asString(Object value) {
        return value instanceof String s ? s : null;
    }

    private static Double asDouble(Object value) {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        return null;
    }

    private static Long asLong(Object value) {
        if (value instanceof Long l) {
            return l;
        }
        if (value instanceof Integer i) {
            return i.longValue();
        }
        if (value instanceof Double d && Double.isFinite(d)) {
            return (long) d.doubleValue();
        }
        return null;
    }

    private static Integer asInt(Object value) {
        Long l = asLong(value);
        if (l == null || l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
            return null;
        }
        return l.intValue();
    }
}
