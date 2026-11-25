package ide;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Filtra secretos habituales (JWT, cabeceras Authorization, contrasenas, claves AWS,
 * claves privadas PEM e IPs privadas RFC 1918) en el texto del usuario antes de enviarlo al agente.
 */
public final class SecretRedactor {

    public record Result(String text, int totalRedactions, Map<String, Integer> countsByType) {
        public boolean hasRedactions() {
            return totalRedactions > 0;
        }

        public String summary() {
            if (countsByType.isEmpty()) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Integer> e : countsByType.entrySet()) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            return sb.toString();
        }
    }

    private record Rule(String type, Pattern pattern, String replacement) {}

    private static final String OCTET = "(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern PASSWORD_HINT = Pattern.compile("(?i)passw|pwd");

    private static final List<Rule> RULES = List.of(
            new Rule(
                    "PRIVATE_KEY",
                    Pattern.compile(
                            "-----BEGIN [A-Z0-9 ]*PRIVATE KEY[A-Z0-9 ]*-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY[A-Z0-9 ]*-----"),
                    "[REDACTED_PRIVATE_KEY]"
            ),
            new Rule(
                    "AUTHORIZATION",
                    Pattern.compile("(?im)^([ \\t]*(?:Proxy-)?Authorization[ \\t]*:[ \\t]*)(?!\\[REDACTED_)([^\\r\\n]+)"),
                    "$1[REDACTED_AUTHORIZATION]"
            ),
            new Rule(
                    "AUTHORIZATION",
                    Pattern.compile(
                            "(?i)(\\b(?:Proxy-)?Authorization[ \\t]*:[ \\t]*)(?!\\[REDACTED_)(?:(?:Bearer|Basic|Token|Digest|ApiKey|AWS4-HMAC-SHA256)[ \\t]+[^\\s\"',;}\\]\\r\\n]+|[^\\s\"',;}\\]\\r\\n]+)"),
                    "$1[REDACTED_AUTHORIZATION]"
            ),
            new Rule(
                    "JWT",
                    Pattern.compile("\\beyJ[A-Za-z0-9_-]{4,}\\.eyJ[A-Za-z0-9_-]{4,}\\.[A-Za-z0-9_-]{4,}\\b"),
                    "[REDACTED_JWT]"
            ),
            new Rule(
                    "AWS_KEY",
                    Pattern.compile(
                            "(?i)(\\b(?:aws_secret_access_key|aws_access_key_id|aws_session_token|aws\\.secretKey|aws\\.accessKeyId)[ \\t]*[:=][ \\t]*[\"']?)(?!\\[REDACTED_)([A-Za-z0-9/+=_-]{16,})([\"']?)"),
                    "$1[REDACTED_AWS_KEY]$3"
            ),
            new Rule(
                    "AWS_KEY",
                    Pattern.compile("\\b(?:AKIA|ASIA|AGPA|AIDA|AROA|AIPA|ANPA|ANVA)[A-Z0-9]{16}\\b"),
                    "[REDACTED_AWS_KEY]"
            ),
            new Rule(
                    "PASSWORD",
                    Pattern.compile(
                            "(?i)(\\b[a-z0-9_.-]*(?:password|passwd|pwd)[\"']?[ \\t]*[:=](?!=)[ \\t]*)([\"'])(?!\\[REDACTED_)([^\"'\\r\\n]+)\\2"),
                    "$1$2[REDACTED_PASSWORD]$2"
            ),
            new Rule(
                    "PASSWORD",
                    Pattern.compile(
                            "(?i)(\\b[a-z0-9_.-]*(?:password|passwd|pwd)[ \\t]*[:=](?!=)[ \\t]*)(?!\\[REDACTED_)(?![\"'])([^\\s&;,)}\\]\\r\\n]+)"),
                    "$1[REDACTED_PASSWORD]"
            ),
            new Rule(
                    "PRIVATE_IP",
                    Pattern.compile(
                            "(?<![A-Za-z0-9_.])(?:10\\." + OCTET + "\\." + OCTET + "\\." + OCTET
                                    + "|172\\.(?:1[6-9]|2\\d|3[01])\\." + OCTET + "\\." + OCTET
                                    + "|192\\.168\\." + OCTET + "\\." + OCTET + ")(?![A-Za-z0-9_])(?!\\.\\d)(?!\\.[A-Za-z_])"),
                    "[REDACTED_PRIVATE_IP]"
            )
    );

    private SecretRedactor() {}

    public static Result redact(String input) {
        if (input == null || input.isEmpty()) {
            return new Result(input == null ? "" : input, 0, Map.of());
        }
        String current = input;
        int total = 0;
        Map<String, Integer> counts = new LinkedHashMap<>();

        boolean maybePassword = PASSWORD_HINT.matcher(current).find();
        for (Rule rule : RULES) {
            if ("PASSWORD".equals(rule.type()) && !maybePassword) {
                continue;
            }
            Matcher matcher = rule.pattern().matcher(current);
            if (!matcher.find()) {
                continue;
            }
            matcher.reset();
            StringBuilder sb = new StringBuilder();
            int matches = 0;
            while (matcher.find()) {
                matches++;
                matcher.appendReplacement(sb, expandReplacement(matcher, rule.replacement()));
            }
            matcher.appendTail(sb);
            current = sb.toString();
            total += matches;
            counts.merge(rule.type(), matches, Integer::sum);
        }
        return new Result(current, total, Collections.unmodifiableMap(counts));
    }

    private static String expandReplacement(Matcher matcher, String template) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < template.length(); i++) {
            char c = template.charAt(i);
            if (c == '$' && i + 1 < template.length() && Character.isDigit(template.charAt(i + 1))) {
                int group = template.charAt(++i) - '0';
                String captured = matcher.group(group);
                if (captured != null) {
                    out.append(Matcher.quoteReplacement(captured));
                }
            } else {
                out.append(Matcher.quoteReplacement(String.valueOf(c)));
            }
        }
        return out.toString();
    }
}
