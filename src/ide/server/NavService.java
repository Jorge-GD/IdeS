package ide.server;

import ide.AppConfig;
import ide.RepoConfig;
import ide.mapa.MapaQueryService;
import ide.nav.DefinitionCandidate;
import ide.nav.FileOutline;
import ide.nav.IndexStats;
import ide.nav.JavaIndex;
import ide.nav.MethodSymbol;
import ide.nav.TypeSymbol;
import ide.nav.Usage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gestiona un indice JavaIndex incremental por repositorio, seguro para multiples hilos HTTP.
 */
public final class NavService {

    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 500;

    private static final class RepoNav {
        final Path root;
        final JavaIndex index;
        MapaQueryService.GraphSnapshot cachedGraph;

        RepoNav(Path root, JavaIndex index) {
            this.root = root;
            this.index = index;
        }
    }

    public record SymbolsResult(List<TypeSymbol> types, List<MethodSymbol> methods) {}

    private final AppConfig config;
    private final ConcurrentHashMap<String, RepoNav> indices = new ConcurrentHashMap<>();

    public NavService(AppConfig config) {
        this.config = config;
    }

    public FileOutline outline(RepoConfig repo, String rawFile) throws IOException {
        Path rel = resolveRepoFile(repo, rawFile);
        RepoNav nav = entryFor(repo);
        synchronized (nav) {
            nav.index.update();
            return nav.index.outline(rel);
        }
    }

    public List<DefinitionCandidate> definitionAt(RepoConfig repo, String rawFile, int line, int column)
            throws IOException {
        if (line <= 0 || column <= 0) {
            throw new IllegalArgumentException("line y column deben ser >= 1");
        }
        Path rel = resolveRepoFile(repo, rawFile);
        RepoNav nav = entryFor(repo);
        synchronized (nav) {
            nav.index.update();
            return nav.index.definitionAt(rel, line, column);
        }
    }

    public SymbolsResult searchSymbols(RepoConfig repo, String query, String kind, int requestedLimit)
            throws IOException {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Falta el parametro 'q'");
        }
        String normKind = (kind == null || kind.isBlank()) ? "all" : kind.trim().toLowerCase(java.util.Locale.ROOT);
        if (!"all".equals(normKind) && !"type".equals(normKind) && !"method".equals(normKind)) {
            throw new IllegalArgumentException("kind invalido (use all, type o method): " + kind);
        }
        int limit = clampLimit(requestedLimit, DEFAULT_LIMIT);
        RepoNav nav = entryFor(repo);
        synchronized (nav) {
            nav.index.update();
            List<TypeSymbol> types = "method".equals(normKind)
                    ? List.of()
                    : capList(nav.index.findType(query), limit);
            List<MethodSymbol> methods = "type".equals(normKind)
                    ? List.of()
                    : capList(nav.index.findMethod(query), limit);
            return new SymbolsResult(types, methods);
        }
    }

    public List<Usage> usages(RepoConfig repo, String name, int requestedLimit) throws IOException {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Falta el parametro 'name'");
        }
        int limit = clampLimit(requestedLimit, 200);
        RepoNav nav = entryFor(repo);
        synchronized (nav) {
            nav.index.update();
            return capList(nav.index.usages(name.trim()), limit);
        }
    }

    public MapaQueryService.NeighborhoodResult mapaNeighborhood(
            RepoConfig repo, String spec, String rawFile, int line) throws IOException {
        RepoNav nav = entryFor(repo);
        synchronized (nav) {
            MapaQueryService.GraphSnapshot graph = graphFor(nav);
            if (spec != null && !spec.isBlank()) {
                return graph.neighborhoodBySpec(spec);
            }
            if (rawFile != null && !rawFile.isBlank() && line > 0) {
                Path rel = resolveRepoFile(repo, rawFile);
                return graph.neighborhoodAt(rel, line);
            }
            throw new IllegalArgumentException("Se requiere 'spec' o bien 'file' y 'line' (>= 1)");
        }
    }

    public MapaQueryService.PathResult mapaPath(RepoConfig repo, String fromSpec, String toSpec)
            throws IOException {
        if (fromSpec == null || fromSpec.isBlank() || toSpec == null || toSpec.isBlank()) {
            throw new IllegalArgumentException("Parametros 'from' y 'to' obligatorios");
        }
        RepoNav nav = entryFor(repo);
        synchronized (nav) {
            return graphFor(nav).shortestPath(fromSpec, toSpec);
        }
    }

    private static MapaQueryService.GraphSnapshot graphFor(RepoNav nav) throws IOException {
        IndexStats stats = nav.index.update();
        if (nav.cachedGraph == null || stats.parsedFiles() > 0 || stats.removedFiles() > 0) {
            nav.cachedGraph = MapaQueryService.GraphSnapshot.build(nav.root, nav.index);
        }
        return nav.cachedGraph;
    }

    private RepoNav entryFor(RepoConfig repo) throws IOException {
        Path realRoot = repo.path().toRealPath();
        return indices.compute(repo.id(), (id, existing) -> {
            if (existing != null && existing.root.equals(realRoot)) {
                return existing;
            }
            return new RepoNav(realRoot, JavaIndex.open(realRoot, repo.javaHome(), config.jdks()));
        });
    }

    private static Path resolveRepoFile(RepoConfig repo, String rawFile) throws IOException {
        Path realRoot = repo.path().toRealPath();
        Path abs = RepoPathGuard.resolveInside(repo.path(), rawFile, false);
        if (!Files.isRegularFile(abs)) {
            throw new NoSuchFileException("Fichero no encontrado: " + rawFile);
        }
        return realRoot.relativize(abs).normalize();
    }

    private static int clampLimit(int requested, int fallback) {
        if (requested <= 0) {
            return fallback;
        }
        return Math.min(requested, MAX_LIMIT);
    }

    private static <T> List<T> capList(List<T> list, int limit) {
        if (list.size() <= limit) {
            return List.copyOf(list);
        }
        return List.copyOf(list.subList(0, limit));
    }

    public static String normalizePath(Path p) {
        return p == null ? "" : p.toString().replace('\\', '/');
    }
}
