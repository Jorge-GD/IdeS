package ide.bench;

import ide.RepoPathRules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Definicion persistente de una tarea del banco en IDE_HOME/bench/<banco>/<id>/tarea.properties.
 */
public record BenchTask(
        String id,
        String repoId,
        String baseCommit,
        String sourceCommit,
        String instruction,
        String oracleCmd,
        String oracleDir,
        List<String> oracleFiles,
        String mode,
        int timeoutSec,
        boolean oracleVisible,
        String suiteCmd,
        String suiteMode,
        List<String> knownFailures) {

    public static final String SUITE_FULL = "completa";
    public static final String SUITE_PACKAGES = "paquetes";

    public BenchTask {
        suiteCmd = suiteCmd == null ? "" : suiteCmd.trim();
        suiteMode = suiteMode == null || suiteMode.isBlank() ? SUITE_FULL : suiteMode.trim();
        if (!SUITE_FULL.equals(suiteMode) && !SUITE_PACKAGES.equals(suiteMode)) {
            throw new IllegalArgumentException(
                    "suite.modo debe ser " + SUITE_FULL + "|" + SUITE_PACKAGES + ": " + suiteMode);
        }
        knownFailures = knownFailures == null ? List.of() : List.copyOf(knownFailures);
    }

    public BenchTask(
            String id,
            String repoId,
            String baseCommit,
            String sourceCommit,
            String instruction,
            String oracleCmd,
            String oracleDir,
            List<String> oracleFiles,
            String mode,
            int timeoutSec) {
        this(id, repoId, baseCommit, sourceCommit, instruction, oracleCmd, oracleDir, oracleFiles,
                mode, timeoutSec, true, "", SUITE_FULL, List.of());
    }

    public static boolean isOracleTestPath(String rawPath) {
        return RepoPathRules.isTestPath(rawPath);
    }

    public static boolean isBuildConfigPath(String rawPath) {
        return RepoPathRules.isBuildConfigPath(rawPath);
    }

    /**
     * Con oraculo visible vale isSuspiciousTouch. Con oraculo oculto el agente no ve esos tests y el oraculo
     * se vuelve a aplicar encima: sus propios tests o el pom.xml son normales y solo cuenta tocar alguno de
     * los ficheros exactos del oraculo.
     */
    public boolean isSuspicious(List<String> touchedFiles) {
        return isSuspicious(touchedFiles, oracleVisible);
    }

    public boolean isSuspicious(List<String> touchedFiles, boolean effectiveOracleVisible) {
        return effectiveOracleVisible
                ? isSuspiciousTouch(touchedFiles, oracleFiles)
                : touchesOracleFile(touchedFiles, oracleFiles);
    }

    public static boolean isSuspiciousTouch(List<String> touchedFiles, List<String> oracleFiles) {
        return RepoPathRules.isSuspiciousTouch(touchedFiles, oracleFiles);
    }

    private static boolean touchesOracleFile(List<String> touchedFiles, List<String> oracleFiles) {
        return RepoPathRules.touchesAnyPath(touchedFiles, oracleFiles);
    }

    private static String normalizePath(String rawPath) {
        return RepoPathRules.normalizePath(rawPath);
    }

    public static String deriveTaskId(String commitSha, String commitMessage) {
        String shortSha = commitSha.length() >= 7 ? commitSha.substring(0, 7) : commitSha;
        String firstLine = commitMessage == null ? "" : commitMessage.split("\\R", 2)[0].trim();
        String slug = firstLine.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.length() > 32) {
            slug = slug.substring(0, 32).replaceAll("-+$", "");
        }
        return slug.isEmpty() ? shortSha : shortSha + "-" + slug;
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Properties props = new Properties();
        props.setProperty("id", id);
        props.setProperty("repo", repoId);
        props.setProperty("commit.base", baseCommit);
        props.setProperty("commit.origen", sourceCommit);
        props.setProperty("instruccion", instruction);
        props.setProperty("oraculo.cmd", oracleCmd);
        props.setProperty("oraculo.dir", oracleDir == null ? "" : oracleDir);
        props.setProperty("oraculo.ficheros", String.join(",", oracleFiles));
        props.setProperty("modo", mode);
        props.setProperty("timeout.seg", Integer.toString(timeoutSec));
        props.setProperty("oraculo.visible", Boolean.toString(oracleVisible));
        props.setProperty("suite.modo", suiteMode);
        if (!suiteCmd.isEmpty()) {
            props.setProperty("suite.cmd", suiteCmd);
        }
        if (!knownFailures.isEmpty()) {
            props.setProperty("suite.fallos_conocidos", String.join(",", knownFailures));
        }
        try (var writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            props.store(writer, "Tarea de banco " + id);
        }
    }

    public static BenchTask load(Path file, String fallbackId) throws IOException {
        Properties props = new Properties();
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        String id = nonBlankOr(props.getProperty("id"), fallbackId);
        String repoId = requireProperty(props, "repo", file);
        String baseCommit = requireProperty(props, "commit.base", file);
        String sourceCommit = requireProperty(props, "commit.origen", file);
        String instruction = requireProperty(props, "instruccion", file);
        String oracleCmd = requireProperty(props, "oraculo.cmd", file);
        String oracleDir = nonBlankOr(props.getProperty("oraculo.dir"), "");
        List<String> oracleFiles = parseFilesList(props.getProperty("oraculo.ficheros"));
        if (oracleFiles.isEmpty()) {
            throw new IllegalArgumentException("Falta 'oraculo.ficheros' en " + file);
        }
        String mode = nonBlankOr(props.getProperty("modo"), "agente");
        String rawTimeout = nonBlankOr(props.getProperty("timeout.seg"), "300");
        int timeoutSec = Integer.parseInt(rawTimeout);
        if (timeoutSec <= 0) {
            throw new IllegalArgumentException("timeout.seg debe ser > 0 en " + file);
        }
        return new BenchTask(id, repoId, baseCommit, sourceCommit, instruction,
                oracleCmd, oracleDir, oracleFiles, mode, timeoutSec,
                parseVisible(props.getProperty("oraculo.visible"), file),
                nonBlankOr(props.getProperty("suite.cmd"), ""),
                nonBlankOr(props.getProperty("suite.modo"), SUITE_FULL),
                parseFilesList(props.getProperty("suite.fallos_conocidos")));
    }

    private static boolean parseVisible(String raw, Path file) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty() || "true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new IllegalArgumentException("oraculo.visible debe ser true|false en " + file + ": " + raw);
    }

    public static List<BenchTask> loadAll(Path benchDir) throws IOException {
        if (!Files.isDirectory(benchDir)) {
            return List.of();
        }
        List<BenchTask> tasks = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(benchDir)) {
            List<Path> sorted = dirs.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path dir : sorted) {
                String name = dir.getFileName().toString();
                if ("runs".equalsIgnoreCase(name) || name.startsWith(".")) {
                    continue;
                }
                Path taskFile = dir.resolve("tarea.properties");
                if (Files.isRegularFile(taskFile)) {
                    tasks.add(load(taskFile, name));
                }
            }
        }
        return tasks;
    }

    private static List<String> parseFilesList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split("[,\\r\\n]+")) {
            String trimmed = part.trim().replace('\\', '/');
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return List.copyOf(out);
    }

    private static String requireProperty(Properties props, String key, Path file) {
        String val = props.getProperty(key);
        if (val == null || val.isBlank()) {
            throw new IllegalArgumentException("Falta '" + key + "' en " + file);
        }
        return val.trim();
    }

    private static String nonBlankOr(String val, String fallback) {
        return (val == null || val.isBlank()) ? fallback : val.trim();
    }
}
