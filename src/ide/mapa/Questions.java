package ide.mapa;

import ide.nav.MethodSymbol;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Las preguntas de {@code ide mapa} sobre el grafo de llamadas: llamadores, llamados, camino e impacto.
 */
final class Questions {

    static final int MAX_PATH_HOPS = 6;
    static final int IMPACT_HOPS = 2;

    private final Symbols symbols;
    private final CallGraph graph;
    private final boolean detailed;

    Questions(Symbols symbols, CallGraph graph, boolean detailed) {
        this.symbols = symbols;
        this.graph = graph;
        this.detailed = detailed;
    }

    Answer callers(String spec) {
        return Answer.ofLines(lines(graph.callers(require(spec))));
    }

    Answer callees(String spec) {
        return Answer.ofLines(lines(graph.callees(require(spec))));
    }

    Answer path(String fromSpec, String toSpec) {
        List<CallGraph.Hit> path = graph.path(require(fromSpec), require(toSpec), MAX_PATH_HOPS);
        if (path.isEmpty()) {
            return Answer.message("No hay camino de " + fromSpec + " a " + toSpec + " en " + MAX_PATH_HOPS + " saltos o menos.");
        }
        return Answer.ofLines(lines(path));
    }

    /** {@code target} es un fichero (ruta relativa al directorio) o un {@code Clase.metodo}. */
    Answer impact(String target) {
        Path file = Path.of(target);
        boolean isFile = target.endsWith(".java");
        List<MethodSymbol> seeds = isFile ? symbols.methodsIn(file) : require(target);
        if (seeds.isEmpty()) {
            throw new MapaError("No encuentro métodos en " + target + " (busco en la ruta relativa al directorio).");
        }
        CallGraph.Impact impact = graph.impact(seeds, IMPACT_HOPS, isFile ? Set.of(file) : Set.of());
        List<String> lines = new ArrayList<>(lines(impact.callers()));
        for (CallGraph.TestHit test : impact.tests()) {
            lines.add("[test] " + symbols.ownerLabel(test.type().qualifiedName()) + " "
                    + Symbols.path(test.type().file()) + ":" + test.type().line() + mark(test.certain()));
        }
        return Answer.ofLines(lines);
    }

    private List<MethodSymbol> require(String spec) {
        List<MethodSymbol> found = symbols.find(spec).stream()
                .filter(m -> !CallGraph.isTest(m.file()))
                .toList();
        if (found.isEmpty()) {
            throw new MapaError("No encuentro el método «" + spec + "». Usa el formato Clase.metodo (por ejemplo Printer.print).");
        }
        return found;
    }

    private List<String> lines(List<CallGraph.Hit> hits) {
        return hits.stream().map(this::line).toList();
    }

    private String line(CallGraph.Hit hit) {
        MethodSymbol m = hit.method();
        String line = symbols.label(m) + " " + Symbols.location(m) + mark(hit.certain());
        return detailed ? line + " | " + m.signature() : line;
    }

    private static String mark(boolean certain) {
        return certain ? "" : " ?";
    }
}
