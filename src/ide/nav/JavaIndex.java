package ide.nav;

import ide.AppConfig;
import ide.RepoConfig;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Fachada principal del indice incremental de navegacion Java para un repositorio.
 */
public final class JavaIndex {

    private final Path repoRoot;
    private final int javaLevel;
    private final JavaFileScanner scanner;
    private final JavaSourceParser parser;
    private final SymbolStore store;
    private final DefinitionResolver resolver;
    private final UsageFinder usageFinder;

    private JavaIndex(Path repoRoot, int javaLevel) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.javaLevel = JavaLevelResolver.normalize(javaLevel);
        this.scanner = new JavaFileScanner();
        this.parser = new JavaSourceParser(this.javaLevel);
        this.store = new SymbolStore();
        this.resolver = new DefinitionResolver(this.repoRoot, this.store, this.parser);
        this.usageFinder = new UsageFinder();
    }

    public static JavaIndex open(Path repoRoot) {
        return open(repoRoot, null, null);
    }

    public static JavaIndex open(Path repoRoot, int javaLevel) {
        return new JavaIndex(repoRoot, javaLevel);
    }

    public static JavaIndex open(Path repoRoot, RepoConfig repoConfig, AppConfig appConfig) {
        int level = JavaLevelResolver.resolve(repoRoot, repoConfig, appConfig);
        return new JavaIndex(repoRoot, level);
    }

    public Path repoRoot() {
        return repoRoot;
    }

    public int javaLevel() {
        return javaLevel;
    }

    public IndexStats update() throws IOException {
        Map<Path, JavaFileScanner.FileMeta> diskFiles = scanner.scan(repoRoot);

        List<Path> removed = new ArrayList<>();
        for (Path indexed : store.indexedFiles()) {
            if (!diskFiles.containsKey(indexed)) {
                removed.add(indexed);
            }
        }
        for (Path path : removed) {
            store.remove(path);
        }

        List<JavaSourceParser.ParseRequest> toParse = new ArrayList<>();
        int skipped = 0;
        for (Map.Entry<Path, JavaFileScanner.FileMeta> entry : diskFiles.entrySet()) {
            Path rel = entry.getKey();
            JavaFileScanner.FileMeta meta = entry.getValue();
            FileSymbols existing = store.fileSymbols(rel);
            if (existing != null
                    && existing.size() == meta.size()
                    && existing.lastModified().equals(meta.lastModified())) {
                skipped++;
            } else {
                toParse.add(new JavaSourceParser.ParseRequest(
                        rel, repoRoot.resolve(rel), meta.lastModified(), meta.size()));
            }
        }

        List<FileSymbols> parsed = parser.parseBatch(toParse);
        for (FileSymbols fs : parsed) {
            store.put(fs);
        }

        int errorFiles = 0;
        for (Path rel : store.indexedFiles()) {
            FileSymbols fs = store.fileSymbols(rel);
            if (fs != null && fs.syntaxErrorCount() > 0) {
                errorFiles++;
            }
        }

        return new IndexStats(diskFiles.size(), parsed.size(), skipped, removed.size(), errorFiles);
    }

    public FileOutline outline(Path file) {
        return store.outline(toRelativePath(file));
    }

    public List<TypeSymbol> findType(String name) {
        return store.findType(name);
    }

    public List<MethodSymbol> findMethod(String name) {
        return store.findMethod(name);
    }

    public List<DefinitionCandidate> definitionAt(Path file, int line, int column) {
        return resolver.definitionAt(toRelativePath(file), line, column);
    }

    public List<Usage> usages(String name) {
        return usageFinder.findUsages(repoRoot, store.indexedFiles(), name);
    }

    private Path toRelativePath(Path file) {
        if (file == null) {
            throw new IllegalArgumentException("La ruta del fichero no puede ser null");
        }
        if (file.isAbsolute()) {
            Path norm = file.toAbsolutePath().normalize();
            if (norm.startsWith(repoRoot)) {
                return repoRoot.relativize(norm).normalize();
            }
        }
        return file.normalize();
    }
}
