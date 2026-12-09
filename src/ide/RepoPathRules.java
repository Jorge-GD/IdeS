package ide;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reglas compartidas de clasificacion de rutas de repositorio (tests, codigo principal y ficheros de build).
 */
public final class RepoPathRules {

    private RepoPathRules() {}

    public static String normalizePath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String p = rawPath.replace('\\', '/').trim();
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        while (p.contains("//")) {
            p = p.replace("//", "/");
        }
        while (p.endsWith("/") && p.length() > 1) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    public static boolean isTestPath(String rawPath) {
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

    public static boolean isMainCodePath(String rawPath) {
        String normalized = normalizePath(rawPath);
        if (normalized.isEmpty()) {
            return false;
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        return lower.startsWith("src/main/") || lower.contains("/src/main/");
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

    public static boolean touchesAnyPath(List<String> touchedFiles, List<String> targetFiles) {
        if (touchedFiles == null || touchedFiles.isEmpty() || targetFiles == null || targetFiles.isEmpty()) {
            return false;
        }
        Set<String> targets = new HashSet<>();
        for (String f : targetFiles) {
            String norm = normalizePath(f);
            if (!norm.isEmpty()) {
                targets.add(norm);
            }
        }
        for (String raw : touchedFiles) {
            if (targets.contains(normalizePath(raw))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isSuspiciousTouch(List<String> touchedFiles, List<String> oracleFiles) {
        if (touchedFiles == null || touchedFiles.isEmpty()) {
            return false;
        }
        if (touchesAnyPath(touchedFiles, oracleFiles)) {
            return true;
        }
        for (String raw : touchedFiles) {
            String path = normalizePath(raw);
            if (!path.isEmpty() && (isTestPath(path) || isBuildConfigPath(path))) {
                return true;
            }
        }
        return false;
    }
}
