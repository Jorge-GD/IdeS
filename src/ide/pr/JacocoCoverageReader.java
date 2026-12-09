package ide.pr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lector agregado de informes JaCoCo (target/site/jacoco/jacoco.csv) por nombre de columna.
 */
public final class JacocoCoverageReader {

    public record CoverageSummary(
            boolean present,
            boolean stale,
            long lineCovered,
            long lineMissed,
            long branchCovered,
            long branchMissed) {

        public double linePercent() {
            long total = lineCovered + lineMissed;
            return total == 0 ? 100.0 : (100.0 * lineCovered) / total;
        }

        public double branchPercent() {
            long total = branchCovered + branchMissed;
            return total == 0 ? 100.0 : (100.0 * branchCovered) / total;
        }

        public String formattedSummary() {
            if (!present || stale) {
                return "sin medir";
            }
            return String.format(Locale.ROOT, "líneas %.1f %% | ramas %.1f %%", linePercent(), branchPercent());
        }
    }

    private JacocoCoverageReader() {}

    public static CoverageSummary read(Path repoRoot) throws IOException {
        if (repoRoot == null || !Files.isDirectory(repoRoot)) {
            return new CoverageSummary(false, false, 0, 0, 0, 0);
        }
        List<Path> csvFiles = new ArrayList<>();
        long[] latestMainMtime = {Long.MIN_VALUE};

        Files.walkFileTree(repoRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                Path name = dir.getFileName();
                if (name != null) {
                    String n = name.toString();
                    if (".git".equals(n) || ".idefalso".equals(n) || "node_modules".equals(n)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String rel = repoRoot.relativize(file).toString().replace('\\', '/');
                if (rel.equals("target/site/jacoco/jacoco.csv")
                        || rel.endsWith("/target/site/jacoco/jacoco.csv")) {
                    csvFiles.add(file);
                } else if (rel.startsWith("src/main/") || rel.contains("/src/main/")) {
                    long mtime = attrs.lastModifiedTime().toMillis();
                    if (mtime > latestMainMtime[0]) {
                        latestMainMtime[0] = mtime;
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });

        if (csvFiles.isEmpty()) {
            return new CoverageSummary(false, false, 0, 0, 0, 0);
        }

        long oldestCsvMtime = Long.MAX_VALUE;
        for (Path csv : csvFiles) {
            long mtime = Files.getLastModifiedTime(csv).toMillis();
            if (mtime < oldestCsvMtime) {
                oldestCsvMtime = mtime;
            }
        }
        if (latestMainMtime[0] != Long.MIN_VALUE && oldestCsvMtime < latestMainMtime[0]) {
            return new CoverageSummary(true, true, 0, 0, 0, 0);
        }

        long lineMissed = 0;
        long lineCovered = 0;
        long branchMissed = 0;
        long branchCovered = 0;
        boolean parsedAny = false;

        for (Path csv : csvFiles) {
            List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                continue;
            }
            String[] headers = lines.get(0).split(",", -1);
            int idxLineMissed = indexOf(headers, "LINE_MISSED");
            int idxLineCovered = indexOf(headers, "LINE_COVERED");
            int idxBranchMissed = indexOf(headers, "BRANCH_MISSED");
            int idxBranchCovered = indexOf(headers, "BRANCH_COVERED");
            if (idxLineMissed < 0 || idxLineCovered < 0 || idxBranchMissed < 0 || idxBranchCovered < 0) {
                continue;
            }
            parsedAny = true;
            for (int i = 1; i < lines.size(); i++) {
                String row = lines.get(i).trim();
                if (row.isEmpty()) {
                    continue;
                }
                String[] cols = row.split(",", -1);
                lineMissed += parseLongSafe(cols, idxLineMissed);
                lineCovered += parseLongSafe(cols, idxLineCovered);
                branchMissed += parseLongSafe(cols, idxBranchMissed);
                branchCovered += parseLongSafe(cols, idxBranchCovered);
            }
        }

        if (!parsedAny) {
            return new CoverageSummary(false, false, 0, 0, 0, 0);
        }
        return new CoverageSummary(true, false, lineCovered, lineMissed, branchCovered, branchMissed);
    }

    public static PrepushReport.Check check(Path repoRoot, PrConfig config) throws IOException {
        CoverageSummary sum = read(repoRoot);
        if (!sum.present()) {
            return new PrepushReport.Check("cobertura", PrepushReport.Status.SIN_MEDIR,
                    "sin informe de JaCoCo (sin medir)", "");
        }
        if (sum.stale()) {
            return new PrepushReport.Check("cobertura", PrepushReport.Status.SIN_MEDIR,
                    "informe viejo: src/main cambió después de jacoco.csv", "");
        }
        boolean hasLineMin = config.coberturaMinimaLineas().isPresent();
        boolean hasBranchMin = config.coberturaMinimaRamas().isPresent();
        if (!hasLineMin && !hasBranchMin) {
            return new PrepushReport.Check("cobertura", PrepushReport.Status.SIN_MEDIR,
                    sum.formattedSummary() + " (sin mínimos en pr.properties)", "");
        }

        List<String> fails = new ArrayList<>();
        if (hasLineMin && sum.linePercent() < config.coberturaMinimaLineas().getAsDouble()) {
            fails.add(String.format(Locale.ROOT, "líneas %.1f %% < %.1f %%",
                    sum.linePercent(), config.coberturaMinimaLineas().getAsDouble()));
        }
        if (hasBranchMin && sum.branchPercent() < config.coberturaMinimaRamas().getAsDouble()) {
            fails.add(String.format(Locale.ROOT, "ramas %.1f %% < %.1f %%",
                    sum.branchPercent(), config.coberturaMinimaRamas().getAsDouble()));
        }
        if (!fails.isEmpty()) {
            return new PrepushReport.Check("cobertura", PrepushReport.Status.MAL,
                    String.join("; ", fails), "");
        }
        return new PrepushReport.Check("cobertura", PrepushReport.Status.BIEN,
                sum.formattedSummary(), "");
    }

    private static int indexOf(String[] headers, String name) {
        for (int i = 0; i < headers.length; i++) {
            if (name.equalsIgnoreCase(headers[i].trim())) {
                return i;
            }
        }
        return -1;
    }

    private static long parseLongSafe(String[] cols, int idx) {
        if (idx < 0 || idx >= cols.length) {
            return 0L;
        }
        try {
            return Long.parseLong(cols[idx].trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
