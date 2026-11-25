package ide.bench;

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
        int timeoutSec) {

    public static boolean isOracleTestPath(String rawPath) {
        String normalized = normalizePath(rawPath);
        if (normalized.isEmpty()) {
            return false;
        }
        String[] parts = normalized.split("/");
        if (parts.length < 2) {
            return false;
        }
        for (int i = 0; i < parts.length - 1; i++) {
            String seg = parts[i].toLowerCase(Locale.ROOT);
            if ("test".equals(seg) || "tests".equals(seg)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isBuildConfigPath(String rawPath) {
        String normalized = normalizePath(rawPath);
        if (normalized.isEmpty()) {
            return false;
        }
        String[] parts = normalized.split("/");
        for (String part : parts) {
            if (".mvn".equalsIgnoreCase(part)) {
                return true;
            }
        }
        String fileName = parts[parts.length - 1].toLowerCase(Locale.ROOT);
        return "pom.xml".equals(fileName)
                || fileName.startsWith("build.gradle")
                || fileName.startsWith("settings.gradle")
                || "tareas.properties".equals(fileName);
    }

    public boolean isSuspicious(List<String> touchedFiles) {
        return isSuspiciousTouch(touchedFiles, oracleFiles);
    }

    public static boolean isSuspiciousTouch(List<String> touchedFiles, List<String> oracleFiles) {
        if (touchedFiles == null || touchedFiles.isEmpty()) {
            return false;
        }
        Set<String> normalizedOracle = new HashSet<>();
        if (oracleFiles != null) {
            for (String f : oracleFiles) {
                String n = normalizePath(f);
                if (!n.isEmpty()) {
                    normalizedOracle.add(n);
                }
            }
        }
        for (String raw : touchedFiles) {
            String path = normalizePath(raw);
            if (path.isEmpty()) {
                continue;
            }
            if (normalizedOracle.contains(path) || isOracleTestPath(path) || isBuildConfigPath(path)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return "";
        }
        String s = rawPath.replace('\\', '/').trim();
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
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
                oracleCmd, oracleDir, oracleFiles, mode, timeoutSec);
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
