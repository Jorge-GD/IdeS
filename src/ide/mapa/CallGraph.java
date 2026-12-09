package ide.mapa;

import ide.nav.CallEdge;
import ide.nav.MethodSymbol;
import ide.nav.TypeSymbol;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Grafo de llamadas entre metodos y sus consultas: llamadores, llamados, camino e impacto.
 */
final class CallGraph {

    /** Un metodo del resultado y si se llega a el sin ninguna arista dudosa. */
    record Hit(MethodSymbol method, boolean certain) {}

    /** Una clase de {@code src/test} que usa algun metodo afectado. */
    record TestHit(TypeSymbol type, boolean certain) {}

    record Impact(List<Hit> callers, List<TestHit> tests) {}

    private static final Comparator<Hit> FIRM_FIRST = Comparator
            .comparing((Hit h) -> !h.certain())
            .thenComparing(Hit::method, Symbols.BY_LOCATION);

    private final Symbols symbols;
    private final Map<MethodSymbol, List<CallEdge>> outgoing = new HashMap<>();
    private final Map<MethodSymbol, List<CallEdge>> incoming = new HashMap<>();

    CallGraph(Symbols symbols, List<CallEdge> edges) {
        this.symbols = symbols;
        for (CallEdge edge : edges) {
            outgoing.computeIfAbsent(edge.caller(), k -> new ArrayList<>()).add(edge);
            incoming.computeIfAbsent(edge.callee(), k -> new ArrayList<>()).add(edge);
        }
        outgoing.values().forEach(list -> list.sort(Comparator.comparing(CallEdge::callee, Symbols.BY_LOCATION)));
        incoming.values().forEach(list -> list.sort(Comparator.comparing(CallEdge::caller, Symbols.BY_LOCATION)));
    }

    static boolean isTest(Path file) {
        String path = Symbols.path(file);
        return path.startsWith("src/test/") || path.contains("/src/test/");
    }

    /** Metodos que llaman a alguno de los destinos. */
    List<Hit> callers(Collection<MethodSymbol> targets) {
        Map<MethodSymbol, Boolean> found = new LinkedHashMap<>();
        for (MethodSymbol target : targets) {
            for (CallEdge edge : incoming.getOrDefault(target, List.of())) {
                found.merge(edge.caller(), edge.certain(), Boolean::logicalOr);
            }
        }
        return sorted(found);
    }

    /** Metodos a los que llama alguno de los origenes. */
    List<Hit> callees(Collection<MethodSymbol> sources) {
        Map<MethodSymbol, Boolean> found = new LinkedHashMap<>();
        for (MethodSymbol source : sources) {
            for (CallEdge edge : outgoing.getOrDefault(source, List.of())) {
                found.merge(edge.callee(), edge.certain(), Boolean::logicalOr);
            }
        }
        return sorted(found);
    }

    /**
     * La cadena de llamadas mas corta de algun origen a algun destino, de 6 saltos como mucho. Usa solo
     * aristas seguras; si no hay camino con ellas, prueba con las dudosas y marca los metodos a los que llegan.
     */
    List<Hit> path(Collection<MethodSymbol> from, Collection<MethodSymbol> to, int maxHops) {
        List<Hit> firm = shortest(from, to, maxHops, true);
        return firm.isEmpty() ? shortest(from, to, maxHops, false) : firm;
    }

    private List<Hit> shortest(Collection<MethodSymbol> from, Collection<MethodSymbol> to, int maxHops, boolean onlyCertain) {
        Map<MethodSymbol, CallEdge> via = new HashMap<>();
        Set<MethodSymbol> seen = new HashSet<>();
        Deque<MethodSymbol> frontier = new ArrayDeque<>();
        for (MethodSymbol source : from.stream().sorted(Symbols.BY_LOCATION).toList()) {
            seen.add(source);
            frontier.add(source);
        }
        for (int hop = 0; hop <= maxHops && !frontier.isEmpty(); hop++) {
            Deque<MethodSymbol> next = new ArrayDeque<>();
            for (MethodSymbol current : frontier) {
                if (to.contains(current)) {
                    return rebuild(current, via);
                }
                for (CallEdge edge : outgoing.getOrDefault(current, List.of())) {
                    if ((!onlyCertain || edge.certain()) && seen.add(edge.callee())) {
                        via.put(edge.callee(), edge);
                        next.add(edge.callee());
                    }
                }
            }
            frontier = next;
        }
        return List.of();
    }

    private static List<Hit> rebuild(MethodSymbol end, Map<MethodSymbol, CallEdge> via) {
        List<Hit> reversed = new ArrayList<>();
        MethodSymbol current = end;
        while (current != null) {
            CallEdge edge = via.get(current);
            reversed.add(new Hit(current, edge == null || edge.certain()));
            current = edge == null ? null : edge.caller();
        }
        List<Hit> path = new ArrayList<>(reversed.size());
        for (int i = reversed.size() - 1; i >= 0; i--) {
            path.add(reversed.get(i));
        }
        return path;
    }

    /**
     * Los llamadores de las semillas hasta {@code hops} saltos, sin pasar por metodos de test, y las clases de
     * test que llaman a las semillas o a esos llamadores. {@code ownFiles} se excluyen de los llamadores.
     */
    Impact impact(Collection<MethodSymbol> seeds, int hops, Set<Path> ownFiles) {
        Map<MethodSymbol, Integer> all = reach(seeds, hops, false);
        Map<MethodSymbol, Integer> firm = reach(seeds, hops, true);

        List<MethodSymbol> callers = new ArrayList<>(all.keySet());
        callers.removeAll(seeds);
        callers.removeIf(m -> ownFiles.contains(m.file()));
        callers.sort(Comparator.comparing((MethodSymbol m) -> all.get(m))
                .thenComparing(m -> !firm.containsKey(m))
                .thenComparing(Symbols.BY_LOCATION));
        List<Hit> callerHits = callers.stream().map(m -> new Hit(m, firm.containsKey(m))).toList();

        Map<TypeSymbol, Boolean> tests = new LinkedHashMap<>();
        List<MethodSymbol> testMethods = new ArrayList<>(outgoing.keySet());
        testMethods.removeIf(m -> !isTest(m.file()));
        testMethods.sort(Symbols.BY_LOCATION);
        for (MethodSymbol testMethod : testMethods) {
            TypeSymbol type = symbols.typeOf(testMethod);
            for (CallEdge edge : outgoing.get(testMethod)) {
                if (type != null && all.containsKey(edge.callee())) {
                    tests.merge(type, edge.certain() && firm.containsKey(edge.callee()), Boolean::logicalOr);
                }
            }
        }
        List<TestHit> testHits = tests.entrySet().stream()
                .map(e -> new TestHit(e.getKey(), e.getValue()))
                .sorted(Comparator.comparing((TestHit t) -> Symbols.path(t.type().file())).thenComparingInt(t -> t.type().line()))
                .toList();
        return new Impact(callerHits, testHits);
    }

    private Map<MethodSymbol, Integer> reach(Collection<MethodSymbol> seeds, int hops, boolean onlyCertain) {
        Map<MethodSymbol, Integer> distance = new LinkedHashMap<>();
        Deque<MethodSymbol> frontier = new ArrayDeque<>();
        for (MethodSymbol seed : seeds) {
            distance.put(seed, 0);
            frontier.add(seed);
        }
        for (int hop = 1; hop <= hops && !frontier.isEmpty(); hop++) {
            Deque<MethodSymbol> next = new ArrayDeque<>();
            for (MethodSymbol current : frontier) {
                for (CallEdge edge : incoming.getOrDefault(current, List.of())) {
                    MethodSymbol caller = edge.caller();
                    if ((!onlyCertain || edge.certain()) && !isTest(caller.file()) && !distance.containsKey(caller)) {
                        distance.put(caller, hop);
                        next.add(caller);
                    }
                }
            }
            frontier = next;
        }
        return distance;
    }

    private static List<Hit> sorted(Map<MethodSymbol, Boolean> found) {
        return found.entrySet().stream()
                .map(e -> new Hit(e.getKey(), e.getValue()))
                .sorted(FIRM_FIRST)
                .toList();
    }
}
