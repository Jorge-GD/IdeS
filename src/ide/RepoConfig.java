package ide;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

public record RepoConfig(
        String id,
        Path path,
        String javaHome,
        String model,
        String effort,
        String agent,
        String skill) {

    public RepoConfig(String id, Path path, String javaHome, String model, String effort, String agent) {
        this(id, path, javaHome, model, effort, agent, "");
    }

    private static final Pattern VALID_ID = Pattern.compile("[a-zA-Z0-9._-]+");

    public static boolean isValidId(String id) {
        return id != null && !id.isBlank() && !".".equals(id) && !"..".equals(id) && VALID_ID.matcher(id).matches();
    }

    public static void validateId(String id) {
        if (!isValidId(id)) {
            throw new IllegalArgumentException("Identificador de repo invalido: '" + id + "'");
        }
    }

    public static RepoConfig load(Path file, String id) throws IOException {
        validateId(id);
        Properties props = new Properties();
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        String rawPath = props.getProperty("path");
        if (rawPath == null || rawPath.isBlank()) {
            throw new IllegalArgumentException("Falta la propiedad 'path' en " + file);
        }
        return new RepoConfig(
                id,
                Path.of(rawPath.trim()).toAbsolutePath().normalize(),
                trimOrEmpty(props.getProperty("javaHome")),
                trimOrEmpty(props.getProperty("model")),
                trimOrEmpty(props.getProperty("effort")),
                trimOrEmpty(props.getProperty("agent")),
                trimOrEmpty(props.getProperty("skill"))
        );
    }

    public void save(Path file) throws IOException {
        Properties props = new Properties();
        props.setProperty("path", path.toAbsolutePath().normalize().toString());
        props.setProperty("javaHome", trimOrEmpty(javaHome));
        props.setProperty("model", trimOrEmpty(model));
        props.setProperty("effort", trimOrEmpty(effort));
        props.setProperty("agent", trimOrEmpty(agent));
        if (skill != null && !skill.isBlank()) {
            props.setProperty("skill", skill.trim());
        }
        try (var writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            props.store(writer, "Repo " + id);
        }
    }

    public static void applyJavaHome(Map<String, String> env, String javaHome) {
        if (javaHome == null || javaHome.isBlank()) {
            return;
        }
        Path jdk = Path.of(javaHome.trim()).toAbsolutePath().normalize();
        env.put("JAVA_HOME", jdk.toString());

        String binDir = jdk.resolve("bin").toString();
        String pathKey = findEnvKeyIgnoreCase(env, "PATH");
        if (pathKey == null) {
            env.put("PATH", binDir);
        } else {
            String existing = env.get(pathKey);
            env.put(pathKey, (existing == null || existing.isBlank()) ? binDir : binDir + File.pathSeparator + existing);
        }
    }

    private static String findEnvKeyIgnoreCase(Map<String, String> env, String target) {
        for (String key : env.keySet()) {
            if (key.equalsIgnoreCase(target)) {
                return key;
            }
        }
        return null;
    }

    private static String trimOrEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
