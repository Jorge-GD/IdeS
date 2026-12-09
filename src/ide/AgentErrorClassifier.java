package ide;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Clasifica fallos de entorno/infraestructura del CLI de Copilot mediante una tabla ordenada de patrones.
 * Con codigo de salida 0 sin timeout no clasifica nada: lo escrito pertenece a la tarea.
 */
public final class AgentErrorClassifier {

    private static final int SCAN_TAIL_CHARS = 32_768;
    private static final int MAX_LINE_CHARS = 240;

    public record Match(String family, String matchedLine) {
        public String formatMessage() {
            return "Copilot: " + family + ": " + matchedLine;
        }
    }

    private record Rule(Pattern pattern, String family) {
        Rule(String regex, String family) {
            this(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), family);
        }
    }

    private static final List<Rule> RULES = List.of(
            new Rule("monthly quota|payment required|out of credits|credits? (exhausted|limit)", "cuota agotada"),
            new Rule("quota_exceeded|\"?statusCode\"?:\\s*402\\b", "cuota agotada"),
            new Rule("ENOTFOUND|ECONNRESET|ETIMEDOUT|getaddrinfo|\\bproxy\\b", "red"),
            new Rule("not authenticated|please log ?in|token (has )?expired|authentication (failed|timed out|required)|\\b401\\b", "autenticación"),
            new Rule("rate limit|\\b429\\b|quota", "límite de ritmo"),
            new Rule("model .* (is )?(not found|not available|unsupported)", "modelo")
    );

    private AgentErrorClassifier() {}

    public static Optional<Match> classify(AgentRunner.RunResult res) {
        if (res == null) {
            return Optional.empty();
        }
        return classify(res.stdout(), res.stderr(), res.exitCode(), res.timedOut());
    }

    public static Optional<Match> classify(String stdout, String stderr, int exitCode, boolean timedOut) {
        if (exitCode == 0 && !timedOut) {
            return Optional.empty();
        }
        List<String> lines = collectTailLines(stderr, stdout);
        if (lines.isEmpty()) {
            return Optional.empty();
        }
        for (Rule rule : RULES) {
            for (String line : lines) {
                if (rule.pattern().matcher(line).find()) {
                    return Optional.of(new Match(rule.family(), truncateLine(line)));
                }
            }
        }
        return Optional.empty();
    }

    public static String describeFailure(AgentRunner.RunResult res, String fallback) {
        Optional<Match> match = classify(res);
        if (match.isPresent()) {
            return match.get().formatMessage();
        }
        if (res != null && res.stderr() != null && !res.stderr().isBlank()) {
            return res.stderr().trim();
        }
        return fallback == null ? "" : fallback;
    }

    private static List<String> collectTailLines(String stderr, String stdout) {
        List<String> lines = new ArrayList<>();
        appendLines(lines, tail(stderr));
        appendLines(lines, tail(stdout));
        return lines;
    }

    private static void appendLines(List<String> target, String text) {
        if (text.isEmpty()) {
            return;
        }
        for (String rawLine : text.split("\\R")) {
            String trimmed = rawLine.trim();
            if (!trimmed.isEmpty()) {
                target.add(trimmed);
            }
        }
    }

    private static String tail(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (text.length() <= SCAN_TAIL_CHARS) {
            return text;
        }
        return text.substring(text.length() - SCAN_TAIL_CHARS);
    }

    private static String truncateLine(String line) {
        if (line.length() <= MAX_LINE_CHARS) {
            return line;
        }
        return line.substring(0, MAX_LINE_CHARS - 3) + "...";
    }
}
