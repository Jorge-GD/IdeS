package ide;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * «Arreglar con el test que decide» (A1c): pasa el test antes de gastar, lanza el agente con el test en el prompt,
 * comprueba que el agente no ha tocado el fichero del test y vuelve a pasarlo. Nunca dice «hecho»: dice si pasa el test.
 */
public final class ArregloService {

    public static final String PASA = "PASA";
    public static final String NO_PASA = "NO_PASA";
    public static final String TEST_TOCADO = "TEST_TOCADO";
    public static final String TEST_YA_PASA = "TEST_YA_PASA";
    public static final String SIN_TEST = "SIN_TEST";

    /** El sufijo medido en la A1a (docs/revision/a1a/sufijo-visto.txt), con la misma marca de sitio de la orden. */
    public static final String SUFIJO_PLANTILLA =
            "El test que decide es este: {{oraculo.cmd}}. Tiene que pasar. No lo cambies.";
    /** Un test dado y vacio: la orden y la ventana dicen lo mismo (si no se quiere test, no se pasa el parametro). */
    public static final String TEST_VACIO =
            "--test necesita un test: Clase[#método][,…]. Si no quieres test que decida, quita --test.";
    public static final String AVISO_SIN_TEST = "Sin test que decida. Medido: con test, 45 de 45; sin él, 35 de 45";

    static final String NO_EJECUTADO = "el test que decide no se ha ejecutado";
    static final int MAX_LINEAS_FALLO = 40;
    static final int INTENTOS_PARA_AVISAR = 3;

    /** Solo letras, cifras, _ . # * y la coma: ni espacios, ni comillas, ni ; ni $, para que ningun nombre pueda llegar a una shell. */
    private static final Pattern ITEM_TEST = Pattern.compile("[A-Za-z_][\\w.]*(#[\\w*]+)?");

    public static final class UsageException extends IllegalArgumentException {
        public UsageException(String message) {
            super(message);
        }
    }

    public record Peticion(String tarea, String test, boolean lanzarIgual, boolean reintentar) {}

    public record Fallo(String fichero, int linea, String mensaje) {}

    public record Plan(
            RepoConfig repo,
            String tarea,
            String test,
            String orden,
            List<String> ficheros,
            int intento,
            List<String> avisos,
            String promptTail,
            boolean lanzarIgual) {}

    /** resultado es null si el agente fallo o se cancelo: no hubo nada que decidir. outcome es null si no se lanzo. */
    public record Resultado(
            String resultado,
            String test,
            String orden,
            int intento,
            List<Fallo> fallo,
            List<String> avisos,
            AgentWorkflow.AskOutcome outcome,
            boolean agenteLanzado,
            String rechazo) {

        public AgentMetrics coste() {
            return outcome == null || outcome.metrics() == null ? AgentMetrics.empty() : outcome.metrics();
        }

        public static Resultado enCurso(Plan plan) {
            return new Resultado(null, plan.test(), plan.orden(), plan.intento(), List.of(), plan.avisos(), null, false, "");
        }

        /**
         * La tarea acabo sin resultado porque una excepcion la paro. {@code agenteLanzado} es si llego a arrancar el proceso
         * del agente; {@code rechazo} es la frase de una negativa previa (un test que no decide nada), vacia si no la hubo.
         */
        public static Resultado interrumpido(Plan plan, boolean agenteLanzado, String rechazo) {
            return new Resultado(null, plan.test(), plan.orden(), plan.intento(), List.of(), plan.avisos(), null,
                    agenteLanzado, rechazo);
        }

        /** Una negativa previa (el test no decide nada) no es un resultado: no se guarda como ultimo resultado del repo. */
        public boolean esRechazo() {
            return rechazo != null && !rechazo.isBlank();
        }

        /** Codigo de salida de la CLI: 0 con PASA o SIN_TEST; 1 con cualquier otro resultado. */
        public int codigoSalida() {
            return PASA.equals(resultado) || SIN_TEST.equals(resultado) ? 0 : 1;
        }
    }

    /** Lanza el agente con el texto que hay que anadir al final del prompt. */
    @FunctionalInterface
    public interface Lanzador {
        AgentWorkflow.AskOutcome lanzar(String promptTail) throws IOException, InterruptedException;
    }

    private final AppConfig config;
    private final VeredictoService veredicto;
    private final ArregloStore store;

    public ArregloService(AppConfig config, VeredictoService veredicto) {
        this.config = config;
        this.veredicto = veredicto;
        this.store = new ArregloStore(config);
    }

    /** Valida la peticion y prepara el intento sin gastar nada. Lanza UsageException si algo no cuadra. */
    public Plan plan(RepoConfig repo, Peticion req) throws IOException {
        ArregloStore.Estado previo = store.read(repo.id());
        String tarea;
        String spec;
        int intento;
        if (req.reintentar()) {
            if (previo == null) {
                throw new UsageException("No hay un intento anterior en '" + repo.id() + "': no hay nada que reintentar.");
            }
            if (!NO_PASA.equals(previo.resultado())) {
                throw new UsageException("El último intento terminó en " + previo.resultado()
                        + "; --reintentar solo sigue a un NO_PASA.");
            }
            if (!isBlank(req.test())) {
                throw new UsageException("--reintentar usa el test del intento anterior (" + previo.test() + "): quita --test.");
            }
            tarea = previo.tarea();
            spec = parseSpec(previo.test());
            if (spec.isEmpty()) {
                throw new UsageException("El intento anterior no guardó ningún test: no hay nada que reintentar.");
            }
            intento = previo.intento() + 1;
        } else {
            if (isBlank(req.tarea())) {
                throw new UsageException("Falta la tarea.");
            }
            tarea = req.tarea();
            spec = parseSpec(req.test());
            intento = 1;
            if (spec.isEmpty() && req.lanzarIgual()) {
                throw new UsageException("--lanzar-igual necesita --test.");
            }
        }

        List<String> avisos = new ArrayList<>();
        if (spec.isEmpty()) {
            avisos.add(AVISO_SIN_TEST);
            return new Plan(repo, tarea, "", "", List.of(), intento, avisos, "", false);
        }

        Path root = repo.path().toRealPath();
        try {
            VeredictoService.requireMaven(root);
        } catch (FotoStore.FotoException e) {
            throw new UsageException(e.getMessage());
        }
        List<String> ficheros = resolverFicheros(root, spec);
        String orden = renderOrden(repo, spec);
        if (intento >= INTENTOS_PARA_AVISAR) {
            avisos.add(intento + " intentos: mejor replantear la tarea o el test");
        }
        StringBuilder tail = new StringBuilder("\n\n");
        if (req.reintentar() && !isBlank(previo.fallo())) {
            tail.append("## Fallo del intento anterior\n\n")
                    .append(SecretRedactor.redact(previo.fallo()).text().stripTrailing())
                    .append("\n\n");
        }
        tail.append(SUFIJO_PLANTILLA.replace("{{oraculo.cmd}}", orden));
        return new Plan(repo, tarea, spec, orden, ficheros, intento, avisos, tail.toString(), req.lanzarIgual());
    }

    public Resultado ejecutar(
            Plan plan,
            Lanzador lanzador,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            TaskRunner.RunHooks hooks) throws IOException, InterruptedException {
        if (plan.test().isEmpty()) {
            AgentWorkflow.AskOutcome outcome = lanzador.lanzar("");
            return cerrar(plan, agenteTerminoBien(outcome) ? SIN_TEST : null, List.of(), plan.avisos(), outcome);
        }

        List<String> avisos = new ArrayList<>(plan.avisos());
        VeredictoService.VeredictoRecord antes = veredicto.runTests(plan.repo(), plan.test(), in, out, err, hooks);
        if ("SIN_TESTS".equals(antes.status())) {
            // Compila y no ejecuta ningun test: clase que no es de test, nombre que no existe o test desactivado
            throw new UsageException("El test '" + plan.test() + "' compila pero no ejecuta ningún test (una clase que no es de test,"
                    + " un nombre que no existe o un test desactivado): no decide nada. No se ha lanzado el agente.");
        }
        if ("FALLO_BUILD".equals(antes.status()) && informeSinLeer(antes.summary())) {
            // Un informe que no se puede leer (demasiado grande o roto) no dice si el test pasa: el agente no tendria con que comprobarse despues
            throw new UsageException("El test '" + plan.test() + "' no decide nada: " + antes.summary() + ". No se ha lanzado el agente.");
        }
        if (compila(antes) && antes.skippedTests() > 0) {
            // PASA exige 0 saltados: con alguno saltado o desactivado este test nunca podria dar PASA, asi que no se gasta
            throw new UsageException("El test '" + plan.test() + "' deja tests saltados o desactivados (" + antes.skippedTests()
                    + "): con alguno saltado no puede dar PASA, así que no decide nada. Actívalos o nombra solo los que corren"
                    + " (Clase#método). No se ha lanzado el agente.");
        }
        if (pasaDeVerdad(antes)) {
            if (!plan.lanzarIgual()) {
                return cerrar(plan, TEST_YA_PASA, List.of(), avisos, null);
            }
            avisos.add("El test ya pasaba antes de lanzar el agente; se lanza igual (--lanzar-igual).");
        }

        Path root = plan.repo().path().toRealPath();
        Map<String, String> hashes = hashes(root, plan.ficheros());
        AgentWorkflow.AskOutcome outcome = lanzador.lanzar(plan.promptTail());
        if (!agenteTerminoBien(outcome)) {
            return cerrar(plan, null, List.of(), avisos, outcome);
        }

        List<Fallo> tocados = tocados(root, hashes);
        if (!tocados.isEmpty()) {
            return cerrar(plan, TEST_TOCADO, tocados, avisos, outcome);
        }

        VeredictoService.VeredictoRecord despues = veredicto.runTests(plan.repo(), plan.test(), in, out, err, hooks);
        return pasaDeVerdad(despues)
                ? cerrar(plan, PASA, List.of(), avisos, outcome)
                : cerrar(plan, NO_PASA, fallos(despues), avisos, outcome);
    }

    private static boolean informeSinLeer(String resumen) {
        return resumen.contains(SurefireReportReader.INFORME_GRANDE) || resumen.contains(SurefireReportReader.INFORME_ILEGIBLE);
    }

    /** La pasada compiló y corrió: ROJO o verde. Sin esto (no compila, fallo de build, tiempo) no hay nada que decir de los saltados. */
    private static boolean compila(VeredictoService.VeredictoRecord r) {
        return r.passed() || "ROJO".equals(r.status());
    }

    /** Verde con al menos un test corrido y ninguno saltado: un test saltado no ha decidido nada. */
    private static boolean pasaDeVerdad(VeredictoService.VeredictoRecord r) {
        return r.passed() && r.executedTests() > 0 && r.skippedTests() == 0;
    }

    /** Un no pasa sin fallos de test: no corrió ningún test (SIN_TESTS) o el verde traía algún saltado. */
    private static boolean noSeEjecuto(VeredictoService.VeredictoRecord r) {
        return "SIN_TESTS".equals(r.status()) || r.passed();
    }

    /** Texto de la CLI sin --json. Dice si pasa el test que decide; nunca dice que la tarea esté «hecha». */
    public static String formatTexto(Resultado r) {
        if (r.resultado() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        switch (r.resultado()) {
            case PASA -> sb.append("PASA: pasa el test que decide (").append(r.test()).append("), intento ").append(r.intento())
                    .append(".\nSolo dice eso: lo demás lo mira «Antes del push» (ide prepush).");
            case NO_PASA -> sb.append("NO_PASA: no pasa el test que decide (").append(r.test()).append("), intento ")
                    .append(r.intento()).append(".");
            case TEST_TOCADO -> sb.append("TEST_TOCADO: el agente cambió el fichero del test (intento ").append(r.intento())
                    .append("). No se ha pasado el test: descarta los cambios con «ide descartar» y vuelve a lanzar.");
            case TEST_YA_PASA -> sb.append("TEST_YA_PASA: el test ").append(r.test())
                    .append(" ya pasa, así que no decide nada. No se ha lanzado el agente (con --lanzar-igual se lanza igual).");
            default -> sb.append("SIN_TEST: sin test que decida; no se ha comprobado nada.");
        }
        for (Fallo f : r.fallo()) {
            sb.append("\nFALLO ").append(isBlank(f.fichero()) ? "" : f.fichero() + ":" + f.linea() + " ").append(f.mensaje());
        }
        if (NO_PASA.equals(r.resultado())) {
            sb.append("\nOtro intento con este fallo: ide ask <repo> --reintentar");
        }
        return sb.toString();
    }

    private Resultado cerrar(
            Plan plan, String resultado, List<Fallo> fallo, List<String> avisos, AgentWorkflow.AskOutcome outcome)
            throws IOException {
        if (resultado != null) {
            store.write(plan.repo().id(), new ArregloStore.Estado(
                    plan.tarea(), plan.test(), plan.intento(), resultado, textoFallo(fallo)));
        }
        return new Resultado(resultado, plan.test(), plan.orden(), plan.intento(), List.copyOf(fallo),
                List.copyOf(avisos), outcome, outcome != null, "");
    }

    private static boolean agenteTerminoBien(AgentWorkflow.AskOutcome outcome) {
        return outcome != null
                && !outcome.cancelled()
                && outcome.taskResult() != null
                && !outcome.taskResult().timedOut()
                && outcome.taskResult().exitCode() == 0;
    }

    /** Normaliza «Clase[#metodo][,…]»; devuelve "" si no hay test. */
    static String parseSpec(String raw) {
        if (isBlank(raw)) {
            return "";
        }
        Set<String> items = new LinkedHashSet<>();
        for (String part : raw.split(",", -1)) {
            String item = part.strip();
            if (!ITEM_TEST.matcher(item).matches()) {
                throw new UsageException("Test mal escrito: '" + item + "'. Usa Clase[#método][,Clase[#método]…].");
            }
            items.add(item);
        }
        return String.join(",", items);
    }

    private static List<String> resolverFicheros(Path root, String spec) throws IOException {
        List<String> all = VeredictoService.findAllRepoJavaFiles(root);
        List<String> tests = VeredictoService.findRepoTestJavaFiles(root);
        Set<String> ficheros = new LinkedHashSet<>();
        for (String item : spec.split(",")) {
            String clase = item.contains("#") ? item.substring(0, item.indexOf('#')) : item;
            List<String> casan = VeredictoService.resolveClassFiles(clase, tests, all);
            if (casan.isEmpty()) {
                throw new UsageException("No encuentro la clase de test '" + clase + "' en el repo.");
            }
            ficheros.addAll(casan);
        }
        return List.copyOf(ficheros);
    }

    /** La orden que verá el agente: la tarea 'test' del repo con los tests puestos en {0}. */
    private String renderOrden(RepoConfig repo, String spec) throws IOException {
        TaskDefinition test = TaskCatalog.load(config.tasksFile(repo.id())).get("test");
        if (test == null || isBlank(test.cmd())) {
            throw new UsageException("No hay tarea 'test' con comando en tareas.properties de '" + repo.id()
                    + "': es la que pasa el test que decide.");
        }
        return String.join(" ", CommandLine.substitute(CommandLine.splitArgs(test.cmd()), List.of(spec), test.defaultArgs(), 0));
    }

    private static Map<String, String> hashes(Path root, List<String> ficheros) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : ficheros) {
            out.put(f, hash(root.resolve(f)));
        }
        return out;
    }

    private static List<Fallo> tocados(Path root, Map<String, String> antes) throws IOException {
        List<Fallo> out = new ArrayList<>();
        for (Map.Entry<String, String> e : antes.entrySet()) {
            Path file = root.resolve(e.getKey());
            if (!Files.isRegularFile(file)) {
                out.add(new Fallo(e.getKey(), 1, "El agente borró el fichero del test."));
            } else if (!e.getValue().equals(hash(file))) {
                out.add(new Fallo(e.getKey(), 1, "El agente cambió el fichero del test."));
            }
        }
        return out;
    }

    private static String hash(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    private static List<Fallo> fallos(VeredictoService.VeredictoRecord r) {
        List<Fallo> out = new ArrayList<>();
        for (SurefireReportReader.FailureDetail f : r.failures()) {
            String msg = f.displayName() + (isBlank(f.message()) ? "" : ": " + f.message());
            out.add(new Fallo(f.file(), f.line(), msg));
        }
        if (out.isEmpty()) {
            out.add(new Fallo("", 1, noSeEjecuto(r) ? NO_EJECUTADO : r.status() + ": " + r.summary()));
        }
        return out;
    }

    /** El fallo como texto para el prompt del reintento: una linea por fallo, como mucho 40. */
    static String textoFallo(List<Fallo> fallo) {
        List<String> lineas = new ArrayList<>();
        for (Fallo f : fallo) {
            String prefijo = isBlank(f.fichero()) ? "" : f.fichero() + ":" + f.linea() + " ";
            for (String linea : (prefijo + f.mensaje()).split("\\R")) {
                lineas.add(linea);
            }
        }
        return String.join("\n", lineas.subList(0, Math.min(lineas.size(), MAX_LINEAS_FALLO)));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
