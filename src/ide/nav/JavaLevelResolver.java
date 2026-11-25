package ide.nav;

import ide.AppConfig;
import ide.RepoConfig;
import ide.RepoDetector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resuelve el nivel de fuente Java de un repositorio a partir de su configuracion o pom.xml.
 */
public final class JavaLevelResolver {

    public static final int DEFAULT_LEVEL = 21;
    private static final int MIN_LEVEL = 8;
    private static final Pattern VERSION_IN_PATH = Pattern.compile("(?:jdk|java|jre)[-_]?(1\\.8|\\d{1,2})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RELEASE_JAVA_VERSION = Pattern.compile("JAVA_VERSION=\"([^\"]+)\"");

    private JavaLevelResolver() {}

    public static int resolve(Path repoRoot, RepoConfig repoConfig, AppConfig appConfig) {
        if (repoConfig != null && repoConfig.javaHome() != null && !repoConfig.javaHome().isBlank()) {
            int fromHome = resolveFromJavaHome(Path.of(repoConfig.javaHome().trim()), appConfig);
            if (fromHome > 0) {
                return normalize(fromHome);
            }
        }
        if (repoRoot != null) {
            int fromPom = resolveFromPom(repoRoot, appConfig);
            if (fromPom > 0) {
                return normalize(fromPom);
            }
        }
        return DEFAULT_LEVEL;
    }

    public static int normalize(int level) {
        int max = Runtime.version().feature();
        if (level < MIN_LEVEL) {
            return MIN_LEVEL;
        }
        return Math.min(level, max);
    }

    public static int parseLevel(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        String normalized = AppConfig.normalizeJavaVersion(raw);
        if (normalized.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(normalized);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int resolveFromJavaHome(Path javaHome, AppConfig appConfig) {
        Path normalizedHome = javaHome.toAbsolutePath().normalize();
        if (appConfig != null) {
            for (int candidate : List.of(8, 11, 17, 21, 25)) {
                String configured = appConfig.jdkPath(Integer.toString(candidate));
                if (!configured.isBlank()) {
                    Path cfgPath = Path.of(configured).toAbsolutePath().normalize();
                    if (cfgPath.equals(normalizedHome)) {
                        return candidate;
                    }
                }
            }
        }
        Path releaseFile = normalizedHome.resolve("release");
        if (Files.isRegularFile(releaseFile)) {
            try {
                String content = Files.readString(releaseFile, StandardCharsets.UTF_8);
                Matcher m = RELEASE_JAVA_VERSION.matcher(content);
                if (m.find()) {
                    int parsed = parseLevel(m.group(1));
                    if (parsed > 0) {
                        return parsed;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        Path fileName = normalizedHome.getFileName();
        if (fileName != null) {
            Matcher m = VERSION_IN_PATH.matcher(fileName.toString());
            if (m.find()) {
                return parseLevel(m.group(1));
            }
        }
        return 0;
    }

    private static int resolveFromPom(Path repoRoot, AppConfig appConfig) {
        if (!Files.isRegularFile(repoRoot.resolve("pom.xml"))) {
            return 0;
        }
        try {
            AppConfig cfg = appConfig != null ? appConfig : AppConfig.load(repoRoot.resolve(".nonexistent-idefalso-cfg"));
            RepoDetector.Detection detection = RepoDetector.detect(repoRoot, cfg);
            return parseLevel(detection.javaVersion());
        } catch (IOException e) {
            return 0;
        }
    }
}
