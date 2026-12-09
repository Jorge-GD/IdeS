package ide.mapa;

import ide.nav.MethodSymbol;
import ide.nav.TypeSymbol;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resumen del grafo de llamadas para el prompt: los metodos y las clases que nombra una instruccion. De cada
 * metodo, sus llamadores y llamados; de cada clase, donde esta y sus constantes. Cabe en un presupuesto de
 * tokens (caracteres / 4).
 */
final class Ficha {

    enum Format { F1, F2 }

    /** El texto de la ficha, los ficheros de {@code src/main} que salen en el y cuantos bloques lleva. */
    record Result(String text, List<String> files, int blocks) {}

    static final int DEFAULT_BUDGET_TOKENS = 1000;
    private static final int CHARS_PER_TOKEN = 4;
    /** Un nombre de metodo suelto que existe en mas clases que estas es demasiado comun para nombrar algo. */
    private static final int MAX_OWNERS_FOR_BARE_METHOD = 3;
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private record Mention(MethodSymbol method, TypeSymbol type) {}

    /** Lo que sale de un bloque: sus lineas y los metodos o clases cuyo nombre aparece en ellas. */
    private record Rendered(String text, List<String> files) {}

    private final Symbols symbols;
    private final CallGraph graph;

    Ficha(Symbols symbols, CallGraph graph) {
        this.symbols = symbols;
        this.graph = graph;
    }

    Result build(String instruction, int budgetTokens, Format format) {
        int budget = budgetTokens * CHARS_PER_TOKEN;
        StringBuilder text = new StringBuilder();
        Set<String> files = new LinkedHashSet<>();
        Set<String> printedEdges = new HashSet<>();
        int blocks = 0;
        for (Mention mention : mentions(instruction)) {
            Rendered rendered = mention.method() != null
                    ? fitMethod(mention.method(), format, budget - text.length(), printedEdges)
                    : fitClass(mention.type(), budget - text.length());
            if (rendered == null) {
                break;
            }
            if (!rendered.text().isEmpty()) {
                text.append(rendered.text());
                files.addAll(rendered.files());
                blocks++;
            }
        }
        return new Result(text.toString(), List.copyOf(files), blocks);
    }

    /** Clases y metodos de {@code src/main} que cita el texto, por orden de aparicion y sin repetir. */
    private List<Mention> mentions(String text) {
        Set<Mention> found = new LinkedHashSet<>();
        Set<String> namedTypes = namedTypes(text);
        Matcher word = IDENTIFIER.matcher(text);
        while (word.find()) {
            String first = word.group();
            List<TypeSymbol> types = symbols.typesNamed(first);
            Matcher member = IDENTIFIER.matcher(text);
            member.region(Math.min(word.end() + 1, text.length()), text.length());
            boolean qualified = !types.isEmpty() && word.end() < text.length()
                    && text.charAt(word.end()) == '.' && member.lookingAt();
            if (qualified) {
                for (TypeSymbol type : types) {
                    found.add(new Mention(null, type));
                    for (MethodSymbol method : symbols.methodsNamed(member.group())) {
                        if (method.ownerQualifiedName().equals(type.qualifiedName())) {
                            found.add(new Mention(method, null));
                        }
                    }
                }
                word.region(member.end(), text.length());
            } else if (!types.isEmpty()) {
                types.forEach(type -> found.add(new Mention(null, type)));
            } else if (isCall(text, word.end())) {
                bareMethods(first, namedTypes).forEach(method -> found.add(new Mention(method, null)));
            }
        }
        return List.copyOf(found);
    }

    /** Los metodos con ese nombre; si lo tienen demasiadas clases, solo los de las clases que nombra la instruccion. */
    private List<MethodSymbol> bareMethods(String name, Set<String> namedTypes) {
        List<MethodSymbol> named = symbols.methodsNamed(name);
        if (named.stream().map(MethodSymbol::ownerQualifiedName).distinct().count() <= MAX_OWNERS_FOR_BARE_METHOD) {
            return named;
        }
        return named.stream().filter(method -> namedTypes.contains(method.ownerQualifiedName())).toList();
    }

    /** Los nombres calificados de las clases de {@code src/main} que aparecen en cualquier punto del texto. */
    private Set<String> namedTypes(String text) {
        Set<String> names = new HashSet<>();
        Matcher word = IDENTIFIER.matcher(text);
        while (word.find()) {
            symbols.typesNamed(word.group()).forEach(type -> names.add(type.qualifiedName()));
        }
        return names;
    }

    private static boolean isCall(String text, int afterName) {
        int i = afterName;
        while (i < text.length() && text.charAt(i) == ' ') {
            i++;
        }
        return i < text.length() && text.charAt(i) == '(';
    }

    /** El bloque del metodo, recortando primero sus llamados y despues sus llamadores hasta que quepa. */
    private Rendered fitMethod(MethodSymbol method, Format format, int remaining, Set<String> printedEdges) {
        List<Entry> callers = entries(graph.callers(List.of(method)), format, printedEdges, method, true);
        List<Entry> callees = entries(graph.callees(List.of(method)), format, printedEdges, method, false);
        int shownCallers = callers.size();
        int shownCallees = callees.size();
        while (true) {
            Rendered rendered = render(method, callers, shownCallers, callees, shownCallees, format);
            if (rendered.text().length() <= remaining) {
                if (format == Format.F2) {
                    callers.subList(0, shownCallers).forEach(e -> printedEdges.add(e.edge()));
                    callees.subList(0, shownCallees).forEach(e -> printedEdges.add(e.edge()));
                }
                return rendered;
            }
            if (shownCallees > 0) {
                shownCallees--;
            } else if (shownCallers > 0) {
                shownCallers--;
            } else {
                return null;
            }
        }
    }

    /** Un vecino del metodo: como se escribe, la arista que forma y el fichero donde esta. */
    private record Entry(String name, String edge, String file) {}

    private List<Entry> entries(List<CallGraph.Hit> hits, Format format, Set<String> printedEdges, MethodSymbol method, boolean caller) {
        List<Entry> entries = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (CallGraph.Hit hit : hits) {
            String name = symbols.label(hit.method()) + (hit.certain() ? "" : "?");
            String edge = caller ? name + " -> " + symbols.label(method) : symbols.label(method) + " -> " + name;
            boolean repeated = format == Format.F2 && printedEdges.contains(edge);
            if (!repeated && names.add(name)) {
                entries.add(new Entry(name, edge, Symbols.path(hit.method().file())));
            }
        }
        return entries;
    }

    private Rendered render(MethodSymbol method, List<Entry> callers, int shownCallers,
                            List<Entry> callees, int shownCallees, Format format) {
        List<String> files = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        String label = symbols.label(method);
        if (format == Format.F1) {
            files.add(Symbols.path(method.file()));
            text.append(label).append(' ').append(Symbols.location(method)).append('\n');
            text.append("  llamado por: ").append(list(callers, shownCallers, files)).append('\n');
            text.append("  llama a: ").append(list(callees, shownCallees, files)).append('\n');
        } else {
            if (callers.isEmpty() && callees.isEmpty()) {
                return new Rendered("", List.of());
            }
            edges(callers, shownCallers, files, text, "+%d más -> " + label);
            edges(callees, shownCallees, files, text, label + " -> +%d más");
        }
        return new Rendered(text.toString(), files);
    }

    private static String list(List<Entry> entries, int shown, List<String> files) {
        if (entries.isEmpty()) {
            return "-";
        }
        StringBuilder text = new StringBuilder();
        for (Entry entry : entries.subList(0, shown)) {
            text.append(text.isEmpty() ? "" : ", ").append(entry.name());
            files.add(entry.file());
        }
        int hidden = entries.size() - shown;
        if (hidden > 0) {
            text.append(text.isEmpty() ? "" : " ").append('+').append(hidden).append(" más");
        }
        return text.toString();
    }

    private static void edges(List<Entry> entries, int shown, List<String> files, StringBuilder text, String hiddenLine) {
        for (Entry entry : entries.subList(0, shown)) {
            text.append(entry.edge()).append('\n');
            files.add(entry.file());
        }
        if (entries.size() > shown) {
            text.append(hiddenLine.formatted(entries.size() - shown)).append('\n');
        }
    }

    /** La clase y su fichero y, debajo, sus constantes recortadas hasta que quepan; sin sitio para la clase, no cabe. */
    private Rendered fitClass(TypeSymbol type, int remaining) {
        String head = symbols.ownerLabel(type.qualifiedName()) + " " + Symbols.path(type.file()) + ":" + type.line() + "\n";
        if (head.length() > remaining) {
            return null;
        }
        List<String> files = List.of(Symbols.path(type.file()));
        List<String> names = symbols.constantsOf(type);
        if (names.isEmpty()) {
            return new Rendered(head, files);
        }
        for (int shown = names.size(); shown >= 0; shown--) {
            String line = "  constantes: " + String.join(", ", names.subList(0, shown))
                    + (shown < names.size() ? (shown > 0 ? " " : "") + "+" + (names.size() - shown) + " más" : "") + "\n";
            if (head.length() + line.length() <= remaining) {
                return new Rendered(head + line, files);
            }
        }
        return new Rendered(head, files);
    }
}
