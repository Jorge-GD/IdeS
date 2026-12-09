package ide.mapa;

import ide.bench.BenchJson;
import ide.nav.JavaIndex;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * {@code ide mapa}: preguntas sobre quien llama a quien en el codigo de un repositorio, y la ficha para el prompt.
 * Lee el codigo actual en cada llamada y no deja cache dentro del repositorio.
 */
public final class MapaCommand {

    private static final Predicate<Path> MAIN_ONLY = path -> !CallGraph.isTest(path);
    private static final Set<String> QUESTIONS = Set.of("llamadores", "llamados", "camino", "impacto", "ficha");

    private static final String HELP = """
            Uso: ide mapa [--dir <ruta>] <pregunta> [argumentos] [--detallado]

            Preguntas:
              llamadores <Clase.metodo>        quién llama al método
              llamados <Clase.metodo>          a quién llama el método
              camino <A> <B>                   la cadena de llamadas más corta de A a B (6 saltos como mucho)
              impacto <fichero|Clase.metodo>   quién lo llama hasta 2 saltos y qué clases de src/test lo usan

            Cada línea es «Clase.metodo/nParams fichero:línea». Un «?» al final marca un destino dudoso:
            una interfaz con varias implementaciones o una sobrecarga que no se distingue por el número de
            parámetros. Salen 30 resultados como mucho y después «+N más».
            --dir indica la carpeta del repositorio (por defecto, la actual). --detallado añade la firma.
            Solo se miran los métodos de src/main; las llamadas al JDK y a librerías no salen.
            Si no sale lo que buscas, búscalo con grep: el mapa puede no cubrirlo todo.

            Ejemplo: ide mapa llamadores Printer.print
            """;

    private record Options(Path dir, String question, List<String> positional, List<String> logArgs,
                           boolean detailed, boolean json, boolean log, Path instruction,
                           Ficha.Format format, int budget) {}

    private MapaCommand() {}

    /** @param args los argumentos que siguen a {@code mapa} */
    public static int handle(String[] args, Path cwd, PrintStream out, PrintStream err) {
        long start = System.nanoTime();
        Options options;
        try {
            options = parse(args, cwd);
        } catch (MapaError e) {
            err.println("Error: " + e.getMessage());
            return 1;
        }
        if (options == null) {
            out.print(HELP);
            return 0;
        }
        if (options.question() == null) {
            err.println("Uso: ide mapa [--dir <ruta>] <llamadores|llamados|camino|impacto|ficha> ...  (ide mapa --help)");
            return 1;
        }
        if (!QUESTIONS.contains(options.question())) {
            err.println("Pregunta desconocida: " + options.question() + ". Las preguntas son llamadores, llamados, camino, impacto y ficha.");
            return 1;
        }

        String text = "";
        int results = 0;
        int code = 0;
        try {
            Answer answer = answer(options);
            text = answer.text();
            results = answer.results();
            out.print(text);
        } catch (MapaError e) {
            err.println(e.getMessage());
            code = 1;
        } catch (IOException e) {
            err.println("Error leyendo el repositorio: " + e.getMessage());
            code = 1;
        }
        if (options.log()) {
            try {
                long millis = (System.nanoTime() - start) / 1_000_000L;
                UsageLog.append(options.dir(), options.question(), options.logArgs(), results, text.length(), millis);
            } catch (IOException e) {
                err.println("No pude escribir el registro de uso: " + e.getMessage());
            }
        }
        return code;
    }

    private static Options parse(String[] args, Path cwd) {
        Path dir = cwd;
        List<String> positional = new ArrayList<>();
        List<String> logArgs = new ArrayList<>();
        boolean detailed = false;
        boolean json = false;
        boolean log = true;
        Path instruction = null;
        Ficha.Format format = Ficha.Format.F1;
        int budget = Ficha.DEFAULT_BUDGET_TOKENS;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--dir" -> dir = cwd.resolve(value(args, ++i, arg)).normalize();
                case "--detallado" -> {
                    detailed = true;
                    logArgs.add(arg);
                }
                case "--json" -> {
                    json = true;
                    logArgs.add(arg);
                }
                case "--sin-registro" -> log = false;
                case "--instruccion" -> {
                    String name = value(args, ++i, arg);
                    instruction = cwd.resolve(name).normalize();
                    logArgs.add(arg);
                    logArgs.add(name);
                }
                case "--formato" -> {
                    String name = value(args, ++i, arg);
                    format = "f2".equalsIgnoreCase(name) ? Ficha.Format.F2 : Ficha.Format.F1;
                    logArgs.add(arg);
                    logArgs.add(name);
                }
                case "--presupuesto" -> {
                    String tokens = value(args, ++i, arg);
                    try {
                        budget = Integer.parseInt(tokens);
                    } catch (NumberFormatException e) {
                        throw new MapaError("--presupuesto necesita un número de tokens, no «" + tokens + "».");
                    }
                    logArgs.add(arg);
                    logArgs.add(tokens);
                }
                default -> {
                    positional.add(arg);
                    logArgs.add(arg);
                }
            }
        }
        String question = positional.isEmpty() ? null : positional.remove(0);
        if (question != null) {
            logArgs.remove(question);
        }
        return new Options(dir, question, positional, logArgs, detailed, json, log, instruction, format, budget);
    }

    private static String value(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new MapaError("Falta el valor de " + flag + ".");
        }
        return args[index];
    }

    private static Answer answer(Options options) throws IOException {
        if (!Files.isDirectory(options.dir())) {
            throw new MapaError("No existe el directorio " + options.dir() + ".");
        }
        String question = options.question();
        List<String> args = options.positional();
        if (question.equals("ficha")) {
            return ficha(options);
        }
        int needed = question.equals("camino") ? 2 : 1;
        if (args.size() != needed) {
            throw new MapaError("Uso: ide mapa " + question + (needed == 2 ? " <A> <B>" : " <Clase.metodo>")
                    + "  (ide mapa --help)");
        }
        JavaIndex index = indexOf(options.dir(), question.equals("impacto") ? path -> true : MAIN_ONLY);
        Symbols symbols = new Symbols(index);
        Questions questions = new Questions(symbols, new CallGraph(symbols, index.calls()), options.detailed());
        return switch (question) {
            case "llamadores" -> questions.callers(args.get(0));
            case "llamados" -> questions.callees(args.get(0));
            case "camino" -> questions.path(args.get(0), args.get(1));
            default -> questions.impact(args.get(0));
        };
    }

    private static Answer ficha(Options options) throws IOException {
        if (options.instruction() == null) {
            throw new MapaError("Uso: ide mapa ficha --instruccion <fichero> [--json]  (ide mapa --help)");
        }
        if (!Files.isRegularFile(options.instruction())) {
            throw new MapaError("No existe el fichero de instrucción " + options.instruction() + ".");
        }
        String instruction = Files.readString(options.instruction(), StandardCharsets.UTF_8);
        JavaIndex index = indexOf(options.dir(), MAIN_ONLY);
        Symbols symbols = new Symbols(index);
        Ficha ficha = new Ficha(symbols, new CallGraph(symbols, index.calls()));
        Ficha.Result result = ficha.build(instruction, options.budget(), options.format());
        if (options.json()) {
            String json = BenchJson.objectBuilder().field("texto", result.text()).field("ficheros", result.files()).build();
            return new Answer(json + "\n", result.blocks());
        }
        return new Answer(result.text(), result.blocks());
    }

    private static JavaIndex indexOf(Path dir, Predicate<Path> files) throws IOException {
        JavaIndex index = JavaIndex.open(dir, files);
        index.update();
        return index;
    }
}
