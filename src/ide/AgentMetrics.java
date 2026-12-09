package ide;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Metricas ligeras de una invocacion del agente (duracion, modelo, esfuerzo, skill y tokens/coste si estan disponibles).
 */
public record AgentMetrics(
        long durationMs,
        String model,
        String effort,
        String skill,
        Long inputTokens,
        Long cacheReadTokens,
        Long cacheWriteTokens,
        Long outputTokens,
        Long totalTokens,
        Double costUsd,
        Double nanoAiu,
        Integer premiumRequests) {

    private static final Pattern NUM_FIELD = Pattern.compile("\"([a-zA-Z0-9_]+)\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)");

    public static AgentMetrics empty() {
        return new AgentMetrics(0L, "", "", "", null, null, null, null, null, null, null, null);
    }

    public static AgentMetrics fromRun(AgentRunner.RunResult res, String model, String effort, String skill) {
        long duration = res == null ? 0L : res.durationMs();
        String effModel = model == null ? "" : model.trim();
        String effEffort = effort == null ? "" : effort.trim();
        String effSkill = skill == null ? "" : skill.trim();
        String stdout = res == null || res.stdout() == null ? "" : res.stdout();
        if (stdout.isBlank() || stdout.indexOf('{') < 0) {
            return new AgentMetrics(duration, effModel, effEffort, effSkill,
                    null, null, null, null, null, null, null, null);
        }

        Long inputTok = null;
        Long cacheReadTok = null;
        Long cacheWriteTok = null;
        Long outputTok = null;
        Double costUsd = null;
        Double nanoAiu = null;
        Integer premiumRequests = null;

        for (String line : stdout.split("\\R")) {
            String t = line.trim();
            if (!t.startsWith("{") || !t.endsWith("}")) {
                continue;
            }
            Matcher m = NUM_FIELD.matcher(t);
            while (m.find()) {
                String key = m.group(1);
                String val = m.group(2);
                switch (key) {
                    case "inputTokens", "input_tokens" -> inputTok = parseLong(val, inputTok);
                    case "cachedTokens", "cache_read_input_tokens", "cache_read_tokens" ->
                            cacheReadTok = parseLong(val, cacheReadTok);
                    case "cache_creation_input_tokens" -> cacheWriteTok = parseLong(val, cacheWriteTok);
                    case "outputTokens", "output_tokens" -> outputTok = parseLong(val, outputTok);
                    case "total_cost_usd" -> costUsd = parseDouble(val, costUsd);
                    case "nanoAiu" -> nanoAiu = parseDouble(val, nanoAiu);
                    case "premiumRequests" -> premiumRequests = parseInt(val, premiumRequests);
                    default -> {
                    }
                }
            }
        }

        Long total = (inputTok == null && cacheReadTok == null && cacheWriteTok == null && outputTok == null)
                ? null
                : zero(inputTok) + zero(cacheReadTok) + zero(cacheWriteTok) + zero(outputTok);

        return new AgentMetrics(duration, effModel, effEffort, effSkill,
                inputTok, cacheReadTok, cacheWriteTok, outputTok, total,
                costUsd, nanoAiu, premiumRequests);
    }

    private static long zero(Long v) {
        return v == null ? 0L : v;
    }

    private static Long parseLong(String s, Long fallback) {
        try {
            return (long) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Integer parseInt(String s, Integer fallback) {
        try {
            return (int) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Double parseDouble(String s, Double fallback) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
