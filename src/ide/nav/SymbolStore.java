package ide.nav;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Almacen en memoria de simbolos por fichero, sin retener arboles AST.
 */
public final class SymbolStore {

    private final Map<Path, FileSymbols> files = new HashMap<>();
    private final Map<String, List<TypeSymbol>> typesBySimpleName = new HashMap<>();
    private final Map<String, List<TypeSymbol>> typesByQualifiedName = new HashMap<>();
    private final Map<String, List<MethodSymbol>> methodsByName = new HashMap<>();
    private final Map<String, List<MethodSymbol>> methodsByOwner = new HashMap<>();
    private final Map<String, List<FieldSymbol>> fieldsByName = new HashMap<>();
    private final Map<String, List<FieldSymbol>> fieldsByOwner = new HashMap<>();

    public FileSymbols fileSymbols(Path relFile) {
        return files.get(relFile);
    }

    public Set<Path> indexedFiles() {
        return Set.copyOf(files.keySet());
    }

    public boolean containsFile(Path relFile) {
        return files.containsKey(relFile);
    }

    public void put(FileSymbols next) {
        Path key = next.file();
        if (files.containsKey(key)) {
            remove(key);
        }
        files.put(key, next);
        for (TypeSymbol t : next.types()) {
            typesBySimpleName.computeIfAbsent(t.simpleName(), k -> new ArrayList<>()).add(t);
            typesByQualifiedName.computeIfAbsent(t.qualifiedName(), k -> new ArrayList<>()).add(t);
        }
        for (MethodSymbol m : next.methods()) {
            methodsByName.computeIfAbsent(m.name(), k -> new ArrayList<>()).add(m);
            methodsByOwner.computeIfAbsent(m.ownerQualifiedName(), k -> new ArrayList<>()).add(m);
        }
        for (FieldSymbol f : next.fields()) {
            fieldsByName.computeIfAbsent(f.name(), k -> new ArrayList<>()).add(f);
            fieldsByOwner.computeIfAbsent(f.ownerQualifiedName(), k -> new ArrayList<>()).add(f);
        }
    }

    public void remove(Path relFile) {
        FileSymbols prev = files.remove(relFile);
        if (prev == null) {
            return;
        }
        for (TypeSymbol t : prev.types()) {
            removeFromBucket(typesBySimpleName, t.simpleName(), t);
            removeFromBucket(typesByQualifiedName, t.qualifiedName(), t);
        }
        for (MethodSymbol m : prev.methods()) {
            removeFromBucket(methodsByName, m.name(), m);
            removeFromBucket(methodsByOwner, m.ownerQualifiedName(), m);
        }
        for (FieldSymbol f : prev.fields()) {
            removeFromBucket(fieldsByName, f.name(), f);
            removeFromBucket(fieldsByOwner, f.ownerQualifiedName(), f);
        }
    }

    public FileOutline outline(Path relFile) {
        FileSymbols fs = files.get(relFile);
        if (fs == null) {
            return new FileOutline(relFile, "", List.of(), List.of(), List.of());
        }
        List<TypeSymbol> sortedTypes = new ArrayList<>(fs.types());
        sortedTypes.sort(Comparator.comparingInt(TypeSymbol::line).thenComparing(TypeSymbol::qualifiedName));
        List<MethodSymbol> sortedMethods = new ArrayList<>(fs.methods());
        sortedMethods.sort(Comparator.comparingInt(MethodSymbol::startLine).thenComparing(MethodSymbol::name));
        List<FieldSymbol> sortedFields = new ArrayList<>(fs.fields());
        sortedFields.sort(Comparator.comparingInt(FieldSymbol::line).thenComparing(FieldSymbol::name));
        return new FileOutline(relFile, fs.packageName(), List.copyOf(sortedTypes),
                List.copyOf(sortedMethods), List.copyOf(sortedFields));
    }

    public List<TypeSymbol> typesBySimpleName(String simpleName) {
        return typesBySimpleName.getOrDefault(simpleName, List.of());
    }

    public List<TypeSymbol> typesByQualifiedName(String qualifiedName) {
        return typesByQualifiedName.getOrDefault(qualifiedName, List.of());
    }

    public List<MethodSymbol> methodsByOwner(String ownerQualifiedName) {
        return methodsByOwner.getOrDefault(ownerQualifiedName, List.of());
    }

    public List<MethodSymbol> methodsByName(String name) {
        return methodsByName.getOrDefault(name, List.of());
    }

    public List<FieldSymbol> fieldsByOwner(String ownerQualifiedName) {
        return fieldsByOwner.getOrDefault(ownerQualifiedName, List.of());
    }

    public List<FieldSymbol> fieldsByName(String name) {
        return fieldsByName.getOrDefault(name, List.of());
    }

    public List<TypeSymbol> findType(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String q = query.trim();
        String qLower = q.toLowerCase(Locale.ROOT);
        boolean hasDot = q.indexOf('.') >= 0;

        record ScoredType(TypeSymbol type, int score) {}
        List<ScoredType> matches = new ArrayList<>();
        for (List<TypeSymbol> bucket : typesByQualifiedName.values()) {
            for (TypeSymbol t : bucket) {
                int score = scoreType(t, q, qLower, hasDot);
                if (score >= 0) {
                    matches.add(new ScoredType(t, score));
                }
            }
        }
        matches.sort(Comparator.comparingInt(ScoredType::score)
                .thenComparing(st -> st.type().simpleName())
                .thenComparing(st -> st.type().qualifiedName()));

        List<TypeSymbol> result = new ArrayList<>(matches.size());
        for (ScoredType st : matches) {
            result.add(st.type());
        }
        return result;
    }

    public List<MethodSymbol> findMethod(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String q = query.trim();
        int lastDot = q.lastIndexOf('.');
        String ownerQuery = lastDot >= 0 ? q.substring(0, lastDot) : "";
        String methodQuery = lastDot >= 0 ? q.substring(lastDot + 1) : q;
        String methodLower = methodQuery.toLowerCase(Locale.ROOT);
        String ownerLower = ownerQuery.toLowerCase(Locale.ROOT);

        record ScoredMethod(MethodSymbol method, int score) {}
        List<ScoredMethod> matches = new ArrayList<>();
        Set<MethodSymbol> visited = new LinkedHashSet<>();
        for (List<MethodSymbol> bucket : methodsByName.values()) {
            for (MethodSymbol m : bucket) {
                if (!visited.add(m)) {
                    continue;
                }
                int score = scoreMethod(m, ownerQuery, ownerLower, methodQuery, methodLower);
                if (score >= 0) {
                    matches.add(new ScoredMethod(m, score));
                }
            }
        }
        matches.sort(Comparator.comparingInt(ScoredMethod::score)
                .thenComparing(sm -> sm.method().name())
                .thenComparing(sm -> sm.method().ownerQualifiedName())
                .thenComparingInt(sm -> sm.method().parameterCount()));

        List<MethodSymbol> result = new ArrayList<>(matches.size());
        for (ScoredMethod sm : matches) {
            result.add(sm.method());
        }
        return result;
    }

    private static int scoreType(TypeSymbol t, String q, String qLower, boolean hasDot) {
        String simple = t.simpleName();
        String qual = t.qualifiedName();
        String simpleLower = simple.toLowerCase(Locale.ROOT);
        String qualLower = qual.toLowerCase(Locale.ROOT);

        if (qual.equals(q)) {
            return 0;
        }
        if (simple.equals(q)) {
            return 1;
        }
        if (hasDot && qual.endsWith("." + q)) {
            return 2;
        }
        if (qualLower.equals(qLower)) {
            return 3;
        }
        if (simpleLower.equals(qLower)) {
            return 4;
        }
        if (simple.startsWith(q)) {
            return 5;
        }
        if (simpleLower.startsWith(qLower)) {
            return 6;
        }
        if (hasDot && qualLower.startsWith(qLower)) {
            return 7;
        }
        if (!hasDot && qualLower.startsWith(qLower)) {
            return 8;
        }
        return -1;
    }

    private static int scoreMethod(
            MethodSymbol m,
            String ownerQuery,
            String ownerLower,
            String methodQuery,
            String methodLower) {

        String name = m.name();
        String nameLower = name.toLowerCase(Locale.ROOT);

        int methodScore;
        if (methodQuery.isEmpty()) {
            methodScore = 3;
        } else if (name.equals(methodQuery)) {
            methodScore = 0;
        } else if (nameLower.equals(methodLower)) {
            methodScore = 1;
        } else if (name.startsWith(methodQuery)) {
            methodScore = 2;
        } else if (nameLower.startsWith(methodLower)) {
            methodScore = 3;
        } else {
            return -1;
        }

        if (ownerQuery.isEmpty()) {
            return methodScore;
        }

        String ownerQual = m.ownerQualifiedName();
        String ownerSimple = m.ownerSimpleName();
        int ownerScore;
        if (ownerQual.equals(ownerQuery)) {
            ownerScore = 0;
        } else if (ownerSimple.equals(ownerQuery) || ownerQual.endsWith("." + ownerQuery)) {
            ownerScore = 1;
        } else if (ownerSimple.toLowerCase(Locale.ROOT).equals(ownerLower)) {
            ownerScore = 2;
        } else if (ownerSimple.toLowerCase(Locale.ROOT).startsWith(ownerLower)
                || ownerQual.toLowerCase(Locale.ROOT).startsWith(ownerLower)) {
            ownerScore = 3;
        } else {
            return -1;
        }

        return ownerScore * 10 + methodScore;
    }

    private static <T> void removeFromBucket(Map<String, List<T>> map, String key, T item) {
        List<T> list = map.get(key);
        if (list == null) {
            return;
        }
        list.remove(item);
        if (list.isEmpty()) {
            map.remove(key);
        }
    }
}
