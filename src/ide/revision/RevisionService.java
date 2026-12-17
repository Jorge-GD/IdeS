package ide.revision;

import ide.AgentErrorClassifier;
import ide.AgentInvocation;
import ide.AgentProfile;
import ide.AgentRunner;
import ide.AppConfig;
import ide.EscrituraLock;
import ide.GitClient;
import ide.ProcessTree;
import ide.RepoConfig;
import ide.RevisionSettings;
import ide.SecretRedactor;
import ide.bench.AgentUsage;
import ide.bench.BenchExecutor;
import ide.bench.CopilotUsage;
import ide.pr.PrConfig;
import ide.revision.CitaChecker.Comprobado;
import ide.revision.RevisionResponse.Hallazgo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * La revisión antes del push: un agente de solo lectura lee lo que sube la rama (<base>...HEAD) y devuelve hallazgos con
 * fichero:línea y una cita literal; un código sin modelo comprueba cada cita. Solo avisa: no toca prepush ni push, no
 * escribe en el repo y no llama a gh. Una revisión a la vez por repo, con el cerrojo de escritura.
 */
public final class RevisionService {

    public static final String EN_CURSO = "EN_CURSO";
    public static final String CON_HALLAZGOS = "CON_HALLAZGOS";
    public static final String SIN_HALLAZGOS = "SIN_HALLAZGOS";
    public static final String NO_VALE = "NO_VALE";
    public static final String PARADA = "PARADA";

    public static final int MAX_LLAMADAS = 2;
    public static final int MAX_COMPROBADOS = 10;
    static final int MAX_ASUNTOS = 50;
    /** Un diff de más de esto no se lee: es el tope duro en disco. Lo que se guarda en memoria es MAX_DIFF_CHARS. */
    static final long MAX_DIFF_BYTES = 256L * 1024 * 1024;
    static final long MAX_DIFF_CHARS = 8L * 1024 * 1024;
    static final int MAX_BLOB_BYTES = 4 * 1024 * 1024;
    static final long MAX_SALIDA_BYTES = 16L * 1024 * 1024;
    static final int SALIDA_FINAL_CHARS = 4000;
    static final String OCUPADO = "ocupado: hay una revisión o una tarea de escritura en curso en este repositorio."
            + " Espera a que acabe y vuelve a lanzarla.";
    static final String NO_CABE = "el cambio no cabe en una revisión";
    private static final Pattern JAVA_VERSION = Pattern.compile("<java\\.version>\\s*([^<\\s]+)\\s*</java\\.version>");
    private static final Pattern RELEASE = Pattern.compile("<maven\\.compiler\\.release>\\s*([^<\\s]+)\\s*</maven\\.compiler\\.release>");
    private static final Pattern PARENT = Pattern.compile("<parent>(.*?)</parent>", Pattern.DOTALL);
    private static final Pattern VERSION = Pattern.compile("<version>\\s*([^<\\s]+)\\s*</version>");

    /** Lo que se para a media revisión: el proceso del agente y las llamadas que quedan, y por qué se paró. */
    public static final class Control {
        static final String POR_EL_USUARIO = "la paró el usuario";
        static final String POR_EL_CIERRE = "el servidor se reinició";

        private final AtomicBoolean cancelled = new AtomicBoolean();
        private volatile String motivo = POR_EL_USUARIO;
        private volatile Process process;

        /** El usuario la para (Parar, o Ctrl-C en la orden). */
        public void cancel() {
            cancel(POR_EL_USUARIO);
        }

        /** El servidor se cierra con la revisión en marcha: no la paró nadie. */
        public void cancelarPorCierre() {
            cancel(POR_EL_CIERRE);
        }

        private void cancel(String porque) {
            if (cancelled.compareAndSet(false, true)) {
                motivo = porque;
            }
            Process p = process;
            if (p != null) {
                ProcessTree.kill(p);
            }
        }

        boolean cancelled() {
            return cancelled.get();
        }

        String motivo() {
            return motivo;
        }

        void attach(Process p) {
            process = p;
            if (cancelled.get()) {
                ProcessTree.kill(p);
            }
        }
    }

    private record Parte(String path, String text) {}

    /** Todo lo que se decide antes de llamar al agente. */
    record Plan(
            String rama,
            String base,
            String head,
            String mergeBase,
            List<String> asuntos,
            int commits,
            List<String> ficheros,
            List<Parte> incluidos,
            List<String> sinRevisar,
            DiffIndex diff,
            String java,
            String springBoot,
            AgentProfile profile,
            List<String> opcionesIgnoradas,
            String agente,
            String modelo,
            String esfuerzo,
            String topeCreditos,
            RepoHuella huella) {}

    /** Una revisión aceptada: tiene el cerrojo y el aviso EN_CURSO ya guardado. Se cierra en run, o a mano si no se llega a lanzar. */
    public static final class Prepared implements AutoCloseable {
        private final RepoConfig repo;
        private final Path root;
        private final EscrituraLock lock;
        private final Plan plan;

        private Prepared(RepoConfig repo, Path root, EscrituraLock lock, Plan plan) {
            this.repo = repo;
            this.root = root;
            this.lock = lock;
            this.plan = plan;
        }

        @Override
        public void close() {
            lock.close();
        }
    }

    private final AppConfig config;
    private final RevisionStore store;
    private final GitClient git = new GitClient();

    public RevisionService(AppConfig config) {
        this.config = config;
        this.store = new RevisionStore(config);
    }

    // ------------------------------------------------------------------------------------------ antes de lanzar

    /**
     * Toma el cerrojo, comprueba todo lo que se comprueba sin modelo y guarda EN_CURSO.
     * Un rechazo lanza IllegalArgumentException (400) u EscrituraLock.BusyException (409) y no toca la última revisión.
     */
    public Prepared prepare(RepoConfig repo) throws IOException, InterruptedException {
        Path root = repo.path().toRealPath();
        EscrituraLock lock;
        try {
            lock = EscrituraLock.acquire(config.escrituraLockFile(repo.id()), repo.id());
        } catch (EscrituraLock.BusyException e) {
            throw new EscrituraLock.BusyException(OCUPADO);
        }
        try {
            Plan plan = plan(repo, root, true);
            Map<String, Object> enCurso = identidad(repo, plan);
            enCurso.put("estado", EN_CURSO);
            enCurso.put("motivo", null);
            enCurso.put("ficherosTotal", plan.ficheros().size());
            enCurso.put("commits", plan.commits());
            enCurso.put("timeoutSec", config.revision().timeoutSec());
            enCurso.put("llamadasMax", MAX_LLAMADAS);
            enCurso.put("hallazgos", List.of());
            store.write(repo.id(), enCurso);
            return new Prepared(repo, root, lock, plan);
        } catch (IOException | InterruptedException | RuntimeException e) {
            lock.close();
            throw e;
        }
    }

    /** conHuella: la huella del repo solo hace falta para lanzar; la previa de la ventana no la toma. */
    private Plan plan(RepoConfig repo, Path root, boolean conHuella) throws IOException, InterruptedException {
        RevisionSettings settings = config.revision(); // una clave revision.* mal escrita lanza IllegalArgumentException: un rechazo
        if (!GitClient.isGitRepo(root)) {
            throw rechazo("el directorio no es un repositorio git");
        }
        if (GitClient.isDetachedHead(root)) {
            throw rechazo(GitClient.HEAD_SUELTO);
        }
        if (!GitClient.statusEntries(root).isEmpty()) {
            throw rechazo("árbol sucio: haz commit o descarta antes de revisar; la revisión mira lo que sube el push");
        }
        String base = PrConfig.load(root).ramaBase();
        if (base.isBlank()) {
            throw rechazo("rama.base no configurada");
        }
        String baseRef = GitClient.resolveBaseRef(root, base);
        if (baseRef.isBlank()) {
            throw rechazo("rama.base no existe: " + base);
        }
        if (!GitClient.hasOwnCommits(root, baseRef)) {
            throw rechazo(nadaQueRevisar(base));
        }
        String modelo = modeloEfectivo();
        if (modelo.isBlank()) {
            throw rechazo("falta el modelo: pon revision.model o agent.model en config.properties");
        }
        String agente = BenchExecutor.normalizeAgentName(settings.agent());
        if ("agy".equals(agente)) {
            throw rechazo("la revisión no admite agy: usa copilot o claude");
        }
        RevisionArgs.Llamada llamada = "copilot".equals(agente)
                ? RevisionArgs.copilot(BenchExecutor.resolveAgentProfile(config, agente), settings.maxCredits())
                : RevisionArgs.claude(BenchExecutor.resolveAgentProfile(config, agente).withJsonOutput());
        AgentProfile profile = llamada.perfil();
        String tope = llamada.tope();
        // el esfuerzo es del perfil de copilot; la llamada de claude no lo lleva y el resultado no lo dice
        String esfuerzo = profile.effortFlag().isBlank() ? "" : settings.effort();

        String head = GitClient.headSha(root);
        String mergeBase = GitClient.mergeBase(root, baseRef, "HEAD");
        if (mergeBase.isBlank()) {
            throw rechazo("no hay ningún commit común entre " + base + " y la rama");
        }
        DiffIndex diff = leerDiff(repo, root, baseRef, settings.maxChars());
        if (diff.files().isEmpty()) {
            throw rechazo(nadaQueRevisar(base));
        }
        List<Parte> incluidos = new ArrayList<>();
        List<String> sinRevisar = new ArrayList<>();
        int usado = 0;
        for (DiffIndex.FileDiff f : diff.files()) {
            if (f.sinTexto()) {
                sinRevisar.add(f.path());
                continue;
            }
            String text = SecretRedactor.redact(f.text()).text();
            if (usado + text.length() <= settings.maxChars()) {
                usado += text.length();
                incluidos.add(new Parte(f.path(), text));
            } else {
                sinRevisar.add(f.path());
            }
        }
        if (incluidos.isEmpty()) {
            throw rechazo(NO_CABE);
        }
        String[] versiones = versiones(root);
        return new Plan(git.currentBranch(root), base, head, mergeBase,
                GitClient.commitSubjects(root, baseRef + "..HEAD", MAX_ASUNTOS),
                GitClient.commitCount(root, baseRef + "..HEAD"),
                diff.files().stream().map(DiffIndex.FileDiff::path).toList(), List.copyOf(incluidos), List.copyOf(sinRevisar),
                diff, versiones[0], versiones[1], profile, llamada.ignoradas(), agente, modelo, esfuerzo, tope, conHuella ? RepoHuella.tomar(root, base) : null);
    }

    private static IllegalArgumentException rechazo(String motivo) {
        return new IllegalArgumentException(motivo);
    }

    private static String nadaQueRevisar(String base) {
        return "nada que revisar: la rama no tiene cambios sobre " + base;
    }

    private String modeloEfectivo() {
        String propio = config.revision().model();
        return propio.isBlank() ? config.agentModel() : propio;
    }

    /** Java y Spring Boot del pom.xml de la raíz, si los trae. */
    private static String[] versiones(Path root) {
        String java = "";
        String boot = "";
        try {
            Path pom = root.resolve("pom.xml");
            if (Files.isRegularFile(pom) && Files.size(pom) < 1_000_000) {
                String xml = Files.readString(pom, StandardCharsets.UTF_8);
                Matcher j = JAVA_VERSION.matcher(xml);
                Matcher r = RELEASE.matcher(xml);
                java = j.find() ? j.group(1) : r.find() ? r.group(1) : "";
                Matcher p = PARENT.matcher(xml);
                if (p.find() && p.group(1).contains("spring-boot-starter-parent")) {
                    Matcher v = VERSION.matcher(p.group(1));
                    boot = v.find() ? v.group(1) : "";
                }
            }
        } catch (IOException ignored) {
            // un pom que no se lee solo quita estas dos líneas del texto
        }
        return new String[] {java, boot};
    }

    /**
     * El diff de la rama contra la base, leído desde un fichero y sin cargarlo entero: de cada fichero se guarda su texto
     * si cabe en el tope; el que no cabe se nombra pero no se guarda. Un diff por encima del tope total no es un rechazo
     * mientras algún fichero quepa.
     */
    private DiffIndex leerDiff(RepoConfig repo, Path root, String baseRef, int maxChars) throws IOException, InterruptedException {
        Path dir = config.repoDir(repo.id());
        Files.createDirectories(dir);
        Path fichero = Files.createTempFile(dir, "revision-diff-", ".patch");
        try {
            if (!GitClient.diffToFile(root, baseRef + "...HEAD", fichero, MAX_DIFF_BYTES)) {
                throw rechazo(NO_CABE);
            }
            int porFichero = (int) Math.min(MAX_DIFF_CHARS, 2L * maxChars);
            try (Reader reader = new BufferedReader(new InputStreamReader(Files.newInputStream(fichero), StandardCharsets.UTF_8))) {
                return DiffIndex.parse(reader, porFichero, MAX_DIFF_CHARS);
            }
        } finally {
            Files.deleteIfExists(fichero);
        }
    }

    private Map<String, Object> identidad(RepoConfig repo, Plan plan) {
        Map<String, Object> m = RevisionStore.map();
        m.put("repo", repo.id());
        m.put("hay", true);
        m.put("estado", null);
        m.put("motivo", null);
        m.put("rama", plan.rama());
        m.put("base", plan.base());
        m.put("head", plan.head());
        m.put("mergeBase", plan.mergeBase());
        m.put("hora", Instant.now().toString());
        m.put("agente", plan.agente());
        m.put("modelo", plan.modelo());
        m.put("esfuerzo", plan.esfuerzo());
        m.put("topeCreditos", plan.topeCreditos().isEmpty() ? null : Double.valueOf(plan.topeCreditos()));
        m.put("opcionesIgnoradas", plan.opcionesIgnoradas());
        return m;
    }

    // ------------------------------------------------------------------------------------------ la revisión

    /** Llama al agente (dos veces como mucho, y la segunda solo por formato), comprueba las citas y guarda el resultado. */
    public Map<String, Object> run(Prepared prepared, Control control) throws IOException {
        try (prepared) {
            Run run = new Run(prepared, control);
            try {
                return run.hacer();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return run.terminar(PARADA, control.motivo(), List.of(), 0, 0, null);
            } catch (IOException | RuntimeException e) {
                return run.terminar(NO_VALE, "error al revisar: " + e.getMessage(), List.of(), 0, 0, null);
            }
        }
    }

    /** El estado de una ejecución: lo que va dejando cada llamada. */
    private final class Run {
        private final Prepared prepared;
        private final Plan plan;
        private final Control control;
        private final long inicio = System.nanoTime();
        private int llamadas;
        private final List<Double> gastos = new ArrayList<>();
        private String modeloInformado;
        private String intento = "";
        private String salida = "";

        Run(Prepared prepared, Control control) {
            this.prepared = prepared;
            this.plan = prepared.plan;
            this.control = control;
        }

        Map<String, Object> hacer() throws IOException, InterruptedException {
            String motivoFormato = null;
            RevisionResponse.Parsed parsed = null;
            while (parsed == null && llamadas < MAX_LLAMADAS) {
                llamadas++;
                AgentRunner.RunResult res = llamar(motivoFormato);
                String out = salida(res);
                redactarIntento(res.runDir());
                salida = out;
                intento = res.runDir().toString();
                registrarGasto(out);
                String cambio = cambio();
                if (control.cancelled()) {
                    return terminar(PARADA, conCambio(control.motivo(), cambio), List.of(), 0, 0, null);
                }
                if (res.timedOut()) {
                    return terminar(NO_VALE, conCambio("tiempo agotado (" + config.revision().timeoutSec() + " s)", cambio),
                            List.of(), 0, 0, null);
                }
                String fallo = fallo(res, out);
                if (fallo != null) {
                    return terminar(NO_VALE, conCambio(fallo, cambio), List.of(), 0, 0, null);
                }
                if (cambio != null) {
                    return terminar(NO_VALE, cambio, List.of(), 0, 0, null);
                }
                try {
                    parsed = RevisionResponse.parse(textoDelAgente(out));
                } catch (RevisionResponse.FormatException e) {
                    motivoFormato = e.getMessage();
                }
            }
            if (parsed == null) {
                return terminar(NO_VALE, "la respuesta no se pudo leer en " + llamadas + " llamada(s): " + motivoFormato,
                        List.of(), 0, 0, null);
            }
            return comprobar(parsed);
        }

        private AgentRunner.RunResult llamar(String motivoFormato) throws IOException, InterruptedException {
            RevisionPrompt.Input in = new RevisionPrompt.Input(plan.rama(), plan.base(), plan.asuntos(), plan.ficheros(),
                    plan.java(), plan.springBoot(),
                    String.join("", plan.incluidos().stream().map(Parte::text).toList()),
                    plan.sinRevisar(), config.revision().maxChars());
            String prompt = SecretRedactor.redact(RevisionPrompt.build(in, motivoFormato)).text();
            AgentInvocation inv = new AgentInvocation(prepared.repo.id(), "revision", prompt, prepared.root, "", plan.profile(),
                    plan.modelo(), plan.esfuerzo(), "", false, config.revision().timeoutSec(), 0, false);
            return new AgentRunner(config).execute(inv, null, control::attach, control::cancelled);
        }

        private void registrarGasto(String out) {
            AgentUsage usage = AgentUsage.parseText(plan.agente(), out);
            if (usage.model() != null && !usage.model().isBlank()) {
                modeloInformado = usage.model();
            }
            Double cifra = "claude".equals(plan.agente())
                    ? usage.costUsd()
                    : usage.nanoAiu() == null ? null : usage.nanoAiu() / CopilotUsage.NANO_PER_CREDIT;
            gastos.add(cifra);
        }

        /** Un fallo del entorno (cuota, red, sesión) o una salida con error: no se reintenta. */
        private String fallo(AgentRunner.RunResult res, String out) {
            Optional<AgentErrorClassifier.Match> clase = AgentErrorClassifier.classify(res);
            if (clase.isPresent()) {
                return clase.get().formatMessage();
            }
            if (res.exitCode() != 0) {
                String err = res.stderr() == null ? "" : res.stderr().strip();
                return "el agente terminó con error (código " + res.exitCode() + ")"
                        + (err.isEmpty() ? "" : ": " + err.substring(0, Math.min(err.length(), 300)));
            }
            if ("claude".equals(plan.agente())) {
                Optional<Map<String, Object>> json = AgentUsage.parseLastJsonObject(out);
                if (json.isPresent() && Boolean.TRUE.equals(json.get().get("is_error"))) {
                    return "el agente devolvió un error: " + json.get().get("result");
                }
            }
            return null;
        }

        /** Lo que cambió en el repo desde antes de llamar al agente (su motivo), o null si sigue igual. */
        private String cambio() throws IOException, InterruptedException {
            List<String> cambios = plan.huella().cambiosHasta(RepoHuella.tomar(prepared.root, plan.base()));
            return cambios.isEmpty() ? null
                    : "el repo cambió durante la revisión (" + String.join("; ", cambios)
                            + "). IdeFalso no deshace nada: revisa el árbol y decide tú.";
        }

        /** Un motivo y, si el repo también cambió, eso: lo que pasó con el agente no tapa lo que pasó en el repo. */
        private String conCambio(String motivo, String cambio) {
            return cambio == null ? motivo : motivo + "; " + cambio;
        }

        /** El último mensaje del agente: finalText con copilot y el campo result con claude. */
        private String textoDelAgente(String out) {
            if ("claude".equals(plan.agente())) {
                return AgentUsage.parseLastJsonObject(out)
                        .map(json -> json.get("result") instanceof String s ? s : "")
                        .orElse("");
            }
            return CopilotUsage.parseText(out).finalText();
        }

        private Map<String, Object> comprobar(RevisionResponse.Parsed parsed) {
            List<Hallazgo> dichos = parsed.hallazgos();
            List<Hallazgo> aComprobar = dichos.subList(0, Math.min(MAX_COMPROBADOS, dichos.size()));
            CitaChecker.Fuente fuente = fuenteGit();
            List<Comprobado> buenos = new ArrayList<>();
            int noSalen = 0;
            Set<String> vistos = new LinkedHashSet<>();
            for (Hallazgo h : aComprobar) {
                Optional<Comprobado> c = CitaChecker.comprobar(h, fuente, plan.diff());
                if (c.isEmpty()) {
                    noSalen++;
                } else if (vistos.add(h.regla() + "|" + c.get().fichero() + "|" + h.lado() + "|" + c.get().linea())) {
                    buenos.add(c.get());
                }
            }
            if (noSalen * 2 > aComprobar.size()) {
                return terminar(NO_VALE, "más de la mitad de las citas (" + noSalen + " de " + aComprobar.size()
                        + ") no están en el código", List.of(), 0, 0, null);
            }
            return terminar(buenos.isEmpty() ? SIN_HALLAZGOS : CON_HALLAZGOS, null, buenos, noSalen,
                    dichos.size() - aComprobar.size(), parsed.falta());
        }

        private CitaChecker.Fuente fuenteGit() {
            return (fichero, lado) -> {
                boolean antes = "antes".equals(lado);
                String ref = antes ? plan.mergeBase() : plan.head();
                String path = antes ? plan.diff().pathInBase(fichero) : fichero;
                try {
                    return GitClient.blobAtRef(prepared.root, ref, path, MAX_BLOB_BYTES).map(RevisionService::decodificar);
                } catch (IOException e) {
                    return Optional.empty();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return Optional.empty();
                }
            };
        }

        Map<String, Object> terminar(
                String estado, String motivo, List<Comprobado> buenos, int descartados, int sinComprobar, String falta) {
            Map<String, Object> m = identidad(prepared.repo, plan);
            m.put("hora", Instant.now().minusMillis((System.nanoTime() - inicio) / 1_000_000L).toString());
            m.put("estado", estado);
            m.put("motivo", motivo == null ? null : redactar(motivo));
            m.put("modeloInformado", modeloInformado);
            m.put("llamadas", llamadas);
            m.put("duracionMs", (System.nanoTime() - inicio) / 1_000_000L);
            m.put("gasto", gasto());
            m.put("intento", intento);
            m.put("parcial", !plan.sinRevisar().isEmpty());
            m.put("ficherosRevisados", plan.incluidos().size());
            m.put("ficherosTotal", plan.ficheros().size());
            m.put("sinRevisar", plan.sinRevisar());
            m.put("descartados", descartados);
            m.put("sinComprobar", sinComprobar);
            m.put("falta", redactar(falta == null ? "" : falta));
            m.put("salidaFinal", redactar(cola(redactar(salida))));
            List<Map<String, Object>> hs = new ArrayList<>();
            for (Comprobado c : buenos) {
                Map<String, Object> h = RevisionStore.map();
                RevisionRule regla = RevisionRule.of(c.hallazgo().regla()).orElse(RevisionRule.R8);
                h.put("regla", regla.name());
                h.put("reglaNombre", regla.nombre());
                h.put("fichero", redactar(c.fichero()));
                h.put("lado", c.hallazgo().lado());
                h.put("linea", c.linea());
                h.put("lineaCorregida", c.lineaCorregida());
                if (c.lineaCorregida()) {
                    h.put("lineaDicha", c.lineaDicha());
                }
                h.put("enCambio", c.enCambio());
                h.put("cita", redactar(c.hallazgo().cita()));
                h.put("que_pasa", redactar(c.hallazgo().quePasa()));
                hs.add(h);
            }
            m.put("hallazgos", hs);
            try {
                store.write(prepared.repo.id(), m);
            } catch (IOException e) {
                throw new IllegalStateException("no se pudo guardar la revisión: " + e.getMessage(), e);
            }
            return m;
        }

        /** La suma de las llamadas si todas traen cifra; si falta una, null: «sin medir», nunca 0. */
        private Map<String, Object> gasto() {
            if (gastos.isEmpty() || gastos.stream().anyMatch(g -> g == null)) {
                return null;
            }
            double total = gastos.stream().mapToDouble(Double::doubleValue).sum();
            Map<String, Object> g = RevisionStore.map();
            g.put("claude".equals(plan.agente()) ? "usd" : "creditos", Math.round(total * 1_000_000d) / 1_000_000d);
            return g;
        }
    }

    private static String redactar(String text) {
        return SecretRedactor.redact(text).text();
    }

    private static String cola(String text) {
        return text.length() <= SALIDA_FINAL_CHARS ? text : text.substring(text.length() - SALIDA_FINAL_CHARS);
    }

    static String corto(String hash) {
        return hash.length() > 7 ? hash.substring(0, 7) : hash;
    }

    /** La salida del intento, leída del fichero para que un recorte de la memoria no la parta. */
    /** Lo que el agente escribió, sin secretos: stdout.log, salida.txt y error.txt se guardan ya limpios. */
    private static void redactarIntento(Path runDir) throws IOException {
        for (String nombre : List.of("stdout.log", "salida.txt", "error.txt")) {
            Path f = runDir.resolve(nombre);
            if (!Files.isRegularFile(f)) {
                continue;
            }
            if (Files.size(f) > MAX_SALIDA_BYTES) {
                Files.writeString(f, "salida de más de 16 MB: no se guarda porque no se puede limpiar de secretos\n",
                        StandardCharsets.UTF_8);
                continue;
            }
            SecretRedactor.Result limpio = SecretRedactor.redact(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
            if (limpio.hasRedactions()) {
                Files.writeString(f, limpio.text(), StandardCharsets.UTF_8);
            }
        }
    }

    private static String salida(AgentRunner.RunResult res) throws IOException {
        Path log = res.runDir().resolve("stdout.log");
        if (Files.isRegularFile(log) && Files.size(log) <= MAX_SALIDA_BYTES) {
            return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        }
        return res.stdout();
    }

    private static String decodificar(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    // ------------------------------------------------------------------------------------------ al leer

    /**
     * Lo guardado más lo que se calcula al leer: vigente (HEAD y merge-base de ahora son los de la revisión) y
     * ficherosConCambios (los ficheros con hallazgos que hoy tienen cambios sin commit). Con conPrevia, también lo que
     * se sabe antes de lanzar: el modelo, el esfuerzo, el tope y si se puede lanzar.
     */
    public Map<String, Object> current(RepoConfig repo, boolean conPrevia) throws IOException, InterruptedException {
        Optional<Map<String, Object>> guardada = store.read(repo.id());
        if (guardada.isPresent() && EN_CURSO.equals(guardada.get().get("estado"))) {
            guardada = Optional.of(soltarSiNadieLaLleva(repo, guardada.get()));
        }
        Map<String, Object> out = RevisionStore.map();
        if (guardada.isEmpty()) {
            out.put("hay", false);
        } else {
            out.putAll(guardada.get());
            out.put("hay", true);
            vigencia(repo, out);
        }
        if (conPrevia && !EN_CURSO.equals(out.get("estado"))) {
            out.put("previa", previa(repo));
        }
        return out;
    }

    /**
     * EN_CURSO sin nadie con el cerrojo es de un servidor que se cayó: pasa a PARADA. Se toma el cerrojo y se vuelve a leer,
     * para no pisar una revisión que acaba justo ahora.
     */
    private Map<String, Object> soltarSiNadieLaLleva(RepoConfig repo, Map<String, Object> leida) throws IOException {
        try (EscrituraLock lock = EscrituraLock.acquire(config.escrituraLockFile(repo.id()), repo.id())) {
            Map<String, Object> otra = store.read(repo.id()).orElse(leida);
            if (!EN_CURSO.equals(otra.get("estado"))) {
                return otra;
            }
            Map<String, Object> parada = new LinkedHashMap<>(otra);
            parada.put("estado", PARADA);
            parada.put("motivo", "el servidor se reinició");
            store.write(repo.id(), parada);
            return parada;
        } catch (EscrituraLock.BusyException e) {
            return leida;
        }
    }

    private void vigencia(RepoConfig repo, Map<String, Object> out) throws IOException, InterruptedException {
        String head = String.valueOf(out.get("head"));
        String mergeBase = String.valueOf(out.get("mergeBase"));
        String headAhora = "";
        String mergeBaseAhora = "";
        Set<String> sinCommit = new LinkedHashSet<>();
        Path root = repo.path().toRealPath();
        if (GitClient.isGitRepo(root)) {
            headAhora = GitClient.headSha(root);
            String baseRef = GitClient.resolveBaseRef(root, PrConfig.load(root).ramaBase());
            mergeBaseAhora = baseRef.isBlank() ? "" : GitClient.mergeBase(root, baseRef, "HEAD");
            for (GitClient.StatusEntry e : GitClient.statusEntries(root)) {
                sinCommit.add(e.path());
            }
        }
        boolean vigente = head.equals(headAhora) && mergeBase.equals(mergeBaseAhora);
        out.put("vigente", vigente);
        out.put("headActual", headAhora);
        out.put("mergeBaseActual", mergeBaseAhora);
        if (!vigente) {
            out.put("motivoNoVigente", head.equals(headAhora)
                    ? "la rama cambió desde la revisión (la base pasó de " + corto(mergeBase) + " a " + corto(mergeBaseAhora) + ")"
                    : "la rama cambió desde la revisión (" + corto(head) + " → " + corto(headAhora) + ")");
        }
        List<String> conCambios = new ArrayList<>();
        if (out.get("hallazgos") instanceof List<?> hs) {
            for (Object h : hs) {
                if (h instanceof Map<?, ?> m && m.get("fichero") instanceof String f && sinCommit.contains(f) && !conCambios.contains(f)) {
                    conCambios.add(f);
                }
            }
        }
        out.put("ficherosConCambios", conCambios);
    }

    /** Lo que se sabe antes de lanzar: con qué se lanzaría y, si no se puede, por qué. No toma el cerrojo. */
    private Map<String, Object> previa(RepoConfig repo) throws IOException, InterruptedException {
        Map<String, Object> m = RevisionStore.map();
        RevisionSettings s;
        try {
            s = config.revision();
        } catch (IllegalArgumentException e) {
            m.put("lanzable", false);
            m.put("motivo", e.getMessage());
            return m;
        }
        m.put("agente", s.agent());
        m.put("modelo", modeloEfectivo());
        m.put("esfuerzo", s.effort());
        m.put("topeCreditos", s.maxCredits().isEmpty() || !"copilot".equals(s.agent()) ? null : Double.valueOf(s.maxCredits()));
        try {
            Plan plan = plan(repo, repo.path().toRealPath(), false);
            m.put("lanzable", true);
            m.put("topeCreditos", plan.topeCreditos().isEmpty() ? null : Double.valueOf(plan.topeCreditos()));
            m.put("ficheros", plan.ficheros().size());
            m.put("commits", plan.commits());
        } catch (IllegalArgumentException e) {
            m.put("lanzable", false);
            m.put("motivo", e.getMessage());
        }
        return m;
    }

    /** El código de salida de `ide revisar` para un estado: con hallazgos 1; sin hallazgos 0; no vale, parada o en curso 3. */
    public static int exitCode(Object estado) {
        return switch (String.valueOf(estado)) {
            case CON_HALLAZGOS -> 1;
            case SIN_HALLAZGOS -> 0;
            default -> 3;
        };
    }
}
