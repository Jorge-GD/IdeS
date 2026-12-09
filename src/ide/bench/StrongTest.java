package ide.bench;

import ide.RepoPathRules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * El test nuevo que escribió el modelo fuerte para una tarea (A2a): quién y cuánto costó escribirlo, qué
 * ficheros dejó, la orden que lo corre y, tras la fase 1b, su clase y cómo falla. Vive en
 * bench/<banco>/test-fuerte/<tarea>/: test-fuerte.properties y, en files/, copia de los ficheros del test.
 */
public record StrongTest(
        String taskId,
        String model,
        Double costUsd,
        double seconds,
        Integer turns,
        String agentStatus,
        boolean envFailure,
        String envFailureType,
        String runDir,
        String message,
        List<String> files,
        List<String> discarded,
        String command,
        Kind kind,
        Red red,
        String redDetail,
        String baseOutcome,
        String originOutcome) {

    /** Qué vale el test: falla antes y pasa con la solución de referencia, o no. */
    public enum Kind {
        VALE, YA_PASA, NO_PASA_CON_SOLUCION, SIN_TEST;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Kind of(String raw) {
            return raw == null || raw.isBlank() ? null : valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
    }

    /** Cómo falla el test en la base. */
    public enum Red {
        ASERCION, ERROR, NO_COMPILA;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Red of(String raw) {
            return raw == null || raw.isBlank() ? null : valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
    }

    public static final String PROPERTIES_FILE = "test-fuerte.properties";
    public static final String FILES_DIR = "files";

    private static final String TEST_FLAG = "-Dtest=";
    private static final Pattern TEST_ARG = Pattern.compile("-Dtest=\\S+");
    private static final Pattern MODULE_ARG = Pattern.compile("(?<=\\s-pl\\s)\\S+");
    private static final Pattern TEST_CLASS_FILE = Pattern.compile("(Test[^/]*|[^/]*Test|[^/]*Tests|[^/]*TestCase)\\.java");
    private static final String ROOT_MODULE = ".";

    public StrongTest {
        model = model == null ? "" : model;
        agentStatus = agentStatus == null ? "" : agentStatus;
        envFailureType = envFailureType == null ? "" : envFailureType;
        runDir = runDir == null ? "" : runDir;
        message = message == null ? "" : message;
        files = files == null ? List.of() : List.copyOf(files);
        discarded = discarded == null ? List.of() : List.copyOf(discarded);
        command = command == null ? "" : command;
        redDetail = redDetail == null ? "" : redDetail;
        baseOutcome = baseOutcome == null ? "" : baseOutcome;
        originOutcome = originOutcome == null ? "" : originOutcome;
    }

    /** Se le da al agente del brazo a2-fuerte: lo que la A1c haría en vivo con un test que no se sabe si vale. */
    public boolean entersStrongArm() {
        return kind == Kind.VALE || kind == Kind.NO_PASA_CON_SOLUCION;
    }

    public StrongTest withValidation(Kind newKind, Red newRed, String detail, String base, String origin) {
        return new StrongTest(taskId, model, costUsd, seconds, turns, agentStatus, envFailure, envFailureType,
                runDir, message, files, discarded, command, newKind, newRed, detail, base, origin);
    }

    // ------------------------------------------------------------------ la orden del test

    /**
     * La orden de la tarea con el módulo y la clase cambiados por los del test nuevo. Vacío si el test no deja
     * ninguna clase de test. Falla si la orden de la tarea no lleva -Dtest=.
     */
    public static Optional<String> command(String taskCommand, List<String> files) {
        requireTestFlag(taskCommand);
        List<String> classFiles = testClassFiles(files);
        if (classFiles.isEmpty()) {
            return Optional.empty();
        }
        List<String> modules = new ArrayList<>();
        List<String> classes = new ArrayList<>();
        for (String path : classFiles) {
            String module = moduleOf(path);
            if (!modules.contains(module)) {
                modules.add(module);
            }
            String name = path.substring(path.lastIndexOf('/') + 1);
            classes.add(name.substring(0, name.length() - ".java".length()));
        }
        String cmd = MODULE_ARG.matcher(taskCommand).replaceFirst(Matcher.quoteReplacement(String.join(",", modules)));
        cmd = TEST_ARG.matcher(cmd).replaceFirst(Matcher.quoteReplacement(TEST_FLAG + String.join(",", classes)));
        return Optional.of(cmd);
    }

    /** La orden de la tarea ha de llevar -Dtest=<clase>: sin eso no se puede armar la del test nuevo. */
    static void requireTestFlag(String taskCommand) {
        if (!TEST_ARG.matcher(taskCommand).find()) {
            throw new IllegalArgumentException(
                    "La orden de la tarea no lleva -Dtest=<clase>: no se puede armar la del test nuevo: " + taskCommand);
        }
    }

    /** Ficheros .java de un directorio de tests cuyo nombre Surefire toma por clase de test (sin Abstract*). */
    static List<String> testClassFiles(List<String> files) {
        List<String> out = new ArrayList<>();
        for (String raw : files) {
            String path = RepoPathRules.normalizePath(raw);
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (RepoPathRules.isTestPath(path) && TEST_CLASS_FILE.matcher(name).matches() && !name.startsWith("Abstract")) {
                out.add(path);
            }
        }
        return out;
    }

    /** Lo que hay antes del primer directorio test/tests, sin el src final: el módulo Maven del test. */
    static String moduleOf(String path) {
        String[] parts = RepoPathRules.normalizePath(path).split("/");
        int at = 0;
        while (at < parts.length - 1 && !"test".equalsIgnoreCase(parts[at]) && !"tests".equalsIgnoreCase(parts[at])) {
            at++;
        }
        int end = at > 0 && "src".equals(parts[at - 1]) ? at - 1 : at;
        return end == 0 ? ROOT_MODULE : String.join("/", List.of(parts).subList(0, end));
    }

    // ------------------------------------------------------------------ disco

    public static Path propertiesFile(Path taskDir) {
        return taskDir.resolve(PROPERTIES_FILE);
    }

    public static Path filesDir(Path taskDir) {
        return taskDir.resolve(FILES_DIR);
    }

    public void save(Path taskDir) throws IOException {
        Files.createDirectories(taskDir);
        Properties p = new Properties();
        p.setProperty("tarea", taskId);
        p.setProperty("modelo", model);
        if (costUsd != null) {
            p.setProperty("escritura.coste_usd", Double.toString(costUsd));
        }
        p.setProperty("escritura.segundos", Double.toString(seconds));
        if (turns != null) {
            p.setProperty("escritura.turnos", Integer.toString(turns));
        }
        p.setProperty("escritura.estado_agente", agentStatus);
        p.setProperty("escritura.fallo_entorno", Boolean.toString(envFailure));
        p.setProperty("escritura.fallo_entorno_tipo", envFailureType);
        p.setProperty("escritura.carpeta", runDir);
        p.setProperty("escritura.mensaje", message);
        p.setProperty("ficheros", String.join("\n", files));
        p.setProperty("descartados", String.join("\n", discarded));
        p.setProperty("orden", command);
        p.setProperty("validacion.clase", kind == null ? "" : kind.id());
        p.setProperty("validacion.rojo", red == null ? "" : red.id());
        p.setProperty("validacion.rojo_detalle", redDetail);
        p.setProperty("validacion.base", baseOutcome);
        p.setProperty("validacion.origen", originOutcome);
        try (var writer = Files.newBufferedWriter(propertiesFile(taskDir), StandardCharsets.UTF_8)) {
            p.store(writer, "Test del modelo fuerte, tarea " + taskId);
        }
    }

    public static StrongTest load(Path taskDir) throws IOException {
        Properties p = new Properties();
        try (var reader = Files.newBufferedReader(propertiesFile(taskDir), StandardCharsets.UTF_8)) {
            p.load(reader);
        }
        String cost = p.getProperty("escritura.coste_usd", "");
        String turns = p.getProperty("escritura.turnos", "");
        return new StrongTest(
                p.getProperty("tarea", taskDir.getFileName().toString()),
                p.getProperty("modelo"),
                cost.isBlank() ? null : Double.valueOf(cost),
                Double.parseDouble(p.getProperty("escritura.segundos", "0")),
                turns.isBlank() ? null : Integer.valueOf(turns),
                p.getProperty("escritura.estado_agente"),
                Boolean.parseBoolean(p.getProperty("escritura.fallo_entorno")),
                p.getProperty("escritura.fallo_entorno_tipo"),
                p.getProperty("escritura.carpeta"),
                p.getProperty("escritura.mensaje"),
                lines(p.getProperty("ficheros")),
                lines(p.getProperty("descartados")),
                p.getProperty("orden"),
                Kind.of(p.getProperty("validacion.clase")),
                Red.of(p.getProperty("validacion.rojo")),
                p.getProperty("validacion.rojo_detalle"),
                p.getProperty("validacion.base"),
                p.getProperty("validacion.origen"));
    }

    /** Todas las fichas de bench/<banco>/test-fuerte, por id de tarea. */
    public static List<StrongTest> loadAll(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<StrongTest> out = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(root)) {
            for (Path dir : dirs.filter(d -> Files.isRegularFile(propertiesFile(d)))
                    .sorted(Comparator.comparing(d -> d.getFileName().toString())).toList()) {
                out.add(load(dir));
            }
        }
        return out;
    }

    /** Pone los ficheros del test en un worktree, creando las carpetas que falten. */
    public void copyFilesTo(Path taskDir, Path worktree) throws IOException {
        for (String rel : files) {
            Path target = worktree.resolve(rel);
            Files.createDirectories(target.getParent());
            Files.copy(filesDir(taskDir).resolve(rel), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Quita del worktree los ficheros del test. */
    public void deleteFilesFrom(Path worktree) throws IOException {
        for (String rel : files) {
            Files.deleteIfExists(worktree.resolve(rel));
        }
    }

    private static List<String> lines(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return raw.lines().map(String::trim).filter(l -> !l.isEmpty()).toList();
    }

    // ------------------------------------------------------------------ informe

    public static String formatTable(List<StrongTest> tests) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%-8s %-22s %-10s %-9s %-9s %9s %8s %6s  %s%n",
                "tarea", "clase", "rojo", "base", "origen", "coste_usd", "segundos", "turnos", "ficheros / descartados"));
        for (StrongTest t : tests) {
            sb.append(String.format(Locale.ROOT, "%-8s %-22s %-10s %-9s %-9s %9s %8.1f %6s  %s%s%n",
                    t.taskId(),
                    t.kind() == null ? "(sin validar)" : t.kind().id(),
                    t.red() == null ? "-" : t.red().id(),
                    t.baseOutcome().isEmpty() ? "-" : t.baseOutcome(),
                    t.originOutcome().isEmpty() ? "-" : t.originOutcome(),
                    t.costUsd() == null ? "-" : String.format(Locale.ROOT, "%.4f", t.costUsd()),
                    t.seconds(),
                    t.turns() == null ? "-" : t.turns().toString(),
                    t.files().isEmpty() ? "(ninguno)" : String.join(",", t.files()),
                    (t.discarded().isEmpty() ? "" : " | descartados: " + String.join(",", t.discarded()))
                            + (t.envFailure() ? " | FALLO DE ENTORNO " + t.envFailureType() : "")));
        }
        return sb.toString();
    }
}
