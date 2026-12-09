package ide.mapa;

import ide.nav.JavaIndex;
import ide.nav.MethodSymbol;
import ide.nav.TypeSymbol;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Servicio de consultas sobre el grafo de llamadas de {@code ide.mapa}
 * para exponer llamadores, llamados, camino e impacto al servidor HTTP.
 */
public final class MapaQueryService {

    public record MethodRef(
            String label,
            String owner,
            String name,
            String path,
            int line,
            boolean certain) {}

    public record TestRef(
            String name,
            String qualifiedName,
            String path,
            int line,
            boolean certain) {}

    public record NeighborhoodResult(
            boolean found,
            String spec,
            List<MethodRef> seeds,
            List<MethodRef> callers,
            List<MethodRef> callees,
            List<MethodRef> impactCallers,
            List<TestRef> tests) {}

    public record PathResult(
            boolean found,
            String fromSpec,
            String toSpec,
            List<MethodRef> steps) {}

    public static final class GraphSnapshot {
        private final Path repoRoot;
        private final Symbols symbols;
        private final CallGraph graph;

        private GraphSnapshot(Path repoRoot, Symbols symbols, CallGraph graph) {
            this.repoRoot = repoRoot.toAbsolutePath().normalize();
            this.symbols = symbols;
            this.graph = graph;
        }

        public static GraphSnapshot build(Path repoRoot, JavaIndex index) throws IOException {
            Symbols symbols = new Symbols(index);
            CallGraph graph = new CallGraph(symbols, index.calls());
            return new GraphSnapshot(repoRoot, symbols, graph);
        }

        public NeighborhoodResult neighborhoodBySpec(String spec) {
            if (spec == null || spec.isBlank()) {
                return new NeighborhoodResult(false, "", List.of(), List.of(), List.of(), List.of(), List.of());
            }
            List<MethodSymbol> seeds = symbols.find(spec.trim());
            if (seeds.isEmpty()) {
                return new NeighborhoodResult(false, spec.trim(), List.of(), List.of(), List.of(), List.of(), List.of());
            }
            return buildNeighborhood(spec.trim(), seeds);
        }

        public NeighborhoodResult neighborhoodAt(Path file, int line) {
            Path norm = file.normalize();
            Path rel = (norm.isAbsolute() && norm.startsWith(repoRoot)) ? repoRoot.relativize(norm) : norm;
            List<MethodSymbol> inFile = symbols.methodsIn(rel);
            if (inFile.isEmpty()) {
                return new NeighborhoodResult(false, "", List.of(), List.of(), List.of(), List.of(), List.of());
            }
            MethodSymbol best = inFile.stream()
                    .filter(m -> line >= m.startLine() && line <= m.endLine())
                    .min(Comparator.comparingInt(m -> m.endLine() - m.startLine()))
                    .orElse(null);
            if (best == null) {
                best = inFile.stream()
                        .min(Comparator.comparingInt(m -> Math.abs(m.startLine() - line)))
                        .orElse(null);
            }
            if (best == null) {
                return new NeighborhoodResult(false, "", List.of(), List.of(), List.of(), List.of(), List.of());
            }
            return buildNeighborhood(symbols.label(best), List.of(best));
        }

        public PathResult shortestPath(String fromSpec, String toSpec) {
            if (fromSpec == null || fromSpec.isBlank() || toSpec == null || toSpec.isBlank()) {
                return new PathResult(false, "", "", List.of());
            }
            List<MethodSymbol> from = symbols.find(fromSpec.trim());
            List<MethodSymbol> to = symbols.find(toSpec.trim());
            if (from.isEmpty() || to.isEmpty()) {
                return new PathResult(false, fromSpec.trim(), toSpec.trim(), List.of());
            }
            List<CallGraph.Hit> hits = graph.path(from, to, Questions.MAX_PATH_HOPS);
            List<MethodRef> steps = new ArrayList<>(hits.size());
            for (CallGraph.Hit hit : hits) {
                steps.add(toMethodRef(hit.method(), hit.certain()));
            }
            return new PathResult(!steps.isEmpty(), fromSpec.trim(), toSpec.trim(), List.copyOf(steps));
        }

        private NeighborhoodResult buildNeighborhood(String spec, List<MethodSymbol> seeds) {
            List<MethodRef> seedRefs = new ArrayList<>(seeds.size());
            for (MethodSymbol seed : seeds) {
                seedRefs.add(toMethodRef(seed, true));
            }
            List<MethodRef> callers = toMethodRefs(graph.callers(seeds));
            List<MethodRef> callees = toMethodRefs(graph.callees(seeds));
            Set<Path> ownFiles = Set.of();
            CallGraph.Impact impact = graph.impact(seeds, Questions.IMPACT_HOPS, ownFiles);
            List<MethodRef> impactCallers = toMethodRefs(impact.callers());
            List<TestRef> tests = new ArrayList<>(impact.tests().size());
            for (CallGraph.TestHit t : impact.tests()) {
                TypeSymbol type = t.type();
                tests.add(new TestRef(
                        type.simpleName(),
                        type.qualifiedName(),
                        relPath(type.file()),
                        type.line(),
                        t.certain()));
            }
            return new NeighborhoodResult(
                    true,
                    spec,
                    List.copyOf(seedRefs),
                    callers,
                    callees,
                    impactCallers,
                    List.copyOf(tests));
        }

        private List<MethodRef> toMethodRefs(List<CallGraph.Hit> hits) {
            List<MethodRef> out = new ArrayList<>(hits.size());
            for (CallGraph.Hit hit : hits) {
                out.add(toMethodRef(hit.method(), hit.certain()));
            }
            return List.copyOf(out);
        }

        private MethodRef toMethodRef(MethodSymbol m, boolean certain) {
            return new MethodRef(
                    symbols.label(m),
                    m.ownerSimpleName(),
                    m.name(),
                    relPath(m.file()),
                    m.startLine(),
                    certain);
        }

        private String relPath(Path file) {
            Path norm = file.normalize();
            if (norm.isAbsolute() && norm.startsWith(repoRoot)) {
                return repoRoot.relativize(norm).toString().replace('\\', '/');
            }
            return Symbols.path(norm);
        }
    }
}
