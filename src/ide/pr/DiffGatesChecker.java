package ide.pr;

import ide.GitClient;
import ide.RepoPathRules;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Comprueba puertas del diff en tests contra la rama base: @Disabled/@Ignore añadidos,
 * perdida neta de asserts y ficheros de test borrados.
 */
public final class DiffGatesChecker {

    private static final Pattern HUNK_HEADER = Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*$");
    private static final Pattern DISABLED_ANNOTATION = Pattern.compile("@(?:[A-Za-z0-9_.]+\\.)?(?:Disabled|Ignore)\\b");
    private static final Pattern ASSERT_CALL = Pattern.compile("\\bassert[A-Za-z0-9_]*\\b");

    private DiffGatesChecker() {}

    public static PrepushReport.Check check(Path repoRoot, PrConfig config)
            throws IOException, InterruptedException {
        String base = config == null ? "" : config.ramaBase();
        if (base.isBlank()) {
            return new PrepushReport.Check("puertas", PrepushReport.Status.SIN_MEDIR,
                    "rama.base no configurada", "");
        }
        if (!GitClient.isGitRepo(repoRoot)) {
            return new PrepushReport.Check("puertas", PrepushReport.Status.SIN_MEDIR,
                    "el directorio no es un repositorio git", "");
        }
        String effectiveBase = GitClient.resolveBaseRef(repoRoot, base);
        if (effectiveBase.isBlank()) {
            return new PrepushReport.Check("puertas", PrepushReport.Status.SIN_MEDIR,
                    "rama.base no existe: " + base, "");
        }

        String range = effectiveBase + "...HEAD";
        List<String> deletedTests = new ArrayList<>();
        for (GitClient.StatusEntry entry : GitClient.diffNameStatusRangeWithRenames(repoRoot, range)) {
            if (entry.xy().startsWith("D") && RepoPathRules.isTestPath(entry.path())) {
                deletedTests.add(entry.path());
            }
        }

        String mergeBase = GitClient.mergeBase(repoRoot, effectiveBase, "HEAD");
        if (mergeBase.isBlank()) {
            mergeBase = effectiveBase;
        }
        Map<String, String[]> strippedCache = new HashMap<>();

        String diff = GitClient.diffUnifiedRangeWithRenames(repoRoot, range, "");
        int disabledAdded = 0;
        int assertsAdded = 0;
        int assertsRemoved = 0;
        String firstDisabledLoc = "";
        String firstRemovedAssertLoc = "";

        String oldFile = "";
        String currentFile = "";
        boolean oldIsTestFile = false;
        boolean newIsTestFile = false;
        int oldLine = 1;
        int newLine = 1;

        for (String line : diff.split("\\R")) {
            if (line.startsWith("diff --git ")) {
                oldFile = "";
                currentFile = "";
                oldIsTestFile = false;
                newIsTestFile = false;
                continue;
            }
            if (line.startsWith("--- ")) {
                oldFile = line.startsWith("--- a/") ? line.substring(6).trim() : "";
                oldIsTestFile = !oldFile.isEmpty() && RepoPathRules.isTestPath(oldFile);
                continue;
            }
            if (line.startsWith("+++ ")) {
                currentFile = line.startsWith("+++ b/") ? line.substring(6).trim() : "";
                newIsTestFile = !currentFile.isEmpty() && RepoPathRules.isTestPath(currentFile);
                continue;
            }
            if (!oldIsTestFile && !newIsTestFile) {
                continue;
            }
            Matcher hunk = HUNK_HEADER.matcher(line);
            if (hunk.matches()) {
                oldLine = Integer.parseInt(hunk.group(1));
                newLine = Integer.parseInt(hunk.group(2));
                continue;
            }
            if (line.startsWith("+")) {
                if (newIsTestFile) {
                    String body = codeAtLine(repoRoot, "HEAD", currentFile, newLine, line.substring(1), strippedCache);
                    if (DISABLED_ANNOTATION.matcher(body).find()) {
                        disabledAdded++;
                        if (firstDisabledLoc.isEmpty()) {
                            firstDisabledLoc = currentFile + ":" + newLine;
                        }
                    }
                    assertsAdded += countMatches(ASSERT_CALL, body);
                }
                newLine++;
            } else if (line.startsWith("-")) {
                if (oldIsTestFile) {
                    String body = codeAtLine(repoRoot, mergeBase, oldFile, oldLine, line.substring(1), strippedCache);
                    int removed = countMatches(ASSERT_CALL, body);
                    if (removed > 0) {
                        assertsRemoved += removed;
                        if (firstRemovedAssertLoc.isEmpty()) {
                            firstRemovedAssertLoc = oldFile + ":" + oldLine;
                        }
                    }
                }
                oldLine++;
            } else if (line.startsWith(" ")) {
                oldLine++;
                newLine++;
            }
        }

        int netAssertsRemoved = assertsRemoved - assertsAdded;
        List<String> problems = new ArrayList<>();
        if (disabledAdded > 0) {
            problems.add("añadidos " + disabledAdded + " @Disabled/@Ignore");
        }
        if (netAssertsRemoved > 0) {
            problems.add("quitados " + assertsRemoved + " assert(s) y añadidos " + assertsAdded);
        }
        if (!deletedTests.isEmpty()) {
            problems.add("borrados " + deletedTests.size() + " fichero(s) de test ("
                    + String.join(", ", deletedTests) + ")");
        }

        if (!problems.isEmpty()) {
            String loc = !firstDisabledLoc.isEmpty() ? firstDisabledLoc
                    : (!deletedTests.isEmpty() ? deletedTests.get(0) + ":1" : firstRemovedAssertLoc);
            return new PrepushReport.Check("puertas", PrepushReport.Status.MAL,
                    String.join("; ", problems) + " (base: " + effectiveBase + ")", loc);
        }

        return new PrepushReport.Check("puertas", PrepushReport.Status.BIEN,
                "sin @Disabled/@Ignore añadidos, sin pérdida de asserts ni tests borrados (base: "
                        + effectiveBase + ")", "");
    }

    private static String codeAtLine(
            Path repoRoot,
            String ref,
            String relPath,
            int lineNum1Based,
            String fallbackLine,
            Map<String, String[]> cache) throws IOException, InterruptedException {
        if (relPath != null && !relPath.isBlank() && lineNum1Based > 0) {
            String key = ref + "\0" + relPath;
            String[] lines = cache.get(key);
            if (lines == null && !cache.containsKey(key)) {
                Optional<String> raw = GitClient.showFileAtRef(repoRoot, ref, relPath);
                lines = raw.map(s -> stripJavaCommentsPreservingLines(s).split("\n", -1)).orElse(null);
                cache.put(key, lines);
            }
            if (lines != null && lineNum1Based <= lines.length) {
                return lines[lineNum1Based - 1];
            }
        }
        return stripJavaCommentsPreservingLines(fallbackLine);
    }

    /**
     * Sustituye comentarios Java (//, /* * /, /** * /) por espacios preservando saltos de linea
     * para mantener la numeracion exacta de lineas y respetar literales de cadena/caracter/text block.
     */
    public static String stripJavaCommentsPreservingLines(String source) {
        if (source == null || source.isEmpty()) {
            return "";
        }
        int len = source.length();
        StringBuilder out = new StringBuilder(len);
        int i = 0;
        while (i < len) {
            char c = source.charAt(i);
            char next = i + 1 < len ? source.charAt(i + 1) : '\0';

            if (c == '/' && next == '/') {
                out.append("  ");
                i += 2;
                while (i < len && source.charAt(i) != '\n' && source.charAt(i) != '\r') {
                    out.append(' ');
                    i++;
                }
                continue;
            }
            if (c == '/' && next == '*') {
                out.append("  ");
                i += 2;
                while (i < len) {
                    char ch = source.charAt(i);
                    if (ch == '*' && i + 1 < len && source.charAt(i + 1) == '/') {
                        out.append("  ");
                        i += 2;
                        break;
                    }
                    out.append(ch == '\n' || ch == '\r' ? ch : ' ');
                    i++;
                }
                continue;
            }
            if (c == '"' && next == '"' && i + 2 < len && source.charAt(i + 2) == '"') {
                out.append("\"\"\"");
                i += 3;
                while (i < len) {
                    char ch = source.charAt(i);
                    out.append(ch);
                    if (ch == '\\' && i + 1 < len) {
                        out.append(source.charAt(i + 1));
                        i += 2;
                        continue;
                    }
                    if (ch == '"' && i + 2 < len && source.charAt(i + 1) == '"' && source.charAt(i + 2) == '"') {
                        out.append("\"\"");
                        i += 3;
                        break;
                    }
                    i++;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                char quote = c;
                out.append(c);
                i++;
                while (i < len) {
                    char ch = source.charAt(i);
                    out.append(ch);
                    if (ch == '\\' && i + 1 < len) {
                        out.append(source.charAt(i + 1));
                        i += 2;
                        continue;
                    }
                    i++;
                    if (ch == quote || ch == '\n') {
                        break;
                    }
                }
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static int countMatches(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        int count = 0;
        while (m.find()) {
            count++;
        }
        return count;
    }
}
