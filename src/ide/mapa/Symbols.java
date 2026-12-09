package ide.mapa;

import ide.nav.FieldSymbol;
import ide.nav.FileOutline;
import ide.nav.JavaIndex;
import ide.nav.MethodSymbol;
import ide.nav.TypeSymbol;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Metodos y tipos de los ficheros del mapa, con su busqueda por nombre y su forma de escribirlos.
 */
final class Symbols {

    private final List<MethodSymbol> methods = new ArrayList<>();
    private final Map<String, TypeSymbol> typesByQualifiedName = new HashMap<>();
    private final Map<String, List<TypeSymbol>> typesBySimpleName = new HashMap<>();
    private final Map<String, String> packageByOwner = new HashMap<>();
    /** Es una constante {@code static final}, pero no dice nada de la clase. */
    private static final String SERIAL_VERSION_UID = "serialVersionUID";

    private final Map<String, List<String>> constantsByOwner = new HashMap<>();

    Symbols(JavaIndex index) {
        for (Path file : index.indexedFiles()) {
            FileOutline outline = index.outline(file);
            for (TypeSymbol type : outline.types()) {
                typesByQualifiedName.put(type.qualifiedName(), type);
                typesBySimpleName.computeIfAbsent(type.simpleName(), k -> new ArrayList<>()).add(type);
                packageByOwner.put(type.qualifiedName(), type.packageName());
            }
            for (MethodSymbol method : outline.methods()) {
                if (!method.constructor()) {
                    methods.add(method);
                }
            }
            for (FieldSymbol field : outline.fields()) {
                if (field.constant() && !SERIAL_VERSION_UID.equals(field.name())) {
                    constantsByOwner.computeIfAbsent(field.ownerQualifiedName(), k -> new ArrayList<>()).add(field.name());
                }
            }
        }
        methods.sort(BY_LOCATION);
    }

    static final Comparator<MethodSymbol> BY_LOCATION = Comparator
            .comparing((MethodSymbol m) -> path(m.file()))
            .thenComparingInt(MethodSymbol::startLine)
            .thenComparing(MethodSymbol::name);

    static String path(Path file) {
        return file.toString().replace('\\', '/');
    }

    /** Metodos que nombra {@code Clase.metodo}, {@code Clase.metodo/n} o solo {@code metodo}; vacio si no hay ninguno. */
    List<MethodSymbol> find(String spec) {
        String text = spec.trim();
        int paren = text.indexOf('(');
        if (paren >= 0) {
            text = text.substring(0, paren);
        }
        int arity = -1;
        int slash = text.lastIndexOf('/');
        if (slash >= 0) {
            try {
                arity = Integer.parseInt(text.substring(slash + 1));
            } catch (NumberFormatException e) {
                return List.of();
            }
            text = text.substring(0, slash);
        }
        int dot = text.lastIndexOf('.');
        String owner = dot >= 0 ? text.substring(0, dot) : "";
        String name = dot >= 0 ? text.substring(dot + 1) : text;
        List<MethodSymbol> found = new ArrayList<>();
        for (MethodSymbol m : methods) {
            if (m.name().equals(name) && (arity < 0 || m.parameterCount() == arity) && isOwnedBy(m, owner)) {
                found.add(m);
            }
        }
        return found;
    }

    private static boolean isOwnedBy(MethodSymbol m, String owner) {
        return owner.isEmpty()
                || m.ownerQualifiedName().equals(owner)
                || m.ownerQualifiedName().endsWith("." + owner);
    }

    List<MethodSymbol> methodsIn(Path file) {
        return methods.stream().filter(m -> m.file().equals(file)).toList();
    }

    List<MethodSymbol> methodsNamed(String name) {
        return methods.stream().filter(m -> m.name().equals(name)).toList();
    }

    List<MethodSymbol> allMethods() {
        return methods;
    }

    List<TypeSymbol> typesNamed(String simpleName) {
        return typesBySimpleName.getOrDefault(simpleName, List.of());
    }

    TypeSymbol typeOf(MethodSymbol method) {
        return typesByQualifiedName.get(method.ownerQualifiedName());
    }

    /** Nombres de las constantes {@code static final} (y las de enums e interfaces) de un tipo, en orden de declaracion. */
    List<String> constantsOf(TypeSymbol type) {
        return constantsByOwner.getOrDefault(type.qualifiedName(), List.of());
    }

    /** {@code Clase.metodo/nParams}; la clase lleva su clase externa si es interna, sin el paquete. */
    String label(MethodSymbol method) {
        return ownerLabel(method.ownerQualifiedName()) + "." + method.name() + "/" + method.parameterCount();
    }

    String ownerLabel(String ownerQualifiedName) {
        String pkg = packageByOwner.getOrDefault(ownerQualifiedName, "");
        return pkg.isEmpty() ? ownerQualifiedName : ownerQualifiedName.substring(pkg.length() + 1);
    }

    static String location(MethodSymbol method) {
        return path(method.file()) + ":" + method.startLine();
    }
}
