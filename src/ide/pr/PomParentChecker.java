package ide.pr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Comprueba la version minima del parent en pom.xml comparando por segmentos numericos.
 */
public final class PomParentChecker {

    private static final Pattern TAG_ARTIFACT = Pattern.compile("<artifactId>\\s*([^<\\s]+)\\s*</artifactId>");
    private static final Pattern TAG_VERSION = Pattern.compile("<version>\\s*([^<\\s]+)\\s*</version>");

    private PomParentChecker() {}

    public static PrepushReport.Check check(Path repoRoot, PrConfig config) throws IOException {
        if (config == null || config.pomParentArtefacto().isBlank() || config.pomParentMinimo().isBlank()) {
            return new PrepushReport.Check("parent", PrepushReport.Status.SIN_MEDIR,
                    "pom.parent.artefacto o pom.parent.minimo no configurados", "");
        }
        Path pom = repoRoot.resolve("pom.xml");
        if (!Files.isRegularFile(pom)) {
            return new PrepushReport.Check("parent", PrepushReport.Status.SIN_MEDIR,
                    "no hay pom.xml en la raíz del repositorio", "");
        }

        List<String> lines = Files.readAllLines(pom, StandardCharsets.UTF_8);
        ParentInfo info = parseParent(lines);
        if (info == null || !config.pomParentArtefacto().equals(info.artifactId())) {
            return new PrepushReport.Check("parent", PrepushReport.Status.SIN_MEDIR,
                    "pom.xml no declara parent '" + config.pomParentArtefacto() + "'", "");
        }
        if (info.version().isBlank()) {
            return new PrepushReport.Check("parent", PrepushReport.Status.SIN_MEDIR,
                    "parent sin <version> explícita", "");
        }

        String loc = "pom.xml:" + info.versionLine();
        int cmp = compareVersions(info.version(), config.pomParentMinimo());
        if (cmp < 0) {
            return new PrepushReport.Check("parent", PrepushReport.Status.MAL,
                    info.artifactId() + " " + info.version() + " < mínimo " + config.pomParentMinimo(),
                    loc);
        }
        return new PrepushReport.Check("parent", PrepushReport.Status.BIEN,
                info.artifactId() + " " + info.version() + " >= " + config.pomParentMinimo(),
                loc);
    }

    static int compareVersions(String actual, String minimum) {
        String[] aParts = stripSuffix(actual).split("\\.");
        String[] mParts = stripSuffix(minimum).split("\\.");
        int len = Math.max(aParts.length, mParts.length);
        for (int i = 0; i < len; i++) {
            int av = i < aParts.length ? parseLeadingInt(aParts[i]) : 0;
            int mv = i < mParts.length ? parseLeadingInt(mParts[i]) : 0;
            if (av != mv) {
                return Integer.compare(av, mv);
            }
        }
        return 0;
    }

    private static String stripSuffix(String v) {
        int dash = v.indexOf('-');
        return dash >= 0 ? v.substring(0, dash) : v;
    }

    private static int parseLeadingInt(String seg) {
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < seg.length(); i++) {
            char c = seg.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else {
                break;
            }
        }
        if (digits.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private record ParentInfo(String artifactId, String version, int versionLine) {}

    private static ParentInfo parseParent(List<String> lines) {
        boolean inComment = false;
        boolean inParent = false;
        String artifactId = "";
        String version = "";
        int versionLine = 1;

        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i);
            StringBuilder clean = new StringBuilder();
            int idx = 0;
            while (idx < raw.length()) {
                if (inComment) {
                    int end = raw.indexOf("-->", idx);
                    if (end < 0) {
                        idx = raw.length();
                    } else {
                        inComment = false;
                        idx = end + 3;
                    }
                } else {
                    int start = raw.indexOf("<!--", idx);
                    if (start < 0) {
                        clean.append(raw, idx, raw.length());
                        idx = raw.length();
                    } else {
                        clean.append(raw, idx, start);
                        inComment = true;
                        idx = start + 4;
                    }
                }
            }
            String line = clean.toString();
            if (!inParent) {
                if (line.contains("<parent>")) {
                    inParent = true;
                }
            }
            if (inParent) {
                Matcher ma = TAG_ARTIFACT.matcher(line);
                if (ma.find()) {
                    artifactId = ma.group(1).trim();
                }
                Matcher mv = TAG_VERSION.matcher(line);
                if (mv.find()) {
                    version = mv.group(1).trim();
                    versionLine = i + 1;
                }
                if (line.contains("</parent>")) {
                    return new ParentInfo(artifactId, version, versionLine);
                }
            }
        }
        return null;
    }
}
