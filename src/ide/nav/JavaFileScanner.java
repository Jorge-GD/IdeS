package ide.nav;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Recorre un repositorio buscando ficheros .java y omitiendo target/, build/ y .git/.
 */
public final class JavaFileScanner {

    private static final Set<String> IGNORED_DIRS = Set.of("target", "build", ".git");

    public record FileMeta(FileTime lastModified, long size) {}

    public Map<Path, FileMeta> scan(Path repoRoot) throws IOException {
        Path root = repoRoot.toAbsolutePath().normalize();
        Map<Path, FileMeta> found = new LinkedHashMap<>();
        if (!Files.isDirectory(root)) {
            return found;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(root)) {
                    Path name = dir.getFileName();
                    if (name != null && IGNORED_DIRS.contains(name.toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile()) {
                    Path name = file.getFileName();
                    if (name != null && name.toString().endsWith(".java")) {
                        Path rel = root.relativize(file).normalize();
                        found.put(rel, new FileMeta(attrs.lastModifiedTime(), attrs.size()));
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return found;
    }
}
