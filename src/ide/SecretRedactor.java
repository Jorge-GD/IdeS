package ide;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Filtra secretos habituales (JWT, cabeceras Authorization, tokens GitHub/IA,
 * Bearer/Basic, URLs con credenciales, contrasenas, claves genericas, AWS, PEM e IPs privadas)
 * antes de enviar texto al agente o guardarlo en disco.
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

    private record Rule(String type, String hint, Pattern pattern, String replacement) {}

    private static final String OCTET = "(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern PASSWORD_HINT = Pattern.compile("(?i)passw|pwd");
    private static final Pattern GENERIC_HINT = Pattern.compile("(?i)token|secret|api[_-]?key|apikey|access[_-]?key");
    private static final Pattern BEARER_HINT = Pattern.compile("(?i)\\bbearer\\b");

    private static final List<Rule> RULES = List.of(
            new Rule(
                    "PRIVATE_KEY",
                    "PRIVATE KEY",
                    Pattern.compile(
                            "-----BEGIN [A-Z0-9 ]*PRIVATE KEY[A-Z0-9 ]*-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY[A-Z0-9 ]*-----"),
                    "[REDACTED_PRIVATE_KEY]"
            ),
            new Rule(
                    "BEARER",
                    null,
                    Pattern.compile("(?i)(\\bBearer[ \\t]++)(?!\\[REDACTED_)[A-Za-z0-9\\-._~+/]{8,}=*"),
                    "$1[REDACTED_BEARER]"
            ),
            new Rule(
                    "BASIC",
                    "Basic",
                    Pattern.compile("(\\bBasic[ \\t]++)(?!\\[REDACTED_)(?=[A-Za-z0-9+/]*[0-9+/=A-Z])[A-Za-z0-9+/]{8,}={0,2}"),
                    "$1[REDACTED_BASIC]"
            ),
            new Rule(
                    "AUTHORIZATION",
                    "uthorization",
                    Pattern.compile("(?im)^([ \\t]*+(?:Proxy-)?Authorization[ \\t]*+:[ \\t]*+)(?!\\[REDACTED_|(?:Bearer|Basic)[ \\t]+\\[REDACTED_)([^\\r\\n]+)"),
                    "$1[REDACTED_AUTHORIZATION]"
            ),
            new Rule(
                    "AUTHORIZATION",
                    "uthorization",
                    Pattern.compile(
                            "(?i)(\\b(?:Proxy-)?Authorization[ \\t]*+:[ \\t]*+)(?!\\[REDACTED_|(?:Bearer|Basic)[ \\t]+\\[REDACTED_)(?:(?:Bearer|Basic|Token|Digest|ApiKey|AWS4-HMAC-SHA256)[ \\t]+[^\\s\"',;}\\r\\n\\]]+|[^\\s\"',;}\\r\\n\\]]+)"),
                    "$1[REDACTED_AUTHORIZATION]"
            ),
            new Rule(
                    "GITHUB_PAT",
                    "github_pat_",
                    Pattern.compile("(?<![A-Za-z0-9])github_pat_[A-Za-z0-9_]{22,}"),
                    "[REDACTED_GITHUB_PAT]"
            ),
            new Rule(
                    "GITHUB",
                    "gh",
                    Pattern.compile("(?<![A-Za-z0-9])gh[pousr]_[A-Za-z0-9]{20,}"),
                    "[REDACTED_GITHUB]"
            ),
            new Rule(
                    "SK",
                    "sk-",
                    Pattern.compile("(?<![A-Za-z0-9])sk-[A-Za-z0-9_\\-]{20,}"),
                    "[REDACTED_SK]"
            ),
            new Rule(
                    "GOOGLE",
                    "AIza",
                    Pattern.compile("(?<![A-Za-z0-9])AIza[0-9A-Za-z_\\-]{30,}"),
                    "[REDACTED_GOOGLE]"
            ),
            new Rule(
                    "GROQ",
                    "gsk_",
                    Pattern.compile("(?<![A-Za-z0-9])gsk_[A-Za-z0-9]{20,}"),
                    "[REDACTED_GROQ]"
            ),
            new Rule(
                    "XAI",
                    "xai-",
                    Pattern.compile("(?<![A-Za-z0-9])xai-[A-Za-z0-9]{20,}"),
                    "[REDACTED_XAI]"
            ),
            new Rule(
                    "JWT",
                    "eyJ",
                    Pattern.compile("\\beyJ[A-Za-z0-9_-]{4,}\\.eyJ[A-Za-z0-9_-]{4,}\\.[A-Za-z0-9_-]{4,}\\b"),
                    "[REDACTED_JWT]"
            ),
            new Rule(
                    "URL",
                    "://",
                    Pattern.compile("((?<![A-Za-z0-9+.-])[a-zA-Z][a-zA-Z0-9+.-]{0,24}://[^:/?#\\s\"'\\\\<>`]++:)(?!\\[REDACTED_)([^/?#\\s\"'\\\\<>`&)@]++)(?=@)"),
                    "$1[REDACTED_URL]"
            ),
            new Rule(
                    "AWS_KEY",
                    "aws",
                    Pattern.compile(
                            "(?i)(\\b(?:aws_secret_access_key|aws_access_key_id|aws_session_token|aws\\.secretKey|aws\\.accessKeyId)[ \\t]*+[:=][ \\t]*+[\"']?+)(?!\\[REDACTED_)([A-Za-z0-9/+=_-]{16,})([\"']?)"),
                    "$1[REDACTED_AWS_KEY]$3"
            ),
            new Rule(
                    "AWS_KEY",
                    null,
                    Pattern.compile("\\b(?:AKIA|ASIA|AGPA|AIDA|AROA|AIPA|ANPA|ANVA)[A-Z0-9]{16}\\b"),
                    "[REDACTED_AWS_KEY]"
            ),
            new Rule(
                    "PASSWORD",
                    null,
                    Pattern.compile(
                            "(?i)((?<![A-Za-z0-9_.-])[a-z0-9_.-]*(?:password|passwd|pwd)[\"']?[ \\t]*+[:=](?!=)[ \\t]*+)([\"'])(?!\\[REDACTED_)(?:\\$\\{[A-Za-z0-9_.-]+:[^}\"'\\r\\n]{12,}\\}|(?!\\$\\{)[^\"'\\r\\n]+)\\2"),
                    "$1$2[REDACTED_PASSWORD]$2"
            ),
            new Rule(
                    "PASSWORD",
                    null,
                    Pattern.compile(
                            "(?i)((?<![A-Za-z0-9_.-])[a-z0-9_.-]*(?:password|passwd|pwd)[ \\t]*+[:=](?!=)[ \\t]*+)(?!\\[REDACTED_)(?![\"'])(?:\\$\\{[A-Za-z0-9_.-]+:[^}\\s\"'`\\r\\n]{12,}\\}|(?!\\$\\{)[^\\s&;,)}\\]\"'`(\\[\\r\\n]++)(?![\\[(])"),
                    "$1[REDACTED_PASSWORD]"
            ),
            genericQuotedRule("CLIENT_SECRET", "client[_-]?secret"),
            genericUnquotedRule("CLIENT_SECRET", "client[_-]?secret"),
            genericQuotedRule("ACCESS_KEY", "access[_-]?key"),
            genericUnquotedRule("ACCESS_KEY", "access[_-]?key"),
            genericQuotedRule("API_KEY", "api[_-]?key|apikey"),
            genericUnquotedRule("API_KEY", "api[_-]?key|apikey"),
            genericQuotedRule("TOKEN", "token"),
            genericUnquotedRule("TOKEN", "token"),
            genericQuotedRule("SECRET", "secret"),
            genericUnquotedRule("SECRET", "secret"),
            new Rule(
                    "PRIVATE_IP",
                    ".",
                    Pattern.compile(
                            "(?<![A-Za-z0-9_.])(?:10\\." + OCTET + "\\." + OCTET + "\\." + OCTET
                                    + "|172\\.(?:1[6-9]|2\\d|3[01])\\." + OCTET + "\\." + OCTET
                                    + "|192\\.168\\." + OCTET + "\\." + OCTET + ")(?![A-Za-z0-9_])(?!\\.\\d)(?!\\.[A-Za-z_])"),
                    "[REDACTED_PRIVATE_IP]"
            )
    );

    private static Rule genericQuotedRule(String type, String keyRegex) {
        return new Rule(
                type,
                null,
                Pattern.compile("(?i)((?<![A-Za-z0-9_.-])[a-z0-9_.-]*(?:" + keyRegex
                        + ")[\"']?[ \\t]*+[:=](?!=)[ \\t]*+)([\"'])(?!\\[REDACTED_)(?:\\$\\{[A-Za-z0-9_.-]+:[^}\"'\\r\\n]{12,}\\}|(?!\\$\\{)[^\"'\\s()<>\\r\\n]{12,})\\2"),
                "$1$2[REDACTED_" + type + "]$2"
        );
    }

    private static Rule genericUnquotedRule(String type, String keyRegex) {
        return new Rule(
                type,
                null,
                Pattern.compile("(?i)((?<![A-Za-z0-9_.-])[a-z0-9_.-]*(?:" + keyRegex
                        + ")[ \\t]*+[:=](?!=)[ \\t]*+)(?!\\[REDACTED_)(?![\"'])(?:\\$\\{[A-Za-z0-9_.-]+:[^}\\s\"'`\\r\\n]{12,}\\}|(?!\\$\\{)[^\\s\"'`&;,)}\\]<>()\\[\\r\\n]{12,}+)(?![\\[(])"),
                "$1[REDACTED_" + type + "]"
        );
    }

    private SecretRedactor() {}

    public static Result redact(String input) {
        if (input == null || input.isEmpty()) {
            return new Result(input == null ? "" : input, 0, Map.of());
        }
        String current = input;
        int total = 0;
        Map<String, Integer> counts = new LinkedHashMap<>();

        boolean maybePassword = PASSWORD_HINT.matcher(current).find();
        boolean maybeGeneric = GENERIC_HINT.matcher(current).find();
        boolean maybeBearer = BEARER_HINT.matcher(current).find();
        for (Rule rule : RULES) {
            if ("PASSWORD".equals(rule.type()) && !maybePassword) {
                continue;
            }
            if ("BEARER".equals(rule.type()) && !maybeBearer) {
                continue;
            }
            if (isGenericRule(rule.type()) && !maybeGeneric) {
                continue;
            }
            if (rule.hint() != null && !current.contains(rule.hint())) {
                if (!"AUTHORIZATION".equals(rule.type()) && !"AWS_KEY".equals(rule.type())) {
                    continue;
                }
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

    private static boolean isGenericRule(String type) {
        return "TOKEN".equals(type)
                || "SECRET".equals(type)
                || "API_KEY".equals(type)
                || "ACCESS_KEY".equals(type)
                || "CLIENT_SECRET".equals(type);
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
