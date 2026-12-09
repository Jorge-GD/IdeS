package ide.nav;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ErroneousTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Resuelve candidatos de definicion en (fichero, linea, columna) priorizando contexto y sobrecargas.
 */
public final class DefinitionResolver {

    /** Si {@code java.lang.<Nombre>} existe: la consulta por reflexion es cara cuando falla, y el resultado no cambia. */
    private static final Map<String, Boolean> JAVA_LANG_TYPES = new ConcurrentHashMap<>();

    /** Los rangos desde aqui son candidatos por nombre, sin tipo resuelto: dudosos. */
    static final int HEURISTIC_RANK = 200;

    /** Con mas candidatos que estos a igual rango, un nombre sin tipo es demasiado comun para ser util. */
    private static final int MAX_HEURISTIC_TARGETS = 3;
    private static final Set<String> OBJECT_METHODS = Set.of(
            "equals", "hashCode", "toString", "getClass", "clone", "finalize", "notify", "notifyAll", "wait");
    private static final Set<String> PRIMITIVES = Set.of(
            "int", "long", "short", "byte", "char", "boolean", "float", "double", "void");
    private static final Pattern TYPE_VARIABLE = Pattern.compile("[A-Z][0-9]?");

    /** Destinos de una llamada y si son seguros (un unico destino con tipo resuelto). */
    public record CallTargets(List<MethodSymbol> methods, boolean certain) {
        static final CallTargets NONE = new CallTargets(List.of(), false);
    }

    private final Path repoRoot;
    private final SymbolStore store;
    private final JavaSourceParser parser;

    private record ScopeContext(
            FileSymbols fileSymbols,
            String currentPackage,
            TypeSymbol enclosingType,
            Map<String, String> localVarTypes) {}

    private record RankedCandidate(DefinitionCandidate candidate, int rank, int tieBreaker, MethodSymbol method) {
        RankedCandidate(DefinitionCandidate candidate, int rank, int tieBreaker) {
            this(candidate, rank, tieBreaker, null);
        }
    }

    public DefinitionResolver(Path repoRoot, SymbolStore store, JavaSourceParser parser) {
        this.repoRoot = repoRoot;
        this.store = store;
        this.parser = parser;
    }

    public List<DefinitionCandidate> definitionAt(Path relFile, int line, int column) {
        Path absFile = repoRoot.resolve(relFile);
        FileSymbols fs = store.fileSymbols(relFile);
        if (fs == null) {
            return List.of();
        }
        JavaSourceParser.ParsedFile parsed;
        try {
            parsed = parser.parseSingle(absFile);
        } catch (IOException e) {
            return List.of();
        }

        int offset = JavaSourceParser.offsetAt(parsed.source(), parsed.lineStarts(), line, column);
        TreePath targetPath = findDeepestPathAt(parsed, offset);
        if (targetPath == null) {
            return lexicalFallback(fs, parsed.source(), parsed.lineStarts(), line, column);
        }

        ScopeContext ctx = buildContext(fs, parsed.unit(), parsed.positions(), targetPath, offset);
        Tree leaf = targetPath.getLeaf();
        Tree parent = targetPath.getParentPath() != null ? targetPath.getParentPath().getLeaf() : null;

        if (leaf instanceof ErroneousTree) {
            return lexicalFallback(fs, parsed.source(), parsed.lineStarts(), line, column);
        }

        // 1. Importaciones
        ImportTree importTree = findAncestor(targetPath, ImportTree.class);
        if (importTree != null) {
            return resolveImport(importTree);
        }

        // 2. Declaraciones propias (si el cursor esta sobre el identificador declarado)
        if (leaf instanceof ClassTree ct) {
            return resolveTypeCandidates(ct.getSimpleName().toString(), ctx);
        }
        if (leaf instanceof MethodTree mt) {
            return resolveDeclaredMethod(mt, ctx);
        }
        if (leaf instanceof VariableTree vt && parent instanceof ClassTree) {
            return resolveDeclaredField(vt, ctx);
        }

        // 3. Llamada a metodo: foo(...) o expr.foo(...)
        if (parent instanceof MethodInvocationTree inv && inv.getMethodSelect() == leaf) {
            return resolveMethodInvocation(inv, ctx);
        }
        if (leaf instanceof MethodInvocationTree inv) {
            return resolveMethodInvocation(inv, ctx);
        }

        // 4. Referencia a metodo: Type::foo o expr::foo
        if (leaf instanceof MemberReferenceTree ref) {
            return resolveMemberReference(ref, ctx);
        }

        // 5. Anotaciones: @Service, @GetMapping(...)
        if (isInsideAnnotationType(targetPath)) {
            String annName = extractQualifiedText(leaf, parent);
            return resolveTypeCandidates(annName, ctx);
        }

        // 6. Contexto explicito de tipo (campos, parametros, retorno, new, extends, implements, cast, instanceof)
        if (isTypePosition(targetPath)) {
            String typeName = extractTypeTextAtLeaf(targetPath);
            return resolveTypeCandidates(typeName, ctx);
        }

        // 7. MemberSelectTree no invocado: Order.Summary, OrderStatus.PAID, obj.field
        if (leaf instanceof MemberSelectTree ms) {
            return resolveMemberSelect(ms, ctx);
        }
        if (leaf instanceof IdentifierTree id) {
            return resolveIdentifier(id, ctx);
        }

        return lexicalFallback(fs, parsed.source(), parsed.lineStarts(), line, column);
    }

    private TreePath findDeepestPathAt(JavaSourceParser.ParsedFile parsed, int offset) {
        CompilationUnitTree unit = parsed.unit();
        SourcePositions positions = parsed.positions();
        final TreePath[] best = {null};
        final long[] bestSpan = {Long.MAX_VALUE};

        new TreePathScanner<Void, Void>() {
            @Override
            public Void scan(Tree node, Void p) {
                if (node == null) {
                    return null;
                }
                long start = positions.getStartPosition(unit, node);
                long end = positions.getEndPosition(unit, node);
                if (start >= 0 && end >= start && offset >= start && offset <= end) {
                    long span = end - start;
                    if (span <= bestSpan[0]) {
                        bestSpan[0] = span;
                        best[0] = new TreePath(getCurrentPath(), node);
                    }
                    return super.scan(node, p);
                }
                if (node instanceof CompilationUnitTree) {
                    return super.scan(node, p);
                }
                return null;
            }
        }.scan(unit, null);

        return best[0];
    }

    private ScopeContext buildContext(
            FileSymbols fs,
            CompilationUnitTree unit,
            SourcePositions positions,
            TreePath path,
            int cursorOffset) {

        String pkg = fs.packageName();
        TypeSymbol enclosing = findEnclosingType(fs, path);
        Map<String, String> vars = new LinkedHashMap<>();

        // Campos de la clase contenedora y sus supertipos
        if (enclosing != null) {
            for (TypeSymbol owner : collectTypeHierarchy(enclosing, fs)) {
                for (FieldSymbol field : store.fieldsByOwner(owner.qualifiedName())) {
                    vars.putIfAbsent(field.name(), stripGenerics(field.type()));
                }
            }
        }

        // Parametros y variables locales en el camino AST hacia el cursor
        List<Tree> chain = new ArrayList<>();
        for (TreePath cur = path; cur != null; cur = cur.getParentPath()) {
            chain.add(cur.getLeaf());
        }
        for (int i = chain.size() - 1; i >= 0; i--) {
            Tree node = chain.get(i);
            if (node instanceof MethodTree mt) {
                for (VariableTree param : mt.getParameters()) {
                    String type = JavaSourceParser.baseTypeName(param.getType());
                    if (!type.isEmpty()) {
                        vars.put(param.getName().toString(), type);
                    }
                }
                if (mt.getBody() != null) {
                    collectBlockLocals(mt.getBody(), unit, positions, cursorOffset, vars);
                }
            } else if (node instanceof LambdaExpressionTree lambda) {
                for (VariableTree param : lambda.getParameters()) {
                    if (param.getType() != null) {
                        String type = JavaSourceParser.baseTypeName(param.getType());
                        if (!type.isEmpty()) {
                            vars.put(param.getName().toString(), type);
                        }
                    }
                }
            } else if (node instanceof EnhancedForLoopTree efl && efl.getVariable() != null) {
                String type = JavaSourceParser.baseTypeName(efl.getVariable().getType());
                if (!type.isEmpty() && !"var".equals(type)) {
                    vars.put(efl.getVariable().getName().toString(), type);
                }
            }
        }

        return new ScopeContext(fs, pkg, enclosing, vars);
    }

    private void collectBlockLocals(
            Tree body,
            CompilationUnitTree unit,
            SourcePositions positions,
            int cursorOffset,
            Map<String, String> vars) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree node, Void p) {
                long start = positions.getStartPosition(unit, node);
                if (start >= 0 && start <= cursorOffset) {
                    String type = JavaSourceParser.baseTypeName(node.getType());
                    if ("var".equals(type) && node.getInitializer() instanceof NewClassTree nc) {
                        type = JavaSourceParser.baseTypeName(nc.getIdentifier());
                    }
                    if (!type.isEmpty() && !"var".equals(type)) {
                        vars.put(node.getName().toString(), type);
                    }
                }
                return super.visitVariable(node, p);
            }

            @Override
            public Void visitClass(ClassTree node, Void p) {
                return null;
            }
        }.scan(body, null);
    }

    private TypeSymbol findEnclosingType(FileSymbols fs, TreePath path) {
        List<String> nestedNames = new ArrayList<>();
        for (TreePath cur = path; cur != null; cur = cur.getParentPath()) {
            if (cur.getLeaf() instanceof ClassTree ct && ct.getSimpleName() != null) {
                String name = ct.getSimpleName().toString();
                if (!name.isEmpty() && !"<error>".equals(name)) {
                    nestedNames.add(0, name);
                }
            }
        }
        if (nestedNames.isEmpty()) {
            return fs.types().isEmpty() ? null : fs.types().get(0);
        }
        String joined = String.join(".", nestedNames);
        String qName = fs.packageName().isEmpty() ? joined : fs.packageName() + "." + joined;
        List<TypeSymbol> exact = store.typesByQualifiedName(qName);
        if (!exact.isEmpty()) {
            return exact.get(0);
        }
        return fs.types().isEmpty() ? null : fs.types().get(0);
    }

    private List<DefinitionCandidate> resolveImport(ImportTree importTree) {
        String qid = importTree.getQualifiedIdentifier() != null ? importTree.getQualifiedIdentifier().toString() : "";
        if (qid.isEmpty() || qid.endsWith(".*")) {
            return List.of();
        }
        if (importTree.isStatic()) {
            int dot = qid.lastIndexOf('.');
            if (dot > 0) {
                String ownerQ = qid.substring(0, dot);
                String member = qid.substring(dot + 1);
                List<DefinitionCandidate> out = new ArrayList<>();
                for (MethodSymbol m : store.methodsByOwner(ownerQ)) {
                    if (m.name().equals(member)) {
                        out.add(toCandidate(m));
                    }
                }
                for (FieldSymbol f : store.fieldsByOwner(ownerQ)) {
                    if (f.name().equals(member)) {
                        out.add(toCandidate(f));
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            }
        }
        List<TypeSymbol> types = store.typesByQualifiedName(qid);
        List<DefinitionCandidate> out = new ArrayList<>(types.size());
        for (TypeSymbol t : types) {
            out.add(toCandidate(t));
        }
        return out;
    }

    private List<DefinitionCandidate> resolveDeclaredMethod(MethodTree mt, ScopeContext ctx) {
        if (ctx.enclosingType() == null) {
            return List.of();
        }
        String name = mt.getReturnType() == null ? ctx.enclosingType().simpleName() : mt.getName().toString();
        int params = mt.getParameters().size();
        List<RankedCandidate> ranked = new ArrayList<>();
        for (MethodSymbol m : store.methodsByOwner(ctx.enclosingType().qualifiedName())) {
            if (m.name().equals(name)) {
                int diff = Math.abs(m.parameterCount() - params);
                ranked.add(new RankedCandidate(toCandidate(m), diff == 0 ? 0 : 1, diff));
            }
        }
        return finalizeRanked(ranked);
    }

    private List<DefinitionCandidate> resolveDeclaredField(VariableTree vt, ScopeContext ctx) {
        if (ctx.enclosingType() == null) {
            return List.of();
        }
        String name = vt.getName().toString();
        List<DefinitionCandidate> out = new ArrayList<>();
        for (FieldSymbol f : store.fieldsByOwner(ctx.enclosingType().qualifiedName())) {
            if (f.name().equals(name)) {
                out.add(toCandidate(f));
            }
        }
        return out;
    }

    private List<DefinitionCandidate> resolveMethodInvocation(MethodInvocationTree inv, ScopeContext ctx) {
        ExpressionTree select = inv.getMethodSelect();
        int argCount = inv.getArguments().size();
        String methodName;
        ExpressionTree receiverExpr = null;

        if (select instanceof IdentifierTree id) {
            methodName = id.getName().toString();
        } else if (select instanceof MemberSelectTree ms) {
            methodName = ms.getIdentifier().toString();
            receiverExpr = ms.getExpression();
        } else {
            return List.of();
        }

        return resolveMethodCall(methodName, receiverExpr, argCount, ctx);
    }

    private List<DefinitionCandidate> resolveMemberReference(MemberReferenceTree ref, ScopeContext ctx) {
        String name = ref.getName().toString();
        ExpressionTree qual = ref.getQualifierExpression();
        if ("new".equals(name)) {
            List<TypeSymbol> resolved = resolveExpressionTypes(qual, ctx);
            if (!resolved.isEmpty()) {
                List<DefinitionCandidate> out = new ArrayList<>();
                for (TypeSymbol t : resolved) {
                    for (MethodSymbol m : store.methodsByOwner(t.qualifiedName())) {
                        if (m.constructor()) {
                            out.add(toCandidate(m));
                        }
                    }
                    out.add(toCandidate(t));
                }
                return dedup(out);
            }
        }
        return resolveMethodCall(name, qual, -1, ctx);
    }

    /**
     * Resuelve una invocacion o una referencia a metodo de un fichero ya parseado, para el grafo de llamadas.
     * Una llamada sobre un receptor externo al repositorio (JDK, librerias) no tiene destinos. Los candidatos
     * por nombre, sin tipo resuelto, solo valen cuando no se sabe el tipo del receptor.
     */
    CallTargets resolveCall(JavaSourceParser.ParsedFile parsed, FileSymbols fs, TreePath path, boolean inLocalClass) {
        Tree leaf = path.getLeaf();
        String name;
        ExpressionTree receiver = null;
        int argCount = -1;
        if (leaf instanceof MethodInvocationTree inv) {
            argCount = inv.getArguments().size();
            if (inv.getMethodSelect() instanceof IdentifierTree id) {
                name = id.getName().toString();
            } else if (inv.getMethodSelect() instanceof MemberSelectTree ms) {
                name = ms.getIdentifier().toString();
                receiver = ms.getExpression();
            } else {
                return CallTargets.NONE;
            }
        } else if (leaf instanceof MemberReferenceTree ref) {
            name = ref.getName().toString();
            receiver = ref.getQualifierExpression();
        } else {
            return CallTargets.NONE;
        }

        long start = parsed.positions().getStartPosition(parsed.unit(), leaf);
        ScopeContext ctx = buildContext(fs, parsed.unit(), parsed.positions(), path, (int) Math.max(0, start));
        boolean explicitReceiver = receiver != null && !isThisIdentifier(receiver) && !isSuperIdentifier(receiver);
        boolean receiverTyped = false;
        if (explicitReceiver) {
            if (isExternalExpression(receiver, ctx)) {
                return CallTargets.NONE;
            }
            receiverTyped = !resolveExpressionTypes(receiver, ctx).isEmpty();
        }

        List<RankedCandidate> methods = new ArrayList<>();
        for (RankedCandidate rc : rankMethodCall(name, receiver, argCount, ctx)) {
            if (rc.method() != null && !rc.method().constructor() && isCompatible(rc.method(), argCount)) {
                methods.add(rc);
            }
        }
        if (methods.isEmpty()) {
            return CallTargets.NONE;
        }
        methods.sort(Comparator.comparingInt(RankedCandidate::rank).thenComparingInt(RankedCandidate::tieBreaker));
        RankedCandidate best = methods.get(0);
        boolean resolved = best.rank() < HEURISTIC_RANK;
        if (!resolved) {
            boolean typeUnknown = explicitReceiver ? !receiverTyped : inLocalClass;
            if (!typeUnknown || OBJECT_METHODS.contains(name)) {
                return CallTargets.NONE;
            }
        }
        List<MethodSymbol> group = new ArrayList<>();
        for (RankedCandidate rc : methods) {
            if (rc.rank() == best.rank() && rc.tieBreaker() == best.tieBreaker()) {
                group.add(rc.method());
            }
        }
        if (!resolved && group.size() > MAX_HEURISTIC_TARGETS) {
            return CallTargets.NONE;
        }
        return new CallTargets(List.copyOf(group), resolved && group.size() == 1);
    }

    /** Todos los supertipos del tipo (el propio tipo incluido), segun el indice. */
    List<TypeSymbol> typeHierarchy(TypeSymbol type) {
        return collectTypeHierarchy(type, store.fileSymbols(type.file()));
    }

    private static boolean isCompatible(MethodSymbol m, int argCount) {
        return argCount < 0
                || m.parameterCount() == argCount
                || (m.varargs() && argCount >= m.parameterCount() - 1);
    }

    private boolean isExternalExpression(ExpressionTree expr, ScopeContext ctx) {
        if (expr instanceof LiteralTree) {
            return true;
        }
        if (expr instanceof ParenthesizedTree paren) {
            return isExternalExpression(paren.getExpression(), ctx);
        }
        if (expr instanceof ArrayAccessTree access) {
            return isExternalExpression(access.getExpression(), ctx);
        }
        if (expr instanceof TypeCastTree cast) {
            return isExternalType(JavaSourceParser.baseTypeName(cast.getType()), ctx);
        }
        if (expr instanceof NewClassTree nc) {
            return nc.getEnclosingExpression() == null
                    && isExternalType(JavaSourceParser.baseTypeName(nc.getIdentifier()), ctx);
        }
        if (expr instanceof IdentifierTree id) {
            String name = id.getName().toString();
            if ("this".equals(name) || "super".equals(name)) {
                return false;
            }
            String varType = ctx.localVarTypes().get(name);
            if (varType != null) {
                return isExternalType(varType, ctx);
            }
            return Character.isUpperCase(name.charAt(0))
                    && !TYPE_VARIABLE.matcher(name).matches()
                    && resolveTypeSymbols(name, ctx).isEmpty();
        }
        if (expr instanceof MemberSelectTree ms) {
            return isExternalMemberSelect(ms, ctx);
        }
        if (expr instanceof MethodInvocationTree inv) {
            return returnsExternalType(inv, ctx);
        }
        return false;
    }

    private boolean isExternalMemberSelect(MemberSelectTree ms, ScopeContext ctx) {
        String text = ms.toString();
        if (!resolveTypeSymbols(text, ctx).isEmpty()) {
            return false;
        }
        if (text.startsWith("java.") || text.startsWith("javax.")) {
            return true;
        }
        ExpressionTree left = ms.getExpression();
        if (isExternalExpression(left, ctx)) {
            return true;
        }
        String field = ms.getIdentifier().toString();
        for (TypeSymbol leftType : resolveExpressionTypes(left, ctx)) {
            for (TypeSymbol owner : typeHierarchy(leftType)) {
                for (FieldSymbol f : store.fieldsByOwner(owner.qualifiedName())) {
                    if (f.name().equals(field)) {
                        return isExternalType(f.type(), contextOf(owner, ctx));
                    }
                }
            }
        }
        return false;
    }

    private boolean returnsExternalType(MethodInvocationTree inv, ScopeContext ctx) {
        String name;
        List<TypeSymbol> receiverTypes;
        if (inv.getMethodSelect() instanceof IdentifierTree id) {
            name = id.getName().toString();
            receiverTypes = ctx.enclosingType() != null ? List.of(ctx.enclosingType()) : List.of();
        } else if (inv.getMethodSelect() instanceof MemberSelectTree ms) {
            name = ms.getIdentifier().toString();
            receiverTypes = resolveExpressionTypes(ms.getExpression(), ctx);
        } else {
            return false;
        }
        int argCount = inv.getArguments().size();
        for (TypeSymbol receiverType : receiverTypes) {
            for (TypeSymbol owner : typeHierarchy(receiverType)) {
                MethodSymbol best = findBestMethodInOwner(owner.qualifiedName(), name, argCount);
                if (best != null && !best.returnType().isEmpty()) {
                    return isExternalType(best.returnType(), contextOf(owner, ctx));
                }
            }
        }
        return false;
    }

    private boolean isExternalType(String typeText, ScopeContext ctx) {
        String type = stripGenerics(typeText);
        if (type.isEmpty() || "var".equals(type) || TYPE_VARIABLE.matcher(type).matches()) {
            return false;
        }
        return PRIMITIVES.contains(type) || resolveTypeSymbols(type, ctx).isEmpty();
    }

    private ScopeContext contextOf(TypeSymbol owner, ScopeContext fallback) {
        FileSymbols ownerFs = store.fileSymbols(owner.file());
        return new ScopeContext(ownerFs != null ? ownerFs : fallback.fileSymbols(), owner.packageName(), owner, Map.of());
    }

    private List<DefinitionCandidate> resolveMethodCall(
            String methodName,
            ExpressionTree receiverExpr,
            int argCount,
            ScopeContext ctx) {
        return finalizeRanked(rankMethodCall(methodName, receiverExpr, argCount, ctx));
    }

    private List<RankedCandidate> rankMethodCall(
            String methodName,
            ExpressionTree receiverExpr,
            int argCount,
            ScopeContext ctx) {

        List<RankedCandidate> ranked = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();

        // Caso A: llamada sin calificador o this.foo(...)
        if (receiverExpr == null || isThisIdentifier(receiverExpr)) {
            if (ctx.enclosingType() != null) {
                addHierarchyMethods(ctx.enclosingType(), ctx.fileSymbols(), methodName, argCount, 0, ranked, seenKeys);
                addOuterTypeMethods(ctx.enclosingType(), methodName, argCount, ranked, seenKeys);
            }
            if (receiverExpr == null) {
                // Imports estaticos exactos y comodines estaticos
                for (String sImp : ctx.fileSymbols().staticImports()) {
                    if (sImp.endsWith("." + methodName)) {
                        String ownerQ = sImp.substring(0, sImp.length() - methodName.length() - 1);
                        addOwnerMethods(ownerQ, methodName, argCount, 100, ranked, seenKeys);
                    } else if (sImp.endsWith(".*")) {
                        String ownerQ = sImp.substring(0, sImp.length() - 2);
                        addOwnerMethods(ownerQ, methodName, argCount, 110, ranked, seenKeys);
                    }
                }
            }
            addHeuristicMethods(methodName, argCount, ctx, HEURISTIC_RANK, ranked, seenKeys);
            return ranked;
        }

        // Caso B: super.foo(...)
        if (isSuperIdentifier(receiverExpr) && ctx.enclosingType() != null) {
            List<TypeSymbol> hierarchy = collectTypeHierarchy(ctx.enclosingType(), ctx.fileSymbols());
            for (int i = 1; i < hierarchy.size(); i++) {
                addOwnerMethods(hierarchy.get(i).qualifiedName(), methodName, argCount, i * 10, ranked, seenKeys);
            }
            addHeuristicMethods(methodName, argCount, ctx, HEURISTIC_RANK, ranked, seenKeys);
            return ranked;
        }

        // Caso C: receptor con tipo resoluble (variable, campo, llamada encadenada, new, nombre de clase)
        List<TypeSymbol> receiverTypes = resolveExpressionTypes(receiverExpr, ctx);
        if (!receiverTypes.isEmpty()) {
            int depth = 0;
            for (TypeSymbol rt : receiverTypes) {
                FileSymbols ownerFs = store.fileSymbols(rt.file());
                addHierarchyMethods(rt, ownerFs != null ? ownerFs : ctx.fileSymbols(), methodName, argCount, depth * 20, ranked, seenKeys);
                depth++;
            }
        }

        // Respaldo heuristico requerido por el contrato: misma clase > importados > mismo paquete > resto
        addHeuristicMethods(methodName, argCount, ctx, HEURISTIC_RANK + 100, ranked, seenKeys);
        return ranked;
    }

    /** Metodos de los tipos que contienen lexicamente al tipo dado: una clase interna ve los de su externa. */
    private void addOuterTypeMethods(
            TypeSymbol inner,
            String methodName,
            int argCount,
            List<RankedCandidate> ranked,
            Set<String> seenKeys) {
        TypeSymbol current = inner;
        for (int depth = 1; !current.enclosingType().isEmpty(); depth++) {
            List<TypeSymbol> outers = store.typesByQualifiedName(current.enclosingType());
            if (outers.isEmpty()) {
                return;
            }
            current = outers.get(0);
            FileSymbols outerFs = store.fileSymbols(current.file());
            if (outerFs != null) {
                addHierarchyMethods(current, outerFs, methodName, argCount, 50 * depth, ranked, seenKeys);
            }
        }
    }

    private void addHierarchyMethods(
            TypeSymbol startType,
            FileSymbols startFileSymbols,
            String methodName,
            int argCount,
            int baseRank,
            List<RankedCandidate> ranked,
            Set<String> seenKeys) {

        List<TypeSymbol> hierarchy = collectTypeHierarchy(startType, startFileSymbols);
        for (int i = 0; i < hierarchy.size(); i++) {
            TypeSymbol owner = hierarchy.get(i);
            int ownerRank = baseRank + i * 10;
            boolean added = addOwnerMethods(owner.qualifiedName(), methodName, argCount, ownerRank, ranked, seenKeys);
            if (!added && owner.kind() == TypeKind.RECORD && (argCount == 0 || argCount < 0)) {
                for (FieldSymbol fs : store.fieldsByOwner(owner.qualifiedName())) {
                    if (fs.name().equals(methodName)) {
                        String key = fs.file() + ":" + fs.line() + ":" + fs.name();
                        if (seenKeys.add(key)) {
                            ranked.add(new RankedCandidate(toCandidate(fs), ownerRank + 2, 0));
                        }
                    }
                }
            }
        }
    }

    private boolean addOwnerMethods(
            String ownerQualified,
            String methodName,
            int argCount,
            int baseRank,
            List<RankedCandidate> ranked,
            Set<String> seenKeys) {

        boolean any = false;
        for (MethodSymbol m : store.methodsByOwner(ownerQualified)) {
            if (m.name().equals(methodName)) {
                int argPenalty = overloadPenalty(m, argCount);
                String key = m.file() + ":" + m.startLine() + ":" + m.signature();
                if (seenKeys.add(key)) {
                    ranked.add(new RankedCandidate(toCandidate(m), baseRank + argPenalty,
                            Math.abs(m.parameterCount() - Math.max(0, argCount)), m));
                }
                any = true;
            }
        }
        return any;
    }

    private void addHeuristicMethods(
            String methodName,
            int argCount,
            ScopeContext ctx,
            int baseRank,
            List<RankedCandidate> ranked,
            Set<String> seenKeys) {

        Set<String> explicitImportedTypes = new HashSet<>();
        Set<String> wildcardPackages = new HashSet<>();
        for (String imp : ctx.fileSymbols().imports()) {
            if (imp.endsWith(".*")) {
                wildcardPackages.add(imp.substring(0, imp.length() - 2));
            } else {
                explicitImportedTypes.add(imp);
            }
        }

        String currentOwner = ctx.enclosingType() != null ? ctx.enclosingType().qualifiedName() : "";
        String currentPkg = ctx.currentPackage();

        for (MethodSymbol m : store.methodsByName(methodName)) {
            String key = m.file() + ":" + m.startLine() + ":" + m.signature();
            if (!seenKeys.add(key)) {
                continue;
            }
            String ownerQ = m.ownerQualifiedName();
            int scopeTier;
            if (!currentOwner.isEmpty() && ownerQ.equals(currentOwner)) {
                scopeTier = 0;
            } else if (explicitImportedTypes.contains(ownerQ)) {
                scopeTier = 1;
            } else if (isInAnyPackage(ownerQ, wildcardPackages)) {
                scopeTier = 2;
            } else if (!currentPkg.isEmpty() && packageOfOwner(ownerQ).equals(currentPkg)) {
                scopeTier = 3;
            } else {
                scopeTier = 4;
            }
            int argPenalty = overloadPenalty(m, argCount);
            ranked.add(new RankedCandidate(
                    toCandidate(m),
                    baseRank + scopeTier * 10 + argPenalty,
                    Math.abs(m.parameterCount() - Math.max(0, argCount)),
                    m));
        }
    }

    private static int overloadPenalty(MethodSymbol m, int argCount) {
        if (argCount < 0) {
            return 0;
        }
        if (m.parameterCount() == argCount) {
            return 0;
        }
        if (m.varargs() && argCount >= m.parameterCount() - 1) {
            return 1;
        }
        return 5;
    }

    private List<DefinitionCandidate> resolveMemberSelect(MemberSelectTree ms, ScopeContext ctx) {
        String fullText = ms.toString();
        List<TypeSymbol> asNestedType = resolveTypeSymbols(fullText, ctx);
        if (!asNestedType.isEmpty() && !store.typesByQualifiedName(asNestedType.get(0).qualifiedName()).isEmpty()) {
            // Verificar si el nombre coincide especificamente con un tipo (ej. Order.Summary o com.acme.model.Order)
            if (fullText.endsWith("." + asNestedType.get(0).simpleName()) || fullText.equals(asNestedType.get(0).qualifiedName())) {
                return typesToCandidates(asNestedType);
            }
        }

        String fieldName = ms.getIdentifier().toString();
        List<TypeSymbol> receiverTypes = resolveExpressionTypes(ms.getExpression(), ctx);
        List<RankedCandidate> ranked = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        int idx = 0;
        for (TypeSymbol rt : receiverTypes) {
            FileSymbols fs = store.fileSymbols(rt.file());
            for (TypeSymbol owner : collectTypeHierarchy(rt, fs != null ? fs : ctx.fileSymbols())) {
                for (FieldSymbol f : store.fieldsByOwner(owner.qualifiedName())) {
                    if (f.name().equals(fieldName)) {
                        String key = f.file() + ":" + f.line() + ":" + f.name();
                        if (seen.add(key)) {
                            ranked.add(new RankedCandidate(toCandidate(f), idx * 10, 0));
                        }
                    }
                }
            }
            idx++;
        }

        for (FieldSymbol f : store.fieldsByName(fieldName)) {
            String key = f.file() + ":" + f.line() + ":" + f.name();
            if (seen.add(key)) {
                ranked.add(new RankedCandidate(toCandidate(f), 100, 0));
            }
        }
        if (!ranked.isEmpty()) {
            return finalizeRanked(ranked);
        }
        return resolveTypeCandidates(fullText, ctx);
    }

    private List<DefinitionCandidate> resolveIdentifier(IdentifierTree id, ScopeContext ctx) {
        String name = id.getName().toString();

        // 1. Si coincide con un tipo local/importado/mismo paquete y el nombre empieza por mayuscula o no hay campo con ese nombre
        List<DefinitionCandidate> typeCands = resolveTypeCandidates(name, ctx);
        boolean localVarExists = ctx.localVarTypes().containsKey(name);

        if (localVarExists && !Character.isUpperCase(name.charAt(0))) {
            // Campo de la propia clase si existe
            if (ctx.enclosingType() != null) {
                List<DefinitionCandidate> fieldHits = new ArrayList<>();
                for (TypeSymbol owner : collectTypeHierarchy(ctx.enclosingType(), ctx.fileSymbols())) {
                    for (FieldSymbol f : store.fieldsByOwner(owner.qualifiedName())) {
                        if (f.name().equals(name)) {
                            fieldHits.add(toCandidate(f));
                        }
                    }
                }
                if (!fieldHits.isEmpty()) {
                    return fieldHits;
                }
            }
            String varType = ctx.localVarTypes().get(name);
            List<DefinitionCandidate> varTypeCands = resolveTypeCandidates(varType, ctx);
            if (!varTypeCands.isEmpty()) {
                return varTypeCands;
            }
        }

        if (!typeCands.isEmpty()) {
            return typeCands;
        }

        if (ctx.enclosingType() != null) {
            for (TypeSymbol owner : collectTypeHierarchy(ctx.enclosingType(), ctx.fileSymbols())) {
                for (FieldSymbol f : store.fieldsByOwner(owner.qualifiedName())) {
                    if (f.name().equals(name)) {
                        return List.of(toCandidate(f));
                    }
                }
            }
        }
        List<DefinitionCandidate> anyFields = new ArrayList<>();
        for (FieldSymbol f : store.fieldsByName(name)) {
            anyFields.add(toCandidate(f));
        }
        return anyFields;
    }

    private List<TypeSymbol> resolveExpressionTypes(ExpressionTree expr, ScopeContext ctx) {
        if (expr == null) {
            return List.of();
        }
        if (expr instanceof IdentifierTree id) {
            String name = id.getName().toString();
            if ("this".equals(name)) {
                return ctx.enclosingType() != null ? List.of(ctx.enclosingType()) : List.of();
            }
            String varType = ctx.localVarTypes().get(name);
            if (varType != null) {
                return resolveTypeSymbols(varType, ctx);
            }
            // Puede ser un nombre de clase estatico (OrderStatus.PAID, Order.LineItem::subtotal)
            return resolveTypeSymbols(name, ctx);
        }
        if (expr instanceof NewClassTree nc) {
            if (nc.getEnclosingExpression() != null && nc.getIdentifier() != null) {
                List<TypeSymbol> encTypes = resolveExpressionTypes(nc.getEnclosingExpression(), ctx);
                String innerName = JavaSourceParser.baseTypeName(nc.getIdentifier());
                List<TypeSymbol> nested = new ArrayList<>();
                for (TypeSymbol et : encTypes) {
                    nested.addAll(store.typesByQualifiedName(et.qualifiedName() + "." + innerName));
                }
                if (!nested.isEmpty()) {
                    return nested;
                }
            }
            return resolveTypeSymbols(JavaSourceParser.baseTypeName(nc.getIdentifier()), ctx);
        }
        if (expr instanceof ParenthesizedTree paren) {
            return resolveExpressionTypes(paren.getExpression(), ctx);
        }
        if (expr instanceof ArrayAccessTree access) {
            return resolveExpressionTypes(access.getExpression(), ctx);
        }
        if (expr instanceof TypeCastTree cast) {
            return resolveTypeSymbols(JavaSourceParser.baseTypeName(cast.getType()), ctx);
        }
        if (expr instanceof MemberSelectTree ms) {
            // Primero: puede ser un nombre de tipo calificado (Order.LineItem)
            List<TypeSymbol> asType = resolveTypeSymbols(ms.toString(), ctx);
            if (!asType.isEmpty() && ms.toString().endsWith("." + asType.get(0).simpleName())) {
                return asType;
            }
            // Segundo: acceso a campo sobre la expresion izquierda
            List<TypeSymbol> leftTypes = resolveExpressionTypes(ms.getExpression(), ctx);
            String memberName = ms.getIdentifier().toString();
            for (TypeSymbol lt : leftTypes) {
                FileSymbols lfs = store.fileSymbols(lt.file());
                ScopeContext leftCtx = new ScopeContext(lfs != null ? lfs : ctx.fileSymbols(), lt.packageName(), lt, Map.of());
                for (TypeSymbol owner : collectTypeHierarchy(lt, leftCtx.fileSymbols())) {
                    for (FieldSymbol f : store.fieldsByOwner(owner.qualifiedName())) {
                        if (f.name().equals(memberName)) {
                            List<TypeSymbol> fieldTypes = resolveTypeSymbols(stripGenerics(f.type()), leftCtx);
                            if (!fieldTypes.isEmpty()) {
                                return fieldTypes;
                            }
                        }
                    }
                }
            }
            return List.of();
        }
        if (expr instanceof MethodInvocationTree inv) {
            ExpressionTree select = inv.getMethodSelect();
            String methodName;
            ExpressionTree recv = null;
            if (select instanceof IdentifierTree id) {
                methodName = id.getName().toString();
            } else if (select instanceof MemberSelectTree ms) {
                methodName = ms.getIdentifier().toString();
                recv = ms.getExpression();
            } else {
                return List.of();
            }
            int argCount = inv.getArguments().size();
            List<TypeSymbol> recvTypes = recv == null
                    ? (ctx.enclosingType() != null ? List.of(ctx.enclosingType()) : List.of())
                    : resolveExpressionTypes(recv, ctx);

            for (TypeSymbol rt : recvTypes) {
                FileSymbols rfs = store.fileSymbols(rt.file());
                FileSymbols effFs = rfs != null ? rfs : ctx.fileSymbols();
                for (TypeSymbol owner : collectTypeHierarchy(rt, effFs)) {
                    MethodSymbol bestMethod = findBestMethodInOwner(owner.qualifiedName(), methodName, argCount);
                    if (bestMethod != null && !bestMethod.returnType().isEmpty()) {
                        FileSymbols ownerFs = store.fileSymbols(owner.file());
                        ScopeContext ownerCtx = new ScopeContext(
                                ownerFs != null ? ownerFs : effFs,
                                owner.packageName(),
                                owner,
                                Map.of());
                        List<TypeSymbol> retTypes = resolveTypeSymbols(stripGenerics(bestMethod.returnType()), ownerCtx);
                        if (!retTypes.isEmpty()) {
                            return retTypes;
                        }
                    }
                }
            }
        }
        return List.of();
    }

    private MethodSymbol findBestMethodInOwner(String ownerQualified, String methodName, int argCount) {
        MethodSymbol best = null;
        int bestPenalty = Integer.MAX_VALUE;
        for (MethodSymbol m : store.methodsByOwner(ownerQualified)) {
            if (m.name().equals(methodName)) {
                int p = overloadPenalty(m, argCount);
                if (p < bestPenalty) {
                    bestPenalty = p;
                    best = m;
                }
            }
        }
        return best;
    }

    private List<TypeSymbol> collectTypeHierarchy(TypeSymbol start, FileSymbols fs) {
        return collectTypeHierarchy(start, fs, true);
    }

    /** {@code preferInherited}: elige entre supertipos homonimos el que hereda un tipo contenedor (ver {@link #preferInheritedMember}). */
    private List<TypeSymbol> collectTypeHierarchy(TypeSymbol start, FileSymbols fs, boolean preferInherited) {
        List<TypeSymbol> result = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Deque<TypeSymbol> queue = new ArrayDeque<>();
        queue.add(start);
        visited.add(start.qualifiedName());

        while (!queue.isEmpty()) {
            TypeSymbol current = queue.poll();
            result.add(current);
            FileSymbols curFs = store.fileSymbols(current.file());
            ScopeContext curCtx = new ScopeContext(curFs != null ? curFs : fs, current.packageName(), current, Map.of());
            for (String sup : current.supertypes()) {
                for (TypeSymbol supSym : preferInheritedMember(resolveTypeSymbols(sup, curCtx), sup, current, preferInherited)) {
                    if (visited.add(supSym.qualifiedName())) {
                        queue.add(supSym);
                    }
                }
            }
        }
        return result;
    }

    /**
     * Un supertipo de nombre simple puede ser un tipo miembro heredado por el tipo que lo contiene
     * ({@code class A extends Base { class B extends Inner {} }}, con {@code Inner} en {@code Base}).
     * Si hay varios candidatos, gana el que es miembro de la jerarquia de un tipo contenedor.
     */
    private List<TypeSymbol> preferInheritedMember(
            List<TypeSymbol> candidates, String name, TypeSymbol type, boolean enabled) {
        if (!enabled || candidates.size() < 2 || type.enclosingType().isEmpty()) {
            return candidates;
        }
        String simple = stripGenerics(name);
        for (TypeSymbol outer : store.typesByQualifiedName(type.enclosingType())) {
            for (TypeSymbol ancestor : collectTypeHierarchy(outer, store.fileSymbols(outer.file()), false)) {
                for (TypeSymbol candidate : candidates) {
                    if (candidate.qualifiedName().equals(ancestor.qualifiedName() + "." + simple)) {
                        return List.of(candidate);
                    }
                }
            }
        }
        return candidates;
    }

    private List<DefinitionCandidate> resolveTypeCandidates(String typeName, ScopeContext ctx) {
        if (typeName == null || typeName.isBlank()) {
            return List.of();
        }
        String clean = stripGenerics(typeName);
        if (clean.isEmpty()) {
            return List.of();
        }

        List<TypeSymbol> repoMatches = resolveTypeSymbols(clean, ctx);
        List<DefinitionCandidate> out = new ArrayList<>(typesToCandidates(repoMatches));

        // java.lang.<Name>
        if (clean.indexOf('.') < 0 && isJavaLangType(clean)) {
            out.add(new DefinitionCandidate(null, 0, "java.lang." + clean,
                    DefinitionCandidate.Kind.EXTERNAL_TYPE, "java.lang." + clean));
        } else if (clean.startsWith("java.lang.") && isJavaLangType(clean.substring("java.lang.".length()))) {
            out.add(new DefinitionCandidate(null, 0, clean,
                    DefinitionCandidate.Kind.EXTERNAL_TYPE, clean));
        }

        return dedup(out);
    }

    private List<TypeSymbol> resolveTypeSymbols(String rawName, ScopeContext ctx) {
        String name = stripGenerics(rawName);
        if (name.isEmpty()) {
            return List.of();
        }

        List<TypeSymbol> ordered = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // 1. Nombre calificado exacto en el repo
        for (TypeSymbol t : store.typesByQualifiedName(name)) {
            if (seen.add(t.qualifiedName())) {
                ordered.add(t);
            }
        }

        // 2. Tipo anidado o hermano respecto al tipo contenedor (p. ej. Order.Summary o Summary dentro de Order)
        if (ctx.enclosingType() != null) {
            String encQ = ctx.enclosingType().qualifiedName();
            for (TypeSymbol t : store.typesByQualifiedName(encQ + "." + name)) {
                if (seen.add(t.qualifiedName())) {
                    ordered.add(t);
                }
            }
            if (!ctx.enclosingType().enclosingType().isEmpty()) {
                String parentQ = ctx.enclosingType().enclosingType();
                for (TypeSymbol t : store.typesByQualifiedName(parentQ + "." + name)) {
                    if (seen.add(t.qualifiedName())) {
                        ordered.add(t);
                    }
                }
            }
        }

        // 3. Imports explicitos: import a.b.Foo; o import a.b.Outer.Inner; (y soporte a Foo.Inner)
        String firstSegment = name.indexOf('.') >= 0 ? name.substring(0, name.indexOf('.')) : name;
        String restSegment = name.indexOf('.') >= 0 ? name.substring(name.indexOf('.')) : "";
        for (String imp : ctx.fileSymbols().imports()) {
            if (imp.endsWith("." + name) || imp.equals(name)) {
                for (TypeSymbol t : store.typesByQualifiedName(imp)) {
                    if (seen.add(t.qualifiedName())) {
                        ordered.add(t);
                    }
                }
            } else if (!restSegment.isEmpty() && imp.endsWith("." + firstSegment)) {
                for (TypeSymbol t : store.typesByQualifiedName(imp + restSegment)) {
                    if (seen.add(t.qualifiedName())) {
                        ordered.add(t);
                    }
                }
            }
        }

        // 4. Mismo paquete
        String pkg = ctx.currentPackage();
        String samePkgQ = pkg.isEmpty() ? name : pkg + "." + name;
        for (TypeSymbol t : store.typesByQualifiedName(samePkgQ)) {
            if (seen.add(t.qualifiedName())) {
                ordered.add(t);
            }
        }

        // 5. Imports con comodin: import a.b.*;
        for (String imp : ctx.fileSymbols().imports()) {
            if (imp.endsWith(".*")) {
                String basePkg = imp.substring(0, imp.length() - 2);
                for (TypeSymbol t : store.typesByQualifiedName(basePkg + "." + name)) {
                    if (seen.add(t.qualifiedName())) {
                        ordered.add(t);
                    }
                }
            }
        }

        // 6. Resto por nombre simple (si name no es tipo de java.lang cuando no hubo coincidencias previas)
        if (name.indexOf('.') < 0 && !isJavaLangType(name)) {
            for (TypeSymbol t : store.typesBySimpleName(name)) {
                if (seen.add(t.qualifiedName())) {
                    ordered.add(t);
                }
            }
        }

        return ordered;
    }

    private List<DefinitionCandidate> lexicalFallback(
            FileSymbols fs,
            String source,
            int[] lineStarts,
            int line,
            int column) {

        int offset = JavaSourceParser.offsetAt(source, lineStarts, line, column);
        String word = identifierAt(source, offset);
        if (word.isEmpty()) {
            return List.of();
        }

        // Comprobar si hay un '.' justo antes o '(' justo despues en la misma linea
        int wordStart = offset;
        while (wordStart > 0 && Character.isJavaIdentifierPart(source.charAt(wordStart - 1))) {
            wordStart--;
        }
        int wordEnd = offset;
        while (wordEnd < source.length() && Character.isJavaIdentifierPart(source.charAt(wordEnd))) {
            wordEnd++;
        }

        ScopeContext ctx = new ScopeContext(fs, fs.packageName(),
                fs.types().isEmpty() ? null : fs.types().get(0), Map.of());

        int p = wordEnd;
        while (p < source.length() && source.charAt(p) == ' ') {
            p++;
        }
        if (p < source.length() && source.charAt(p) == '(') {
            int argCount = countCallArgs(source, p);
            List<RankedCandidate> ranked = new ArrayList<>();
            addHeuristicMethods(word, argCount, ctx, 0, ranked, new HashSet<>());
            return finalizeRanked(ranked);
        }

        List<DefinitionCandidate> types = resolveTypeCandidates(word, ctx);
        if (!types.isEmpty()) {
            return types;
        }
        List<DefinitionCandidate> fields = new ArrayList<>();
        for (FieldSymbol f : store.fieldsByName(word)) {
            fields.add(toCandidate(f));
        }
        return fields;
    }

    private static int countCallArgs(String source, int openParenIdx) {
        int depth = 0;
        int commas = 0;
        boolean hasToken = false;
        for (int i = openParenIdx + 1; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
                hasToken = true;
            } else if (c == ')' && depth == 0) {
                return hasToken ? commas + 1 : 0;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (c == ',' && depth == 0) {
                commas++;
            } else if (!Character.isWhitespace(c)) {
                hasToken = true;
            }
        }
        return -1;
    }

    private static String identifierAt(String source, int offset) {
        if (source.isEmpty()) {
            return "";
        }
        int idx = Math.min(offset, source.length() - 1);
        if (!Character.isJavaIdentifierPart(source.charAt(idx))) {
            if (idx > 0 && Character.isJavaIdentifierPart(source.charAt(idx - 1))) {
                idx--;
            } else {
                return "";
            }
        }
        int start = idx;
        while (start > 0 && Character.isJavaIdentifierPart(source.charAt(start - 1))) {
            start--;
        }
        int end = idx + 1;
        while (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end))) {
            end++;
        }
        return source.substring(start, end);
    }

    private static boolean isInsideAnnotationType(TreePath path) {
        for (TreePath cur = path; cur != null; cur = cur.getParentPath()) {
            TreePath parent = cur.getParentPath();
            if (parent != null && parent.getLeaf() instanceof AnnotationTree ann
                    && ann.getAnnotationType() == cur.getLeaf()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTypePosition(TreePath path) {
        TreePath parentPath = path.getParentPath();
        if (parentPath == null) {
            return false;
        }
        Tree leaf = path.getLeaf();
        Tree parent = parentPath.getLeaf();

        return switch (parent) {
            case VariableTree vt when vt.getType() == leaf -> true;
            case MethodTree mt when mt.getReturnType() == leaf -> true;
            case ParameterizedTypeTree _ -> true;
            case NewClassTree nc when nc.getIdentifier() == leaf -> true;
            case ClassTree ct when ct.getExtendsClause() == leaf || ct.getImplementsClause().contains(leaf) -> true;
            case TypeCastTree tc when tc.getType() == leaf -> true;
            case InstanceOfTree io when io.getType() == leaf -> true;
            case MemberSelectTree ms when ms.getExpression() == leaf -> isTypePosition(parentPath);
            default -> false;
        };
    }

    private static String extractTypeTextAtLeaf(TreePath path) {
        Tree leaf = path.getLeaf();
        TreePath parentPath = path.getParentPath();
        if (parentPath != null && parentPath.getLeaf() instanceof MemberSelectTree ms
                && isTypePosition(parentPath)) {
            return ms.toString();
        }
        if (parentPath != null && parentPath.getLeaf() instanceof NewClassTree nc
                && nc.getEnclosingExpression() != null && nc.getIdentifier() == leaf) {
            // Caso `order.new Summary()`: devolver solo Summary si el enclosing es instancia
            return JavaSourceParser.baseTypeName(leaf);
        }
        return JavaSourceParser.baseTypeName(leaf);
    }

    private static String extractQualifiedText(Tree leaf, Tree parent) {
        if (parent instanceof MemberSelectTree ms) {
            return ms.toString();
        }
        return leaf.toString();
    }

    private static <T extends Tree> T findAncestor(TreePath path, Class<T> type) {
        for (TreePath cur = path; cur != null; cur = cur.getParentPath()) {
            if (type.isInstance(cur.getLeaf())) {
                return type.cast(cur.getLeaf());
            }
        }
        return null;
    }

    private static boolean isThisIdentifier(ExpressionTree expr) {
        return expr instanceof IdentifierTree id && "this".equals(id.getName().toString());
    }

    private static boolean isSuperIdentifier(ExpressionTree expr) {
        return expr instanceof IdentifierTree id && "super".equals(id.getName().toString());
    }

    private static boolean isJavaLangType(String simpleName) {
        if (simpleName.isEmpty() || !Character.isUpperCase(simpleName.charAt(0))) {
            return false;
        }
        return JAVA_LANG_TYPES.computeIfAbsent(simpleName, DefinitionResolver::existsInJavaLang);
    }

    private static boolean existsInJavaLang(String simpleName) {
        try {
            Class.forName("java.lang." + simpleName, false, Object.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static String stripGenerics(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        int lt = s.indexOf('<');
        if (lt >= 0) {
            s = s.substring(0, lt).trim();
        }
        while (s.endsWith("[]")) {
            s = s.substring(0, s.length() - 2).trim();
        }
        return s;
    }

    private static boolean isInAnyPackage(String ownerQualified, Set<String> pkgs) {
        return pkgs.contains(packageOfOwner(ownerQualified));
    }

    private static String packageOfOwner(String ownerQualified) {
        int dot = ownerQualified.lastIndexOf('.');
        return dot >= 0 ? ownerQualified.substring(0, dot) : "";
    }

    private static List<DefinitionCandidate> typesToCandidates(List<TypeSymbol> types) {
        List<DefinitionCandidate> out = new ArrayList<>(types.size());
        for (TypeSymbol t : types) {
            out.add(toCandidate(t));
        }
        return out;
    }

    private static DefinitionCandidate toCandidate(TypeSymbol t) {
        return new DefinitionCandidate(t.file(), t.line(), t.qualifiedName(),
                DefinitionCandidate.Kind.TYPE, t.kind().name().toLowerCase() + " " + t.qualifiedName());
    }

    private static DefinitionCandidate toCandidate(MethodSymbol m) {
        return new DefinitionCandidate(m.file(), m.startLine(), m.qualifiedName(),
                DefinitionCandidate.Kind.METHOD, m.signature());
    }

    private static DefinitionCandidate toCandidate(FieldSymbol f) {
        String sig = f.type().isEmpty() ? f.name() : f.type() + " " + f.name();
        return new DefinitionCandidate(f.file(), f.line(), f.ownerQualifiedName() + "." + f.name(),
                DefinitionCandidate.Kind.FIELD, sig);
    }

    private static List<DefinitionCandidate> finalizeRanked(List<RankedCandidate> ranked) {
        ranked.sort(Comparator.comparingInt(RankedCandidate::rank)
                .thenComparingInt(RankedCandidate::tieBreaker)
                .thenComparing(rc -> rc.candidate().qualifiedName()));
        List<DefinitionCandidate> out = new ArrayList<>(ranked.size());
        for (RankedCandidate rc : ranked) {
            out.add(rc.candidate());
        }
        return dedup(out);
    }

    private static List<DefinitionCandidate> dedup(List<DefinitionCandidate> list) {
        Map<String, DefinitionCandidate> seen = new LinkedHashMap<>();
        for (DefinitionCandidate dc : list) {
            String key = dc.kind() + "|" + dc.file() + "|" + dc.line() + "|" + dc.qualifiedName() + "|" + dc.signature();
            seen.putIfAbsent(key, dc);
        }
        return List.copyOf(seen.values());
    }
}
