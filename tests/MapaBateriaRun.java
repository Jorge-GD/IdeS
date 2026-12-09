import ide.nav.CallEdge;
import ide.nav.FileOutline;
import ide.nav.JavaIndex;
import ide.nav.MethodSymbol;

import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodHandleEntry;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Bateria de calidad del grafo de llamadas de {@code ide mapa}: compara sus aristas (solo {@code src/main})
 * con las de los {@code .class} compilados, con la API {@code java.lang.classfile} del JDK.
 *
 * <pre>java tests/MapaBateria.java &lt;dir-repo&gt; &lt;dir-classes&gt; [--salida &lt;fichero&gt;]</pre>
 *
 * Una arista coincide si coinciden el metodo llamador y el llamado (clase duena, nombre y numero de parametros).
 * Las llamadas dentro de lambdas cuentan para el metodo que las contiene y las de clases anonimas o locales,
 * para el metodo que las declara. Quedan fuera las llamadas al JDK o a librerias (dueno que no esta en el
 * repositorio), los constructores y los inicializadores ({@code <init>}, {@code <clinit>}), los metodos
 * sinteticos y los que no existen en el codigo fuente (registros y enums generados).
 */
public final class MapaBateriaRun {

    private static final int WORST = 30;
    private static final double MIN_PRECISION = 0.90;
    private static final double MIN_RECALL = 0.80;

    /** Un metodo: clase duena (con puntos, sin $), nombre y numero de parametros. */
    private record Method(String owner, String name, int params) {
        @Override
        public String toString() {
            return owner + "." + name + "/" + params;
        }
    }

    private record Edge(Method caller, Method callee) {
        @Override
        public String toString() {
            return caller + " -> " + callee;
        }
    }

    /** Una arista de los .class con la clase por la que se invoco, para explicar los fallos. */
    private record ClassEdge(Edge edge, String invokedOwner) {}

    private record MethodKey(String owner, String name, String desc) {}

    private record ClassInfo(String name, String superName, List<String> interfaces, boolean isInterface,
                             Map<String, MethodFlags> declared, MethodKey enclosing, boolean hasEnclosingClass) {}

    private record MethodFlags(boolean synthetic) {}

    public static void main(String[] args) throws Exception {
        run(Path.of(args[0]).toAbsolutePath().normalize(), Path.of(args[1]).toAbsolutePath().normalize(), Path.of(args[2]));
    }

    // ---------------------------------------------------------------- la bateria

    private static void run(Path repo, Path classesDir, Path output) throws Exception {
        long t0 = System.nanoTime();
        JavaIndex index = JavaIndex.open(repo, path -> path.toString().replace('\\', '/').contains("src/main/"));
        index.update();
        Set<Method> sourceMethods = new HashSet<>();
        for (Path file : index.indexedFiles()) {
            FileOutline outline = index.outline(file);
            for (MethodSymbol m : outline.methods()) {
                if (!m.constructor()) {
                    sourceMethods.add(method(m));
                }
            }
        }

        ClassGraph classGraph = ClassGraph.read(classesDir);
        Map<Edge, Boolean> mapaEdges = new LinkedHashMap<>();
        int constructorCallers = 0;
        int notCompiled = 0;
        for (CallEdge edge : index.calls()) {
            if (edge.caller().constructor()) {
                constructorCallers++;
            } else if (!classGraph.hasClass(edge.caller().ownerQualifiedName()) || !classGraph.hasClass(edge.callee().ownerQualifiedName())) {
                notCompiled++;
            } else {
                mapaEdges.merge(new Edge(method(edge.caller()), method(edge.callee())), edge.certain(), Boolean::logicalOr);
            }
        }
        long mapaMs = (System.nanoTime() - t0) / 1_000_000L;

        Map<Edge, ClassEdge> classEdges = new LinkedHashMap<>();
        int notInSource = 0;
        for (ClassEdge ce : classGraph.edges()) {
            if (sourceMethods.contains(ce.edge().caller()) && sourceMethods.contains(ce.edge().callee())) {
                classEdges.putIfAbsent(ce.edge(), ce);
            } else {
                notInSource++;
            }
        }
        Set<Edge> expanded = classGraph.expandInterfaceCalls(classEdges.keySet(), sourceMethods);

        Set<Edge> mapaAll = mapaEdges.keySet();
        Set<Edge> mapaFirm = new LinkedHashSet<>();
        mapaEdges.forEach((edge, certain) -> {
            if (certain) {
                mapaFirm.add(edge);
            }
        });
        Set<Edge> classSet = classEdges.keySet();

        Metrics all = new Metrics(count(mapaAll, expanded), mapaAll.size(), count(classSet, mapaAll), classSet.size());
        Metrics firm = new Metrics(count(mapaFirm, classSet), mapaFirm.size(), count(classSet, mapaFirm), classSet.size());

        StringBuilder report = new StringBuilder();
        report.append("Bateria de calidad del grafo de llamadas\n");
        report.append("Repositorio: ").append(repo).append('\n');
        report.append("Clases: ").append(classesDir).append(" (").append(classGraph.classCount()).append(" clases leidas)\n\n");
        report.append(String.format("Aristas de ide mapa (src/main): %d (%d seguras, %d dudosas); fuera %d de constructores y %d con una clase sin .class (otro conjunto de fuentes, p. ej. src/main/java11)%n",
                mapaAll.size(), mapaFirm.size(), mapaAll.size() - mapaFirm.size(), constructorCallers, notCompiled));
        report.append(String.format("Aristas de los .class: %d comparables; %d fuera por no existir en el codigo fuente (registros, enums, sinteticos)%n%n",
                classSet.size(), notInSource));
        report.append("                         precision   exhaustividad\n");
        report.append(String.format("Todas las aristas      %9.1f %%   %9.1f %%   (%d/%d, %d/%d)%n",
                100 * all.precision(), 100 * all.recall(), all.truePositives, all.emitted, all.found, all.expected));
        report.append(String.format("Solo las seguras       %9.1f %%   %9.1f %%   (%d/%d, %d/%d)%n%n",
                100 * firm.precision(), 100 * firm.recall(), firm.truePositives, firm.emitted, firm.found, firm.expected));
        boolean passes = all.precision() >= MIN_PRECISION && all.recall() >= MIN_RECALL;
        report.append(String.format("Umbral del contrato (todas las aristas): precision >= %.0f %% y exhaustividad >= %.0f %%: %s%n",
                100 * MIN_PRECISION, 100 * MIN_RECALL, passes ? "SE CUMPLE" : "NO SE CUMPLE"));
        report.append(String.format("Tiempo de ide mapa (indice y grafo completos): %d ms%n%n", mapaMs));

        appendWorst(report, "Aristas que ide mapa NO da y estan en los .class (peores)",
                missing(classEdges, mapaAll, mapaEdges), WORST);
        appendWorst(report, "Aristas que ide mapa da y NO estan en los .class (peores)",
                spurious(mapaAll, mapaEdges, expanded, classSet), WORST);

        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.writeString(output, report.toString());
        System.out.print(report.substring(0, report.indexOf("Aristas que ide mapa NO da")));
        System.out.println("Detalle (peores " + WORST + " de cada lado): " + output);
    }

    private static Method method(MethodSymbol m) {
        return new Method(m.ownerQualifiedName(), m.name(), m.parameterCount());
    }

    private static int count(Set<Edge> subset, Set<Edge> reference) {
        int n = 0;
        for (Edge e : subset) {
            if (reference.contains(e)) {
                n++;
            }
        }
        return n;
    }

    /** precision = verdaderos/emitidas; exhaustividad = encontradas/esperadas. */
    private record Metrics(int truePositives, int emitted, int found, int expected) {
        double precision() {
            return emitted == 0 ? 0 : (double) truePositives / emitted;
        }

        double recall() {
            return expected == 0 ? 0 : (double) found / expected;
        }
    }

    // ---------------------------------------------------------------- los peores fallos

    private record Failure(Method callee, String reason, List<String> examples, int count) {}

    private static List<Failure> missing(Map<Edge, ClassEdge> classEdges, Set<Edge> mapaAll, Map<Edge, Boolean> mapaEdges) {
        Map<String, List<Edge>> mapaByCaller = new HashMap<>();
        for (Edge e : mapaAll) {
            mapaByCaller.computeIfAbsent(e.caller().toString(), k -> new ArrayList<>()).add(e);
        }
        Map<String, List<String>> reasons = new LinkedHashMap<>();
        Map<String, Method> callees = new HashMap<>();
        for (ClassEdge ce : classEdges.values()) {
            if (mapaAll.contains(ce.edge())) {
                continue;
            }
            Edge edge = ce.edge();
            String reason;
            List<Edge> sameCaller = mapaByCaller.getOrDefault(edge.caller().toString(), List.of());
            Edge sameName = sameCaller.stream()
                    .filter(e -> e.callee().name().equals(edge.callee().name()) && e.callee().params() == edge.callee().params())
                    .findFirst().orElse(null);
            if (sameName != null) {
                reason = "dueno equivocado: ide mapa dio " + sameName.callee().owner();
            } else if (!ce.invokedOwner().equals(edge.callee().owner())) {
                reason = "metodo heredado (el receptor es " + ce.invokedOwner() + ")";
            } else if (sameCaller.isEmpty()) {
                reason = "ide mapa no saca ninguna llamada de este llamador";
            } else {
                reason = "llamada no resuelta (receptor de tipo desconocido o de un tipo generico)";
            }
            String key = edge.callee() + " | " + reason;
            reasons.computeIfAbsent(key, k -> new ArrayList<>()).add(edge.caller().toString());
            callees.put(key, edge.callee());
        }
        return failures(reasons, callees);
    }

    private static List<Failure> spurious(Set<Edge> mapaAll, Map<Edge, Boolean> mapaEdges, Set<Edge> expanded, Set<Edge> classSet) {
        Map<String, List<Edge>> classByCaller = new HashMap<>();
        for (Edge e : classSet) {
            classByCaller.computeIfAbsent(e.caller().toString(), k -> new ArrayList<>()).add(e);
        }
        Map<String, List<String>> reasons = new LinkedHashMap<>();
        Map<String, Method> callees = new HashMap<>();
        for (Edge edge : mapaAll) {
            if (expanded.contains(edge)) {
                continue;
            }
            String firmness = mapaEdges.get(edge) ? "segura" : "dudosa";
            Edge sameName = classByCaller.getOrDefault(edge.caller().toString(), List.of()).stream()
                    .filter(e -> e.callee().name().equals(edge.callee().name()) && e.callee().params() == edge.callee().params())
                    .findFirst().orElse(null);
            String reason = sameName != null
                    ? "dueno equivocado (" + firmness + "): el .class llama a " + sameName.callee().owner()
                    : "el llamador no llama a nada con ese nombre (" + firmness + ")";
            String key = edge.callee() + " | " + reason;
            reasons.computeIfAbsent(key, k -> new ArrayList<>()).add(edge.caller().toString());
            callees.put(key, edge.callee());
        }
        return failures(reasons, callees);
    }

    private static List<Failure> failures(Map<String, List<String>> reasons, Map<String, Method> callees) {
        List<Failure> failures = new ArrayList<>();
        reasons.forEach((key, callers) -> {
            String reason = key.substring(key.indexOf(" | ") + 3);
            failures.add(new Failure(callees.get(key), reason, callers.stream().limit(3).toList(), callers.size()));
        });
        failures.sort(Comparator.comparingInt(Failure::count).reversed().thenComparing(f -> f.callee().toString()));
        return failures;
    }

    private static void appendWorst(StringBuilder report, String title, List<Failure> failures, int limit) {
        int total = failures.stream().mapToInt(Failure::count).sum();
        report.append(title).append(": ").append(total).append(" aristas en ").append(failures.size()).append(" grupos\n");
        Map<String, Integer> byReason = new LinkedHashMap<>();
        for (Failure f : failures) {
            byReason.merge(f.reason().replaceAll("\\(es [^)]*\\)|: ide mapa dio .*|: el \\.class llama a .*", "").trim(), f.count(), Integer::sum);
        }
        report.append("  Causas:\n");
        byReason.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> report.append(String.format("    %6d  %s%n", e.getValue(), e.getKey())));
        report.append("  Los ").append(Math.min(limit, failures.size())).append(" grupos con mas aristas (llamado | motivo | n | ejemplos de llamador):\n");
        for (Failure f : failures.subList(0, Math.min(limit, failures.size()))) {
            report.append(String.format("    %s | %s | %d | %s%n", f.callee(), f.reason(), f.count(), String.join("; ", f.examples())));
        }
        report.append('\n');
    }

    // ---------------------------------------------------------------- los .class

    /** El grafo de llamadas que sale del bytecode: aristas entre metodos del repositorio. */
    private static final class ClassGraph {

        private final Map<String, ClassInfo> classes = new HashMap<>();
        /** Llamadas crudas: (llamador, llamado tal como se invoca). */
        private final List<RawCall> rawCalls = new ArrayList<>();
        /** Metodo sintetico de una lambda: el metodo que la contiene. */
        private final Map<MethodKey, MethodKey> lambdaContainer = new HashMap<>();
        /**
         * Con destino Java 8, un metodo privado al que llama una clase anidada pasa por un acceso sintetico
         * ({@code access$000}): la llamada real es la que hace ese acceso.
         */
        private final Map<MethodKey, List<MethodKey>> accessorTargets = new HashMap<>();
        /** Nombres de las clases compiladas tal como se escriben en el codigo fuente (con puntos). */
        private final Set<String> compiledNames = new HashSet<>();

        private record RawCall(MethodKey caller, MethodKey callee) {}

        static ClassGraph read(Path classesDir) throws IOException {
            ClassGraph graph = new ClassGraph();
            List<Path> files;
            try (Stream<Path> walk = Files.walk(classesDir)) {
                files = walk.filter(p -> p.toString().endsWith(".class")
                        && !p.toString().contains("META-INF") && !p.getFileName().toString().equals("module-info.class"))
                        .sorted().toList();
            }
            for (Path file : files) {
                graph.read(ClassFile.of().parse(Files.readAllBytes(file)));
            }
            return graph;
        }

        int classCount() {
            return classes.size();
        }

        boolean hasClass(String sourceName) {
            return compiledNames.contains(sourceName);
        }

        private void read(ClassModel model) {
            String name = model.thisClass().asInternalName();
            Map<String, MethodFlags> declared = new HashMap<>();
            MethodKey enclosing = null;
            boolean hasEnclosingClass = false;
            var enclosingAttr = model.findAttribute(Attributes.enclosingMethod());
            if (enclosingAttr.isPresent()) {
                hasEnclosingClass = true;
                var attr = enclosingAttr.get();
                enclosing = attr.enclosingMethod()
                        .map(nt -> new MethodKey(attr.enclosingClass().asInternalName(), nt.name().stringValue(), nt.type().stringValue()))
                        .orElse(null);
            }
            for (MethodModel m : model.methods()) {
                boolean synthetic = m.flags().has(AccessFlag.SYNTHETIC) || m.flags().has(AccessFlag.BRIDGE);
                declared.put(m.methodName().stringValue() + m.methodType().stringValue(), new MethodFlags(synthetic));
                m.code().ifPresent(code -> scan(name, m, code));
            }
            compiledNames.add(source(name));
            classes.put(name, new ClassInfo(name,
                    model.superclass().map(c -> c.asInternalName()).orElse(null),
                    model.interfaces().stream().map(c -> c.asInternalName()).toList(),
                    model.flags().has(AccessFlag.INTERFACE), declared, enclosing, hasEnclosingClass));
        }

        private void scan(String owner, MethodModel method, java.lang.classfile.CodeModel code) {
            MethodKey caller = new MethodKey(owner, method.methodName().stringValue(), method.methodType().stringValue());
            boolean accessor = caller.name().startsWith("access$");
            if (method.flags().has(AccessFlag.SYNTHETIC) && !caller.name().startsWith("lambda$") && !accessor
                    || method.flags().has(AccessFlag.BRIDGE)) {
                return;
            }
            for (CodeElement element : code) {
                if (element instanceof InvokeInstruction inv) {
                    MethodKey target = new MethodKey(inv.owner().asInternalName(), inv.name().stringValue(), inv.type().stringValue());
                    if (accessor) {
                        accessorTargets.computeIfAbsent(caller, k -> new ArrayList<>()).add(target);
                    } else {
                        rawCalls.add(new RawCall(caller, target));
                    }
                } else if (element instanceof InvokeDynamicInstruction indy) {
                    for (var arg : indy.invokedynamic().bootstrap().arguments()) {
                        if (arg instanceof MethodHandleEntry handle && isInvoke(handle.kind())) {
                            MemberRefEntry ref = handle.reference();
                            MethodKey target = new MethodKey(ref.owner().asInternalName(),
                                    ref.name().stringValue(), ref.type().stringValue());
                            if (target.owner().equals(owner) && target.name().startsWith("lambda$")) {
                                lambdaContainer.put(target, caller);
                            } else {
                                rawCalls.add(new RawCall(caller, target));
                            }
                        }
                    }
                }
            }
        }

        /** REF_invokeVirtual (5), REF_invokeStatic (6), REF_invokeSpecial (7) y REF_invokeInterface (9). */
        private static boolean isInvoke(int kind) {
            return kind == 5 || kind == 6 || kind == 7 || kind == 9;
        }

        List<ClassEdge> edges() {
            List<ClassEdge> edges = new ArrayList<>();
            for (RawCall call : rawCalls) {
                MethodKey caller = attribute(call.caller());
                for (MethodKey invoked : accessorTargets.getOrDefault(call.callee(), List.of(call.callee()))) {
                    MethodKey declaring = declaringMethod(invoked);
                    if (caller == null || declaring == null || isInitializer(caller.name()) || isInitializer(declaring.name())) {
                        continue;
                    }
                    edges.add(new ClassEdge(new Edge(method(caller), method(declaring)), source(invoked.owner())));
                }
            }
            return edges;
        }

        private static boolean isInitializer(String name) {
            return name.equals("<init>") || name.equals("<clinit>");
        }

        /** El metodo del codigo fuente al que cuenta una llamada: lambdas y clases anonimas o locales se pliegan en su contenedor. */
        private MethodKey attribute(MethodKey caller) {
            MethodKey current = caller;
            for (int guard = 0; guard < 64; guard++) {
                MethodKey container = lambdaContainer.get(current);
                if (container != null) {
                    current = container;
                    continue;
                }
                ClassInfo info = classes.get(current.owner());
                if (info != null && info.hasEnclosingClass()) {
                    if (info.enclosing() == null) {
                        return null;
                    }
                    current = info.enclosing();
                    continue;
                }
                return current;
            }
            return null;
        }

        /** El metodo que realmente se llama: el que declara la clase del receptor o, si no, un supertipo. */
        private MethodKey declaringMethod(MethodKey invoked) {
            String key = invoked.name() + invoked.desc();
            Set<String> visited = new HashSet<>();
            List<String> queue = new ArrayList<>(List.of(invoked.owner()));
            for (int i = 0; i < queue.size(); i++) {
                String name = queue.get(i);
                ClassInfo info = classes.get(name);
                if (info == null || !visited.add(name)) {
                    continue;
                }
                MethodFlags flags = info.declared().get(key);
                if (flags != null && !flags.synthetic()) {
                    return new MethodKey(name, invoked.name(), invoked.desc());
                }
                if (info.superName() != null) {
                    queue.add(info.superName());
                }
                queue.addAll(info.interfaces());
            }
            return null;
        }

        private static String source(String internalName) {
            return internalName.replace('/', '.').replace('$', '.');
        }

        private static Method method(MethodKey key) {
            return new Method(source(key.owner()), key.name(), MethodTypeDesc.ofDescriptor(key.desc()).parameterCount());
        }

        /**
         * Una llamada a un metodo de interfaz puede acabar en cualquier clase que la implemente: las aristas
         * que {@code ide mapa} marca con «?» y que el bytecode solo da hacia la interfaz.
         */
        Set<Edge> expandInterfaceCalls(Set<Edge> edges, Set<Method> sourceMethods) {
            Map<String, List<String>> implementors = new HashMap<>();
            for (ClassInfo info : classes.values()) {
                for (String ancestor : ancestors(info.name())) {
                    implementors.computeIfAbsent(source(ancestor), k -> new ArrayList<>()).add(source(info.name()));
                }
            }
            Set<String> interfaces = new HashSet<>();
            classes.values().stream().filter(ClassInfo::isInterface).forEach(i -> interfaces.add(source(i.name())));
            Set<Edge> expanded = new LinkedHashSet<>(edges);
            for (Edge edge : edges) {
                if (!interfaces.contains(edge.callee().owner())) {
                    continue;
                }
                for (String subtype : implementors.getOrDefault(edge.callee().owner(), List.of())) {
                    Method override = new Method(subtype, edge.callee().name(), edge.callee().params());
                    if (sourceMethods.contains(override)) {
                        expanded.add(new Edge(edge.caller(), override));
                    }
                }
            }
            return expanded;
        }

        private Set<String> ancestors(String name) {
            Set<String> found = new LinkedHashSet<>();
            List<String> queue = new ArrayList<>();
            ClassInfo start = classes.get(name);
            if (start == null) {
                return found;
            }
            queue.add(start.superName());
            queue.addAll(start.interfaces());
            for (int i = 0; i < queue.size(); i++) {
                String current = queue.get(i);
                ClassInfo info = classes.get(current);
                if (current == null || info == null || !found.add(current)) {
                    continue;
                }
                queue.add(info.superName());
                queue.addAll(info.interfaces());
            }
            return found;
        }
    }
}
