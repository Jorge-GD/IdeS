package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public final class RepoStore {

    public record AddResult(
            RepoConfig repo,
            RepoDetector.Detection detection,
            boolean tasksWritten,
            boolean tasksPreexisted,
            boolean explicitJavaHome) {}

    private static final String DEFAULT_GLOBAL_MD = """
            1. Antes de escribir código, di qué das por supuesto. Si algo es ambiguo, pregunta.
            2. El mínimo código que resuelve lo pedido. Sin abstracciones por si acaso.
            3. Toca solo lo pedido. No limpies ni refactorices el código de al lado.
            4. Antes de editar, di qué test o comando demostrará que funciona, y no digas «hecho» hasta que pase.
            """;

    private final AppConfig config;

    public RepoStore(AppConfig config) {
        this.config = config;
    }

    public RepoConfig add(String id, Path rawPath, String javaHome) throws IOException {
        return addWithDetection(id, rawPath, javaHome).repo();
    }

    public AddResult addWithDetection(String id, Path rawPath, String javaHome) throws IOException {
        RepoConfig.validateId(id);
        Path repoPath = rawPath.toAbsolutePath().normalize();
        if (!Files.isDirectory(repoPath)) {
            throw new IllegalArgumentException("La ruta del repositorio no existe o no es un directorio: " + repoPath);
        }
        boolean explicitJavaHome = javaHome != null && !javaHome.isBlank();
        if (explicitJavaHome) {
            Path jdkPath = Path.of(javaHome.trim()).toAbsolutePath().normalize();
            if (!Files.isDirectory(jdkPath)) {
                throw new IllegalArgumentException("La ruta de --java-home no existe o no es un directorio: " + jdkPath);
            }
            javaHome = jdkPath.toString();
        } else {
            javaHome = "";
        }

        config.ensureInitialized();
        boolean isFirstRepo = listAll().isEmpty();
        Path repoDir = config.repoDir(id);
        if (Files.exists(config.repoPropertiesFile(id))) {
            throw new IllegalArgumentException("El repositorio '" + id + "' ya existe en " + repoDir);
        }

        if (isFirstRepo) {
            Path globalFile = config.globalInstructionsFile();
            if (!Files.exists(globalFile)) {
                Files.writeString(globalFile, DEFAULT_GLOBAL_MD, StandardCharsets.UTF_8);
            }
        }

        RepoDetector.Detection detection = RepoDetector.detect(repoPath, config);
        if (!explicitJavaHome && !detection.detectedJavaHome().isBlank()) {
            javaHome = detection.detectedJavaHome();
        }

        Files.createDirectories(repoDir);
        Files.createDirectories(config.historyDir(id));
        Files.createDirectories(config.runsDir(id));

        RepoConfig repo = new RepoConfig(id, repoPath, javaHome, "", "", "");
        repo.save(config.repoPropertiesFile(id));

        String initial = HandoffTemplate.initialContent(id, LocalDate.now());
        Files.writeString(config.handoffFile(id), initial, StandardCharsets.UTF_8);

        Path tasksFile = config.tasksFile(id);
        boolean tasksPreexisted = Files.exists(tasksFile);
        boolean tasksWritten = false;
        if (!tasksPreexisted && !detection.tasks().isEmpty()) {
            TaskCatalog.writeInitial(tasksFile, detection.tasks());
            tasksWritten = true;
        }
        return new AddResult(repo, detection, tasksWritten, tasksPreexisted, explicitJavaHome);
    }

    public boolean exists(String id) {
        return RepoConfig.isValidId(id) && Files.isRegularFile(config.repoPropertiesFile(id));
    }

    public RepoConfig load(String id) throws IOException {
        RepoConfig.validateId(id);
        Path propFile = config.repoPropertiesFile(id);
        if (!Files.isRegularFile(propFile)) {
            throw new IllegalArgumentException("Repositorio no registrado: '" + id + "'");
        }
        return RepoConfig.load(propFile, id);
    }

    public Optional<RepoConfig> findByDirectory(Path dir) throws IOException {
        Path normalizedDir = realOrNormalized(dir);
        RepoConfig best = null;
        int bestDepth = -1;
        for (RepoConfig repo : listAll()) {
            Path repoPath = realOrNormalized(repo.path());
            if (normalizedDir.startsWith(repoPath)) {
                int depth = repoPath.getNameCount();
                if (depth > bestDepth) {
                    best = repo;
                    bestDepth = depth;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    public RepoConfig resolveFromDirectory(Path dir) throws IOException {
        Path normalized = dir.toAbsolutePath().normalize();
        return findByDirectory(normalized).orElseThrow(() -> new IllegalArgumentException(
                "El directorio actual no pertenece a ningún repositorio registrado: " + normalized));
    }

    private static Path realOrNormalized(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        try {
            return Files.exists(abs) ? abs.toRealPath() : abs;
        } catch (IOException e) {
            return abs;
        }
    }

    public List<RepoConfig> listAll() throws IOException {
        Path reposDir = config.reposDir();
        if (!Files.isDirectory(reposDir)) {
            return List.of();
        }
        List<RepoConfig> result = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(reposDir)) {
            List<Path> sorted = dirs.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path dir : sorted) {
                String id = dir.getFileName().toString();
                Path propFile = config.repoPropertiesFile(id);
                if (Files.isRegularFile(propFile)) {
                    result.add(RepoConfig.load(propFile, id));
                }
            }
        }
        return result;
    }
}
