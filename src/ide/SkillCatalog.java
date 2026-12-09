package ide;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Descubre y resuelve skills/preambulos (*.md) desde IDEFALSO_HOME/skills/ y la carpeta skills/ del proyecto.
 */
public final class SkillCatalog {

    private static final Pattern VALID_ID = Pattern.compile("[a-zA-Z0-9._-]+");

    public record SkillInfo(String id, String title, String sha12, String source, Path file) {}

    public record SkillSelection(String id, String sha12, String content) {
        public static final SkillSelection EMPTY = new SkillSelection("", "", "");

        public boolean isEmpty() {
            return id == null || id.isBlank() || content == null || content.isBlank();
        }
    }

    private final AppConfig config;
    private final Path builtInDirOverride;

    public SkillCatalog(AppConfig config) {
        this(config, null);
    }

    public SkillCatalog(AppConfig config, Path builtInDirOverride) {
        this.config = config;
        this.builtInDirOverride = builtInDirOverride;
    }

    public List<SkillInfo> listAll() throws IOException {
        Map<String, SkillInfo> byId = new LinkedHashMap<>();
        Path builtIn = resolveBuiltInDir();
        if (builtIn != null && Files.isDirectory(builtIn)) {
            scanDir(builtIn, "builtin", byId);
        }
        Path userDir = config.skillsDir();
        if (userDir != null && Files.isDirectory(userDir)) {
            scanDir(userDir, "user", byId);
        }
        List<SkillInfo> list = new ArrayList<>(byId.values());
        list.sort(java.util.Comparator.comparing(SkillInfo::id));
        return List.copyOf(list);
    }

    public static String resolveEffectiveSkill(
            RepoConfig repo, boolean write, String requestedSkill, AppConfig config) {
        if (requestedSkill != null && !requestedSkill.isBlank()) {
            return requestedSkill.trim();
        }
        if (repo != null && repo.skill() != null && !repo.skill().isBlank()) {
            return repo.skill().trim();
        }
        if (config != null && config.agentSkill() != null && !config.agentSkill().isBlank()) {
            return config.agentSkill().trim();
        }
        if (write && repo != null && config != null
                && RepoDetector.detect(repo.path(), config).maven()) {
            return config.agentSkillWrite();
        }
        return "";
    }

    public SkillSelection resolveById(String rawId) throws IOException {
        if (rawId == null || rawId.isBlank()) {
            return SkillSelection.EMPTY;
        }
        String trimmed = rawId.trim();
        if ("none".equalsIgnoreCase(trimmed)) {
            return SkillSelection.EMPTY;
        }
        String id = normalizeAndValidateId(trimmed);
        for (SkillInfo info : listAll()) {
            if (info.id().equals(id)) {
                String content = Files.readString(info.file(), StandardCharsets.UTF_8);
                return new SkillSelection(info.id(), info.sha12(), content);
            }
        }
        throw new IllegalArgumentException("Skill no encontrada: '" + rawId + "'");
    }

    public SkillSelection loadFromFile(Path file) throws IOException {
        if (file == null) {
            throw new IllegalArgumentException("Ruta de preambulo nula");
        }
        Path abs = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(abs)) {
            throw new IllegalArgumentException("No existe el fichero de preambulo: " + abs);
        }
        String content = Files.readString(abs, StandardCharsets.UTF_8);
        String name = abs.getFileName().toString();
        String id = name.toLowerCase(Locale.ROOT).endsWith(".md") && name.length() > 3
                ? name.substring(0, name.length() - 3)
                : name;
        return new SkillSelection(id, sha12(content), content);
    }

    public static String normalizeAndValidateId(String rawId) {
        if (rawId == null || rawId.isBlank()) {
            throw new IllegalArgumentException("Identificador de skill vacio");
        }
        String trimmed = rawId.trim();
        if (trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("..")) {
            throw new IllegalArgumentException("Identificador de skill invalido: '" + rawId + "'");
        }
        String id = trimmed.toLowerCase(Locale.ROOT).endsWith(".md") && trimmed.length() > 3
                ? trimmed.substring(0, trimmed.length() - 3)
                : trimmed;
        if (id.isEmpty() || ".".equals(id) || "..".equals(id) || !VALID_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Identificador de skill invalido: '" + rawId + "'");
        }
        return id;
    }

    private void scanDir(Path dir, String source, Map<String, SkillInfo> target) throws IOException {
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream
                    .filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".md"))
                    .sorted(java.util.Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path file : files) {
                String name = file.getFileName().toString();
                String id = name.substring(0, name.length() - 3);
                if (!VALID_ID.matcher(id).matches()) {
                    continue;
                }
                String content = Files.readString(file, StandardCharsets.UTF_8);
                String title = extractTitle(content, id);
                target.put(id, new SkillInfo(id, title, sha12(content), source, file.toAbsolutePath().normalize()));
            }
        }
    }

    private Path resolveBuiltInDir() {
        if (builtInDirOverride != null) {
            return builtInDirOverride.toAbsolutePath().normalize();
        }
        try {
            var codeSource = SkillCatalog.class.getProtectionDomain().getCodeSource();
            if (codeSource != null && codeSource.getLocation() != null) {
                Path dir = Path.of(codeSource.getLocation().toURI()).toAbsolutePath().normalize();
                if (Files.isRegularFile(dir)) {
                    dir = dir.getParent();
                }
                for (int i = 0; i < 6 && dir != null; i++) {
                    Path candidate = dir.resolve("skills");
                    if (Files.isDirectory(candidate)) {
                        return candidate;
                    }
                    dir = dir.getParent();
                }
            }
        } catch (URISyntaxException ignored) {
        }
        Path cwdSkills = Path.of("skills").toAbsolutePath().normalize();
        return Files.isDirectory(cwdSkills) ? cwdSkills : null;
    }

    private static String extractTitle(String content, String fallback) {
        if (content == null || content.isBlank()) {
            return fallback;
        }
        for (String line : content.split("\\R")) {
            String t = line.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (t.startsWith("#")) {
                t = t.replaceFirst("^#+\\s*", "").trim();
            }
            return t.isEmpty() ? fallback : t;
        }
        return fallback;
    }

    public static String sha12(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(12);
            for (int i = 0; i < 6; i++) {
                sb.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
                sb.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
