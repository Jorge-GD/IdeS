package ide.nav;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;

import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticListener;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.Writer;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Analiza ficheros .java usando JavacTask.parse() por lotes pequenos sin retener arboles AST.
 */
public final class JavaSourceParser {

    private static final int BATCH_SIZE = 64;
    private final JavaCompiler compiler;
    private final int javaLevel;

    public record ParseRequest(Path relativePath, Path absolutePath, FileTime lastModified, long size) {}

    public record ParsedFile(
            String source,
            int[] lineStarts,
            CompilationUnitTree unit,
            SourcePositions positions) {}

    public JavaSourceParser(int javaLevel) {
        this.compiler = ToolProvider.getSystemJavaCompiler();
        if (this.compiler == null) {
            throw new IllegalStateException("No hay compilador Java disponible (jdk.compiler)");
        }
        this.javaLevel = JavaLevelResolver.normalize(javaLevel);
    }

    public List<FileSymbols> parseBatch(List<ParseRequest> requests) throws IOException {
        if (requests.isEmpty()) {
            return List.of();
        }
        List<FileSymbols> all = new ArrayList<>(requests.size());
        for (int i = 0; i < requests.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, requests.size());
            List<ParseRequest> slice = requests.subList(i, end);
            all.addAll(parseSliceWithFallback(slice));
        }
        return all;
    }

    public ParsedFile parseSingle(Path absolutePath) throws IOException {
        String source = readUtf8Safe(absolutePath);
        int[] lineStarts = buildLineStarts(source);
        JavaFileObject jfo = new InMemoryJavaFile(absolutePath.toUri(), source);
        List<String> options = compilerOptions();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(
                    Writer.nullWriter(), fm, diag -> {}, options, null, List.of(jfo));
            Iterable<? extends CompilationUnitTree> units = task.parse();
            CompilationUnitTree unit = units.iterator().next();
            SourcePositions positions = Trees.instance(task).getSourcePositions();
            return new ParsedFile(source, lineStarts, unit, positions);
        }
    }

    private List<FileSymbols> parseSliceWithFallback(List<ParseRequest> slice) throws IOException {
        try {
            return parseSlice(slice);
        } catch (RuntimeException e) {
            if (slice.size() == 1) {
                ParseRequest req = slice.get(0);
                return List.of(new FileSymbols(
                        req.relativePath(), req.lastModified(), req.size(),
                        "", List.of(), List.of(), List.of(), List.of(), List.of(), 1));
            }
            List<FileSymbols> recovered = new ArrayList<>(slice.size());
            for (ParseRequest req : slice) {
                recovered.addAll(parseSliceWithFallback(List.of(req)));
            }
            return recovered;
        }
    }

    private List<FileSymbols> parseSlice(List<ParseRequest> slice) throws IOException {
        List<InMemoryJavaFile> files = new ArrayList<>(slice.size());
        Map<URI, ParseRequest> byUri = new HashMap<>(slice.size() * 2);
        Map<URI, String> sourcesByUri = new HashMap<>(slice.size() * 2);
        for (ParseRequest req : slice) {
            String src = readUtf8Safe(req.absolutePath());
            URI uri = req.absolutePath().toUri();
            files.add(new InMemoryJavaFile(uri, src));
            byUri.put(uri, req);
            sourcesByUri.put(uri, src);
        }

        Map<URI, Integer> errorCounts = new HashMap<>();
        DiagnosticListener<JavaFileObject> listener = diag -> {
            if (diag.getKind() == Diagnostic.Kind.ERROR && diag.getSource() != null) {
                errorCounts.merge(diag.getSource().toUri(), 1, Integer::sum);
            }
        };

        List<FileSymbols> results = new ArrayList<>(slice.size());
        List<String> options = compilerOptions();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(listener, null, StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(
                    Writer.nullWriter(), fm, listener, options, null, files);
            SourcePositions positions = Trees.instance(task).getSourcePositions();
            Iterable<? extends CompilationUnitTree> units = task.parse();
            for (CompilationUnitTree unit : units) {
                URI uri = unit.getSourceFile().toUri();
                ParseRequest req = byUri.get(uri);
                String src = sourcesByUri.get(uri);
                int errors = errorCounts.getOrDefault(uri, 0);
                results.add(extractSymbols(req, src, unit, positions, errors));
            }
        }
        return results;
    }

    private List<String> compilerOptions() {
        return List.of("--source", Integer.toString(javaLevel), "-proc:none", "-Xlint:none");
    }

    private static FileSymbols extractSymbols(
            ParseRequest req,
            String source,
            CompilationUnitTree unit,
            SourcePositions positions,
            int errorCount) {

        int[] lineStarts = buildLineStarts(source);
        String pkg = unit.getPackageName() != null ? unit.getPackageName().toString() : "";

        List<String> imports = new ArrayList<>();
        List<String> staticImports = new ArrayList<>();
        for (ImportTree imp : unit.getImports()) {
            String qid = imp.getQualifiedIdentifier() != null ? imp.getQualifiedIdentifier().toString() : "";
            if (qid.isEmpty()) {
                continue;
            }
            if (imp.isStatic()) {
                staticImports.add(qid);
            } else {
                imports.add(qid);
            }
        }

        List<TypeSymbol> types = new ArrayList<>();
        List<MethodSymbol> methods = new ArrayList<>();
        List<FieldSymbol> fields = new ArrayList<>();

        for (Tree decl : unit.getTypeDecls()) {
            if (decl instanceof ClassTree ct) {
                extractClass(req.relativePath(), source, lineStarts, unit, positions, pkg, "", ct, types, methods, fields);
            }
        }

        return new FileSymbols(
                req.relativePath(),
                req.lastModified(),
                req.size(),
                pkg,
                List.copyOf(imports),
                List.copyOf(staticImports),
                List.copyOf(types),
                List.copyOf(methods),
                List.copyOf(fields),
                errorCount);
    }

    private static void extractClass(
            Path relFile,
            String source,
            int[] lineStarts,
            CompilationUnitTree unit,
            SourcePositions positions,
            String pkg,
            String enclosingQualified,
            ClassTree ct,
            List<TypeSymbol> types,
            List<MethodSymbol> methods,
            List<FieldSymbol> fields) {

        String simpleName = ct.getSimpleName() != null ? ct.getSimpleName().toString() : "";
        if (simpleName.isEmpty() || "<error>".equals(simpleName)) {
            return;
        }
        long startPos = positions.getStartPosition(unit, ct);
        long endPos = positions.getEndPosition(unit, ct);
        if (startPos < 0) {
            return;
        }

        String qualifiedName = enclosingQualified.isEmpty()
                ? (pkg.isEmpty() ? simpleName : pkg + "." + simpleName)
                : enclosingQualified + "." + simpleName;

        TypeKind kind = mapKind(ct.getKind());
        List<String> supertypes = extractSupertypes(ct);
        List<String> typeAnnotations = extractAnnotations(ct.getModifiers().getAnnotations());
        int startLine = lineAt(lineStarts, startPos);
        int endLine = endPos >= startPos ? lineAt(lineStarts, endPos) : startLine;

        types.add(new TypeSymbol(
                simpleName,
                qualifiedName,
                kind,
                pkg,
                enclosingQualified,
                supertypes,
                typeAnnotations,
                relFile,
                startLine,
                endLine));

        for (Tree member : ct.getMembers()) {
            if (member instanceof ClassTree nested) {
                extractClass(relFile, source, lineStarts, unit, positions, pkg, qualifiedName, nested, types, methods, fields);
            } else if (member instanceof MethodTree mt) {
                MethodSymbol ms = extractMethod(relFile, source, lineStarts, unit, positions, qualifiedName, simpleName, kind, mt);
                if (ms != null) {
                    methods.add(ms);
                }
            } else if (member instanceof VariableTree vt) {
                FieldSymbol fs = extractField(relFile, source, lineStarts, unit, positions, qualifiedName, kind, vt);
                if (fs != null) {
                    fields.add(fs);
                }
            }
        }
    }

    private static MethodSymbol extractMethod(
            Path relFile,
            String source,
            int[] lineStarts,
            CompilationUnitTree unit,
            SourcePositions positions,
            String ownerQualified,
            String ownerSimple,
            TypeKind ownerKind,
            MethodTree mt) {

        String rawName = mt.getName() != null ? mt.getName().toString() : "";
        if (rawName.isEmpty() || "<error>".equals(rawName)) {
            return null;
        }
        long startPos = positions.getStartPosition(unit, mt);
        long endPos = positions.getEndPosition(unit, mt);
        if (startPos < 0) {
            return null;
        }

        boolean isConstructor = mt.getReturnType() == null;
        String name = isConstructor ? ownerSimple : rawName;
        String returnType = isConstructor ? "" : sliceTree(source, unit, positions, mt.getReturnType());

        List<String> params = new ArrayList<>(mt.getParameters().size());
        boolean varargs = false;
        List<? extends VariableTree> paramTrees = mt.getParameters();
        for (int i = 0; i < paramTrees.size(); i++) {
            VariableTree param = paramTrees.get(i);
            String paramText = extractParameterText(source, unit, positions, param);
            if (!paramText.isEmpty()) {
                params.add(paramText);
                if (i == paramTrees.size() - 1 && paramText.contains("...")) {
                    varargs = true;
                }
            }
        }

        // Compact record constructor without explicit parentheses: avoid duplicating header line if synthetic
        if (isConstructor && ownerKind == TypeKind.RECORD && params.isEmpty() && endPos < startPos) {
            return null;
        }

        int startLine = lineAt(lineStarts, startPos);
        int endLine = endPos >= startPos ? lineAt(lineStarts, endPos) : startLine;
        List<String> annotations = extractAnnotations(mt.getModifiers().getAnnotations());

        return new MethodSymbol(
                name,
                ownerQualified,
                List.copyOf(params),
                returnType,
                varargs,
                isConstructor,
                annotations,
                relFile,
                startLine,
                endLine);
    }

    private static FieldSymbol extractField(
            Path relFile,
            String source,
            int[] lineStarts,
            CompilationUnitTree unit,
            SourcePositions positions,
            String ownerQualified,
            TypeKind ownerKind,
            VariableTree vt) {

        String name = vt.getName() != null ? vt.getName().toString() : "";
        if (name.isEmpty() || "<error>".equals(name)) {
            return null;
        }
        long startPos = positions.getStartPosition(unit, vt);
        if (startPos < 0) {
            return null;
        }
        String type = vt.getType() != null ? sliceTree(source, unit, positions, vt.getType()) : "";
        List<String> annotations = extractAnnotations(vt.getModifiers().getAnnotations());
        int line = lineAt(lineStarts, startPos);
        Set<Modifier> flags = vt.getModifiers().getFlags();
        boolean implicitConstant = ownerKind == TypeKind.INTERFACE || ownerKind == TypeKind.ANNOTATION;
        boolean constant = implicitConstant || (flags.contains(Modifier.STATIC) && flags.contains(Modifier.FINAL));
        return new FieldSymbol(name, ownerQualified, type, annotations, relFile, line, constant);
    }

    private static String extractParameterText(
            String source,
            CompilationUnitTree unit,
            SourcePositions positions,
            VariableTree param) {
        String raw = sliceTree(source, unit, positions, param);
        if (!raw.isEmpty()) {
            return collapseWhitespace(raw);
        }
        String type = param.getType() != null ? param.getType().toString() : "";
        String name = param.getName() != null ? param.getName().toString() : "";
        return collapseWhitespace((type + " " + name).trim());
    }

    private static List<String> extractSupertypes(ClassTree ct) {
        List<String> supertypes = new ArrayList<>();
        if (ct.getExtendsClause() != null) {
            String base = baseTypeName(ct.getExtendsClause());
            if (!base.isEmpty()) {
                supertypes.add(base);
            }
        }
        for (Tree impl : ct.getImplementsClause()) {
            String base = baseTypeName(impl);
            if (!base.isEmpty()) {
                supertypes.add(base);
            }
        }
        return List.copyOf(supertypes);
    }

    private static List<String> extractAnnotations(List<? extends AnnotationTree> trees) {
        if (trees == null || trees.isEmpty()) {
            return List.of();
        }
        List<String> names = new ArrayList<>(trees.size());
        for (AnnotationTree ann : trees) {
            Tree typeTree = ann.getAnnotationType();
            if (typeTree != null) {
                String raw = typeTree.toString();
                int dot = raw.lastIndexOf('.');
                names.add(dot >= 0 ? raw.substring(dot + 1) : raw);
            }
        }
        return List.copyOf(names);
    }

    public static String baseTypeName(Tree typeTree) {
        if (typeTree == null) {
            return "";
        }
        if (typeTree instanceof ParameterizedTypeTree pt) {
            return baseTypeName(pt.getType());
        }
        String raw = typeTree.toString();
        int lt = raw.indexOf('<');
        if (lt >= 0) {
            raw = raw.substring(0, lt);
        }
        return raw.trim();
    }

    private static TypeKind mapKind(Tree.Kind kind) {
        return switch (kind) {
            case INTERFACE -> TypeKind.INTERFACE;
            case ENUM -> TypeKind.ENUM;
            case RECORD -> TypeKind.RECORD;
            case ANNOTATION_TYPE -> TypeKind.ANNOTATION;
            default -> TypeKind.CLASS;
        };
    }

    private static String sliceTree(
            String source,
            CompilationUnitTree unit,
            SourcePositions positions,
            Tree tree) {
        if (tree == null) {
            return "";
        }
        long start = positions.getStartPosition(unit, tree);
        long end = positions.getEndPosition(unit, tree);
        if (start >= 0 && end >= start && end <= source.length()) {
            return collapseWhitespace(source.substring((int) start, (int) end));
        }
        return collapseWhitespace(tree.toString());
    }

    private static String collapseWhitespace(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        boolean prevSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!prevSpace && sb.length() > 0) {
                    sb.append(' ');
                }
                prevSpace = true;
            } else {
                sb.append(c);
                prevSpace = false;
            }
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == ' ') {
            sb.setLength(len - 1);
        }
        return sb.toString();
    }

    public static int[] buildLineStarts(String source) {
        int[] starts = new int[64];
        int count = 0;
        starts[count++] = 0;
        int len = source.length();
        for (int i = 0; i < len; i++) {
            char c = source.charAt(i);
            if (c == '\r') {
                if (i + 1 < len && source.charAt(i + 1) == '\n') {
                    i++;
                }
                if (count == starts.length) {
                    starts = Arrays.copyOf(starts, starts.length * 2);
                }
                starts[count++] = i + 1;
            } else if (c == '\n') {
                if (count == starts.length) {
                    starts = Arrays.copyOf(starts, starts.length * 2);
                }
                starts[count++] = i + 1;
            }
        }
        return Arrays.copyOf(starts, count);
    }

    public static int lineAt(int[] lineStarts, long offset) {
        if (offset <= 0 || lineStarts.length == 0) {
            return 1;
        }
        int target = (int) Math.min(offset, Integer.MAX_VALUE);
        int idx = Arrays.binarySearch(lineStarts, target);
        if (idx >= 0) {
            return idx + 1;
        }
        return -idx - 1;
    }

    public static int offsetAt(String source, int[] lineStarts, int line, int column) {
        if (lineStarts.length == 0 || source.isEmpty()) {
            return 0;
        }
        int lineIdx = Math.max(0, Math.min(line - 1, lineStarts.length - 1));
        int start = lineStarts[lineIdx];
        int end = (lineIdx + 1 < lineStarts.length) ? lineStarts[lineIdx + 1] : source.length();
        while (end > start && (source.charAt(end - 1) == '\n' || source.charAt(end - 1) == '\r')) {
            end--;
        }
        int colOffset = Math.max(0, column - 1);
        return Math.min(start + colOffset, end);
    }

    private static String readUtf8Safe(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        }
    }

    private static final class InMemoryJavaFile extends SimpleJavaFileObject {
        private final String content;

        InMemoryJavaFile(URI uri, String content) {
            super(uri, Kind.SOURCE);
            this.content = content;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return content;
        }
    }
}
