package ide.nav;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Recorre las invocaciones y referencias a metodo de los ficheros y las resuelve con {@link DefinitionResolver}.
 * Una llamada dentro de una lambda o de una clase anonima cuenta para el metodo del repositorio que la contiene.
 * Las llamadas fuera de un metodo (inicializadores de campo) no tienen llamador y se omiten.
 */
final class CallScanner {

    private record EdgeKey(MethodSymbol caller, MethodSymbol callee) {}

    private final Path repoRoot;
    private final SymbolStore store;
    private final JavaSourceParser parser;
    private final DefinitionResolver resolver;
    private Map<String, List<TypeSymbol>> subtypesByAncestor;

    CallScanner(Path repoRoot, SymbolStore store, JavaSourceParser parser, DefinitionResolver resolver) {
        this.repoRoot = repoRoot;
        this.store = store;
        this.parser = parser;
        this.resolver = resolver;
    }

    List<CallEdge> scan(Collection<Path> relFiles) throws IOException {
        Map<EdgeKey, CallEdge> edges = new LinkedHashMap<>();
        for (Path rel : relFiles) {
            FileSymbols fs = store.fileSymbols(rel);
            if (fs != null) {
                scanFile(rel, fs, edges);
            }
        }
        return List.copyOf(edges.values());
    }

    private void scanFile(Path rel, FileSymbols fs, Map<EdgeKey, CallEdge> edges) throws IOException {
        JavaSourceParser.ParsedFile parsed = parser.parseSingle(repoRoot.resolve(rel));
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree node, Void p) {
                addCall(parsed, fs, getCurrentPath(), edges);
                return super.visitMethodInvocation(node, p);
            }

            @Override
            public Void visitMemberReference(MemberReferenceTree node, Void p) {
                if (!"new".equals(node.getName().toString())) {
                    addCall(parsed, fs, getCurrentPath(), edges);
                }
                return super.visitMemberReference(node, p);
            }
        }.scan(parsed.unit(), null);
    }

    private void addCall(JavaSourceParser.ParsedFile parsed, FileSymbols fs, TreePath path, Map<EdgeKey, CallEdge> edges) {
        MethodSymbol caller = enclosingMethod(parsed, fs, path);
        if (caller == null) {
            return;
        }
        DefinitionResolver.CallTargets targets = resolver.resolveCall(parsed, fs, path, isInLocalClass(path));
        for (MethodSymbol callee : targets.methods()) {
            put(edges, new CallEdge(caller, callee, targets.certain()));
            for (MethodSymbol overrider : overridersOf(callee)) {
                put(edges, new CallEdge(caller, overrider, false));
            }
        }
    }

    private static void put(Map<EdgeKey, CallEdge> edges, CallEdge edge) {
        edges.merge(new EdgeKey(edge.caller(), edge.callee()), edge,
                (a, b) -> a.certain() ? a : b);
    }

    /** Metodo del indice que contiene la llamada, saltando los metodos de clases anonimas o locales. */
    private MethodSymbol enclosingMethod(JavaSourceParser.ParsedFile parsed, FileSymbols fs, TreePath path) {
        for (TreePath cur = path; cur != null; cur = cur.getParentPath()) {
            if (!(cur.getLeaf() instanceof MethodTree method)) {
                continue;
            }
            TreePath classPath = cur.getParentPath();
            if (classPath == null || !isMemberLevelClass(classPath)) {
                continue;
            }
            String owner = qualifiedNameOf(classPath, fs.packageName());
            long start = parsed.positions().getStartPosition(parsed.unit(), method);
            int line = JavaSourceParser.lineAt(parsed.lineStarts(), start);
            for (MethodSymbol candidate : store.methodsByOwner(owner)) {
                if (candidate.startLine() == line && !candidate.constructor()) {
                    return candidate;
                }
            }
            return null;
        }
        return null;
    }

    private static boolean isInLocalClass(TreePath path) {
        for (TreePath cur = path; cur != null; cur = cur.getParentPath()) {
            if (cur.getLeaf() instanceof MethodTree) {
                TreePath classPath = cur.getParentPath();
                return classPath != null && !isMemberLevelClass(classPath);
            }
        }
        return false;
    }

    /** Clase de nivel superior o miembro de otra clase (no anonima ni declarada dentro de un metodo). */
    private static boolean isMemberLevelClass(TreePath classPath) {
        if (!(classPath.getLeaf() instanceof ClassTree ct) || ct.getSimpleName().isEmpty()) {
            return false;
        }
        TreePath parent = classPath.getParentPath();
        return parent != null
                && (parent.getLeaf() instanceof CompilationUnitTree || parent.getLeaf() instanceof ClassTree);
    }

    private static String qualifiedNameOf(TreePath classPath, String packageName) {
        List<String> names = new ArrayList<>();
        for (TreePath cur = classPath; cur != null; cur = cur.getParentPath()) {
            if (cur.getLeaf() instanceof ClassTree ct) {
                names.add(0, ct.getSimpleName().toString());
            }
        }
        String joined = String.join(".", names);
        return packageName.isEmpty() ? joined : packageName + "." + joined;
    }

    /** Si el metodo es de una interfaz, los metodos que lo redefinen en sus subtipos: destinos posibles de la llamada. */
    private List<MethodSymbol> overridersOf(MethodSymbol method) {
        List<TypeSymbol> owners = store.typesByQualifiedName(method.ownerQualifiedName());
        if (owners.isEmpty() || owners.get(0).kind() != TypeKind.INTERFACE) {
            return List.of();
        }
        List<MethodSymbol> overriders = new ArrayList<>();
        for (TypeSymbol subtype : subtypes().getOrDefault(method.ownerQualifiedName(), List.of())) {
            for (MethodSymbol candidate : store.methodsByOwner(subtype.qualifiedName())) {
                if (candidate.name().equals(method.name())
                        && candidate.parameterCount() == method.parameterCount()
                        && !candidate.constructor()) {
                    overriders.add(candidate);
                }
            }
        }
        return overriders;
    }

    private Map<String, List<TypeSymbol>> subtypes() {
        if (subtypesByAncestor == null) {
            subtypesByAncestor = new HashMap<>();
            for (Path file : store.indexedFiles()) {
                for (TypeSymbol type : store.fileSymbols(file).types()) {
                    for (TypeSymbol ancestor : resolver.typeHierarchy(type)) {
                        if (!ancestor.qualifiedName().equals(type.qualifiedName())) {
                            subtypesByAncestor.computeIfAbsent(ancestor.qualifiedName(), k -> new ArrayList<>()).add(type);
                        }
                    }
                }
            }
        }
        return subtypesByAncestor;
    }
}
