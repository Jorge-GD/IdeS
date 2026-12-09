package ide;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clasificador unico de veredictos de compilacion, build y ejecucion de tests para verificar y el banco.
 */
public final class BuildVerdictClassifier {

    public enum Kind {
        TIEMPO,
        NO_COMPILA,
        FALLO_BUILD,
        ROJO,
        SIN_TESTS,
        VERDE
    }

    public record Decision(Kind kind, String detail) {}

    private static final int MAX_DETAIL_CHARS = 160;

    private static final Pattern COMPILE_ERROR = Pattern.compile(
            "COMPILATION ERROR|Compilation failure|\\.java:\\d+: error:|\\.java:\\[\\d+,\\d+\\]");

    private static final Pattern ERROR_LINE = Pattern.compile(
            "([^/\\\\\\s]+\\.java:(?:\\d+: error:|\\[\\d+,\\d+\\]).*)");

    private static final Pattern ANSI_ESCAPE = Pattern.compile("\\u001B\\[[;\\d]*m");

    private static final Pattern LINE_COL_SUFFIX = Pattern.compile(
            "(\\s*@\\s*line\\s+\\d+(?:,\\s*column\\s+\\d+)?\\s*)$");

    private BuildVerdictClassifier() {}

    public static Decision classify(
            boolean timedOut,
            int exitCode,
            String stdout,
            String stderr,
            SurefireReportReader.Summary summary) {
        return classify(timedOut, exitCode, stdout, stderr, summary, null);
    }

    public static Decision classify(
            boolean timedOut,
            int exitCode,
            String stdout,
            String stderr,
            SurefireReportReader.Summary summary,
            Path repoRoot) {
        if (timedOut) {
            return new Decision(Kind.TIEMPO, "");
        }
        if (exitCode != 0 && hasCompileError(stdout, stderr)) {
            return new Decision(Kind.NO_COMPILA, firstCompileError(stdout, stderr));
        }
        if (summary != null && (summary.failures() > 0 || summary.errors() > 0)) {
            return new Decision(Kind.ROJO, "");
        }
        if (exitCode != 0) {
            return new Decision(Kind.FALLO_BUILD, firstBuildError(stdout, stderr, repoRoot));
        }
        if (summary == null || !summary.hasExecutedTests()) {
            return new Decision(Kind.SIN_TESTS, "");
        }
        return new Decision(Kind.VERDE, "");
    }

    public static boolean hasCompileError(String stdout, String stderr) {
        String out = nonNull(stdout);
        String err = nonNull(stderr);
        return COMPILE_ERROR.matcher(out).find() || COMPILE_ERROR.matcher(err).find();
    }

    public static String firstCompileError(String stdout, String stderr) {
        for (String text : new String[] {nonNull(stdout), nonNull(stderr)}) {
            Matcher m = ERROR_LINE.matcher(text);
            if (m.find()) {
                return truncate(m.group(1).trim());
            }
        }
        return "";
    }

    public static String firstBuildError(String stdout, String stderr) {
        return firstBuildError(stdout, stderr, null);
    }

    public static String firstBuildError(String stdout, String stderr, Path repoRoot) {
        String cleanOut = stripAnsi(nonNull(stdout));
        String cleanErr = stripAnsi(nonNull(stderr));

        String fatalLine = findPrefixedLine("[FATAL]", cleanOut, cleanErr);
        if (!fatalLine.isEmpty()) {
            return truncateBuildDetail(relativizeRepoPaths(dedupPrefix("[FATAL]", fatalLine), repoRoot));
        }
        String errorLine = findPrefixedLine("[ERROR]", cleanOut, cleanErr);
        if (!errorLine.isEmpty()) {
            return truncateBuildDetail(relativizeRepoPaths(dedupPrefix("[ERROR]", errorLine), repoRoot));
        }
        String firstNonEmpty = findFirstNonEmptyLine(cleanErr, cleanOut);
        return firstNonEmpty.isEmpty() ? "" : truncateBuildDetail(relativizeRepoPaths(firstNonEmpty, repoRoot));
    }

    private static String relativizeRepoPaths(String text, Path repoRoot) {
        if (text == null || text.isEmpty() || repoRoot == null) {
            return text;
        }
        Set<String> prefixes = new LinkedHashSet<>();
        String raw = repoRoot.toString();
        boolean looksWindowsAbs = raw.length() >= 3 && Character.isLetter(raw.charAt(0))
                && raw.charAt(1) == ':' && (raw.charAt(2) == '\\' || raw.charAt(2) == '/');
        if (looksWindowsAbs || repoRoot.isAbsolute()) {
            addPrefixVariants(prefixes, raw);
        }
        if (!looksWindowsAbs) {
            addPrefixVariants(prefixes, repoRoot.toAbsolutePath().normalize().toString());
            if (Files.exists(repoRoot)) {
                try {
                    addPrefixVariants(prefixes, repoRoot.toRealPath().toString());
                } catch (Exception ignored) {
                }
            }
        }
        String out = text;
        for (String prefix : prefixes) {
            if (prefix.isEmpty()) {
                continue;
            }
            out = stripPrefixInText(out, prefix + "/");
            out = stripPrefixInText(out, prefix + "\\");
        }
        return out;
    }

    private static void addPrefixVariants(Set<String> prefixes, String raw) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        String slash = raw.replace('\\', '/').replaceAll("/+$", "");
        String back = slash.replace('/', '\\');
        prefixes.add(slash);
        prefixes.add(back);
    }

    private static String stripPrefixInText(String text, String prefixWithSep) {
        StringBuilder sb = new StringBuilder(text.length());
        int idx = 0;
        while (idx < text.length()) {
            int hit = text.indexOf(prefixWithSep, idx);
            if (hit < 0) {
                sb.append(text, idx, text.length());
                break;
            }
            if (hit > 0 && !isBoundaryBeforePath(text.charAt(hit - 1))) {
                sb.append(text, idx, hit + 1);
                idx = hit + 1;
                continue;
            }
            sb.append(text, idx, hit);
            int cur = hit + prefixWithSep.length();
            while (cur < text.length()) {
                char c = text.charAt(cur);
                if (Character.isWhitespace(c) || c == ':' || c == '"' || c == '\'' || c == ')' || c == ']') {
                    break;
                }
                sb.append(c == '\\' ? '/' : c);
                cur++;
            }
            idx = cur;
        }
        return sb.toString();
    }

    private static boolean isBoundaryBeforePath(char c) {
        return Character.isWhitespace(c) || c == ':' || c == '=' || c == '"' || c == '\'' || c == '(' || c == '[';
    }

    private static String truncateBuildDetail(String line) {
        if (line == null || line.length() <= MAX_DETAIL_CHARS) {
            return line == null ? "" : line;
        }
        Matcher m = LINE_COL_SUFFIX.matcher(line);
        if (m.find()) {
            String suffix = m.group(1).stripLeading();
            int headBudget = MAX_DETAIL_CHARS - 4 - suffix.length();
            if (headBudget >= 24) {
                String head = line.substring(0, headBudget).stripTrailing();
                return head + "... " + suffix;
            }
        }
        return truncate(line);
    }

    private static String dedupPrefix(String prefix, String line) {
        String rest = line.substring(prefix.length()).trim();
        while (rest.startsWith(prefix)) {
            rest = rest.substring(prefix.length()).trim();
        }
        return rest.isEmpty() ? line : prefix + " " + rest;
    }

    private static String findPrefixedLine(String prefix, String... sources) {
        for (String src : sources) {
            for (String line : src.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.startsWith(prefix) && trimmed.length() > prefix.length()) {
                    return trimmed;
                }
            }
        }
        return "";
    }

    private static String findFirstNonEmptyLine(String... sources) {
        for (String src : sources) {
            for (String line : src.split("\\R")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) {
                    return trimmed;
                }
            }
        }
        return "";
    }

    private static String stripAnsi(String text) {
        return ANSI_ESCAPE.matcher(text).replaceAll("");
    }

    private static String truncate(String line) {
        return line.length() <= MAX_DETAIL_CHARS ? line : line.substring(0, MAX_DETAIL_CHARS - 3) + "...";
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
