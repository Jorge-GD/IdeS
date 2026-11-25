package ide.bench;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

/**
 * Extrae uso, modelo y creditos de los eventos JSONL emitidos por Copilot (--output-format json).
 * Adaptado de gary/copilot.py:186-215 y :230-291.
 */
public record CopilotUsage(
        String model,
        Double nanoAiu,
        Integer premiumRequests,
        Long inputTokens,
        Long cachedTokens,
        Long outputTokens,
        Long apiMs,
        Integer exitCode,
        String finalText,
        int badLines) {

    public static final double NANO_PER_CREDIT = 1_000_000_000.0;

    public Double credits() {
        return nanoAiu == null ? null : nanoAiu / NANO_PER_CREDIT;
    }

    public static CopilotUsage parse(Path jsonlFile) throws IOException {
        if (jsonlFile == null || !Files.isRegularFile(jsonlFile)) {
            return new CopilotUsage(null, null, null, null, null, null, null, null, "", 0);
        }
        Accumulator acc = new Accumulator();
        try (BufferedReader reader = Files.newBufferedReader(jsonlFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                acc.consumeLine(line);
            }
        }
        return acc.finish();
    }

    public static CopilotUsage parseLines(Iterable<String> lines) {
        Accumulator acc = new Accumulator();
        if (lines != null) {
            for (String line : lines) {
                acc.consumeLine(line);
            }
        }
        return acc.finish();
    }

    public static CopilotUsage parseText(String text) {
        if (text == null || text.isEmpty()) {
            return new CopilotUsage(null, null, null, null, null, null, null, null, "", 0);
        }
        return parseLines(Arrays.asList(text.split("\\R")));
    }

    private static final class Accumulator {
        private String model;
        private String chosenModel;
        private Double nanoAiu;
        private Integer premiumRequests;
        private Long inputTokens;
        private Long cachedTokens;
        private Long outputTokens;
        private Long apiMs;
        private Integer exitCode;
        private String finalText = "";
        private int badLines;

        void consumeLine(String line) {
            if (line == null || line.isBlank()) {
                return;
            }
            Optional<Map<String, Object>> parsed = BenchJson.parseObject(line);
            if (parsed.isEmpty()) {
                badLines++;
                return;
            }
            Map<String, Object> event = parsed.get();
            String type = asString(event.get("type"));
            if (type == null) {
                return;
            }
            Map<String, Object> data = asMap(event.get("data"));
            switch (type) {
                case "assistant.message" -> {
                    String content = messageText(event, data);
                    if (!content.isEmpty()) {
                        finalText = content;
                    }
                    String m = asString(data != null ? data.get("model") : null);
                    if (m != null) {
                        model = m;
                    }
                }
                case "model.call_final_result" -> {
                    String m = asString(data != null ? data.get("model") : null);
                    if (m != null) {
                        model = m;
                    }
                }
                case "session.auto_mode_resolved" -> {
                    String chosen = asString(data != null ? data.get("chosenModel") : null);
                    if (chosen != null) {
                        chosenModel = chosen;
                    }
                }
                case "session.usage_checkpoint" -> {
                    if (data != null) {
                        Map<String, Object> snapshot = asMap(data.get("accountingSnapshot"));
                        Double n = asDouble(data.get("totalNanoAiu"));
                        if (n == null && snapshot != null) {
                            n = asDouble(snapshot.get("totalNanoAiu"));
                        }
                        if (n != null) {
                            nanoAiu = n;
                        }
                        if (snapshot != null) {
                            Map<String, Object> details = asMap(snapshot.get("tokenDetails"));
                            Long inTok = asLong(nested(details, "input", "tokenCount"));
                            if (inTok != null) {
                                inputTokens = inTok;
                            }
                            Long cacheTok = asLong(nested(details, "cache_read", "tokenCount"));
                            if (cacheTok != null) {
                                cachedTokens = cacheTok;
                            }
                            Long outTok = asLong(nested(details, "output", "tokenCount"));
                            if (outTok != null) {
                                outputTokens = outTok;
                            }
                            Long ms = asLong(snapshot.get("totalApiDurationMs"));
                            if (ms != null) {
                                apiMs = ms;
                            }
                        }
                    }
                }
                case "result" -> {
                    Integer code = asInt(event.get("exitCode"));
                    if (code != null) {
                        exitCode = code;
                    }
                    Integer prem = asInt(nested(event, "usage", "premiumRequests"));
                    if (prem != null) {
                        premiumRequests = prem;
                    }
                }
                default -> {
                }
            }
        }

        CopilotUsage finish() {
            String effectiveModel = model != null ? model : chosenModel;
            return new CopilotUsage(
                    effectiveModel, nanoAiu, premiumRequests,
                    inputTokens, cachedTokens, outputTokens,
                    apiMs, exitCode, finalText, badLines);
        }
    }

    private static String messageText(Map<String, Object> event, Map<String, Object> data) {
        String direct = asString(event.get("content"));
        if (direct != null) {
            return direct;
        }
        String nested = data != null ? asString(data.get("content")) : null;
        return nested != null ? nested : "";
    }

    private static Object nested(Map<String, Object> map, String k1, String k2) {
        Map<String, Object> sub = asMap(map != null ? map.get(k1) : null);
        return sub != null ? sub.get(k2) : null;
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
