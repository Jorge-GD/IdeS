import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Comprueba el README (P2) contra el código. Java de un fichero, sin dependencias; no forma parte de las cuatro baterías.
 *
 * <pre>
 *   java tests/ReadmeCheck.java            desde la raíz del repo; sale con 0 si todo cuadra y con 1 si no
 * </pre>
 *
 * Saca el inventario de funcionalidades del código (órdenes y opciones de la CLI, puntos HTTP de docs/api.md,
 * vistas y acciones de la ventana, claves de configuración, lanzadores y skills), lo escribe en
 * docs/funcionalidades.tsv y exige que cada entrada salga en el README, en la lista completa
 * (docs/funcionalidades.md, que el README enlaza) o en docs/readme-fuera.tsv con su motivo. Así el README
 * cuenta lo importante y la lista completa lleva el resto. Además comprueba los enlaces y las anclas de los dos
 * ficheros, las tablas del README (4 columnas como mucho), sus bloques de código (100 caracteres por línea,
 * salvo mermaid) y las capturas (pareja clara y oscura en un picture, 250 KB cada una y 4 MB en total).
 */
public final class ReadmeCheck {

    private static final int MAX_TABLE_COLS = 4;
    private static final int MAX_CODE_LINE = 100;
    private static final long MAX_IMG_BYTES = 250L * 1024L;
    private static final long MAX_IMG_TOTAL = 4L * 1024L * 1024L;
    /** La lista completa de funcionalidades, legible; el README lleva lo importante y la enlaza. */
    private static final String LISTA = "docs/funcionalidades.md";

    private record Item(String id, String tipo, String nombre, String ref, List<String> contexto) {
        Item(String id, String tipo, String nombre, String ref) {
            this(id, tipo, nombre, ref, List.of());
        }
    }

    private final Path root;
    private final List<String> errors = new ArrayList<>();
    private final Map<Path, List<String>> cache = new HashMap<>();
    private final LinkedHashMap<String, Item> inventory = new LinkedHashMap<>();

    private ReadmeCheck(Path root) {
        this.root = root;
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length > 0 ? args[0] : "").toAbsolutePath().normalize();
        ReadmeCheck rc = new ReadmeCheck(root);
        int code = rc.run();
        System.exit(code);
    }

    private int run() throws IOException {
        collectCli();
        collectHttp();
        collectWeb();
        collectConfig();
        collectLaunchers();
        writeInventory();

        List<String> readme = lines(Path.of("README.md"));
        List<String> lista = lines(Path.of(LISTA));
        if (lista.isEmpty()) {
            errors.add(LISTA + " no existe o está vacío");
        } else if (!String.join("\n", readme).contains("](" + LISTA + ")")) {
            errors.add("README.md no enlaza la lista completa " + LISTA);
        }
        List<String> docs = new ArrayList<>(readme);
        docs.addAll(lista);
        Map<String, String> fuera = readOutside();
        checkCoverage(docs, fuera);
        checkCliGuard(docs);
        checkLinks(Path.of("README.md"), readme);
        checkLinks(Path.of(LISTA), lista);
        checkTablesAndCode(readme);
        checkImages(readme);

        Map<String, Integer> porTipo = new TreeMap<>();
        for (Item it : inventory.values()) {
            porTipo.merge(it.tipo(), 1, Integer::sum);
        }
        int fueraUsados = 0;
        for (String id : fuera.keySet()) {
            if (inventory.containsKey(id)) {
                fueraUsados++;
            }
        }
        System.out.println("Inventario: " + inventory.size() + " funcionalidades " + porTipo);
        System.out.println("En el README o en " + LISTA + ": " + (inventory.size() - fueraUsados) + "; en docs/readme-fuera.tsv: " + fueraUsados);
        if (errors.isEmpty()) {
            System.out.println("ReadmeCheck: todo en orden");
            return 0;
        }
        for (String e : errors) {
            System.out.println("FALLO " + e);
        }
        System.out.println("ReadmeCheck: " + errors.size() + " fallos");
        return 1;
    }

    // ------------------------------------------------------------------------------------------------ ficheros

    private List<String> lines(Path rel) throws IOException {
        Path abs = rel.isAbsolute() ? rel : root.resolve(rel);
        List<String> cached = cache.get(abs);
        if (cached != null) {
            return cached;
        }
        List<String> l = Files.isRegularFile(abs) ? Files.readAllLines(abs, StandardCharsets.UTF_8) : List.of();
        cache.put(abs, l);
        return l;
    }

    private void add(Item item) {
        inventory.putIfAbsent(item.id(), item);
    }

    private static String ref(String file, int line) {
        return file + ":" + line;
    }

    // ------------------------------------------------------------------------------------------------ CLI

    private static final Pattern MAIN_CASE = Pattern.compile("^\\s*case\\s+((?:\"[^\"]+\"\\s*,?\\s*)+)->\\s*(.*)$");
    private static final Pattern HANDLER = Pattern.compile("(?:ide\\.(\\w+)\\.)?(?:(\\w+)\\.)?(\\w+)\\(");
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]+)\"");
    private static final Pattern OPT_EQUALS_A = Pattern.compile("\"(--?[A-Za-z][\\w-]*)\"\\.equals\\(");
    private static final Pattern OPT_EQUALS_B = Pattern.compile("\\.equals\\(\"(--?[A-Za-z][\\w-]*)\"\\)");
    private static final Pattern OPT_STARTS = Pattern.compile("startsWith\\(\"(--[A-Za-z][\\w-]*)\"\\)");
    private static final Pattern VALUE_OPTIONS = Pattern.compile("(\\w+)_VALUE_OPTIONS\\s*=\\s*Set\\.of\\((.*)\\)");
    private static final Pattern SUB_CASE = Pattern.compile("^\\s*case\\s+\"([a-z][a-z-]*)\"\\s*->\\s*(.*)$");
    private static final Pattern SUB_EQUALS = Pattern.compile("\"([a-z][a-z-]*)\"\\.equals\\(args\\[1\\]\\)");
    private static final Pattern USAGE_ALT = Pattern.compile("ide (\\w+) (?:\\[[^\\]]*\\] )*<([a-z-]+(?:\\|[a-z-]+)+)>");

    /** Un handler: fichero y método (nulo = el fichero entero, para las clases de una sola orden). */
    private record Handler(String file, String method) {}

    private void collectCli() throws IOException {
        String ide = "src/ide/Ide.java";
        List<String> src = lines(Path.of(ide));
        int start = -1;
        for (int i = 0; i < src.size(); i++) {
            if (src.get(i).contains("return switch (args[0])")) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            errors.add("src/ide/Ide.java: no encuentro el `switch (args[0])` de las órdenes");
            return;
        }
        for (int i = start + 1; i < src.size() && !src.get(i).trim().equals("};"); i++) {
            Matcher m = MAIN_CASE.matcher(src.get(i));
            if (!m.matches()) {
                continue;
            }
            List<String> names = new ArrayList<>();
            Matcher q = QUOTED.matcher(m.group(1));
            while (q.find()) {
                names.add(q.group(1));
            }
            if (names.contains("help")) {
                add(new Item("cli:help", "cli", "ide help", ref(ide, i + 1)));
                continue;
            }
            String cmd = names.get(0);
            add(new Item("cli:" + cmd, "cli", "ide " + cmd, ref(ide, i + 1)));
            Matcher h = HANDLER.matcher(m.group(2));
            if (!h.find()) {
                continue;
            }
            String pkg = h.group(1);
            String cls = h.group(2);
            String method = h.group(3);
            String file = cls == null ? ide : "src/ide/" + (pkg == null ? "" : pkg + "/") + cls + ".java";
            scanCommand(cmd, new Handler(file, "handle".equals(method) && cls != null ? null : method));
        }
    }

    /** Subórdenes y opciones de una orden: lo que cae en los métodos de sus subórdenes es de la suboden. */
    private void scanCommand(String cmd, Handler h) throws IOException {
        int[] all = region(h.file(), h.method());
        List<String> src = lines(Path.of(h.file()));
        Map<String, Handler> subs = new LinkedHashMap<>();
        Map<String, Integer> subLine = new LinkedHashMap<>();
        for (int i = all[0]; i <= all[1]; i++) {
            String l = src.get(i - 1);
            Matcher c = SUB_CASE.matcher(l);
            if (c.matches()) {
                String sub = c.group(1);
                Matcher hm = HANDLER.matcher(c.group(2));
                subs.putIfAbsent(sub, hm.find() && !c.group(2).trim().startsWith("{") && hm.group(2) == null ? new Handler(h.file(), hm.group(3)) : null);
                subLine.putIfAbsent(sub, i);
            }
            Matcher e = SUB_EQUALS.matcher(l);
            if (e.find()) {
                String sub = e.group(1);
                String call = String.join(" ", src.subList(i - 1, Math.min(i + 2, src.size())));
                Matcher hm = Pattern.compile("return\\s+(\\w+)\\.(\\w+)\\(").matcher(call);
                String file = h.file();
                Handler sh = null;
                if (hm.find()) {
                    file = "src/ide/" + h.file().substring("src/ide/".length(), h.file().lastIndexOf('/') + 1) + hm.group(1) + ".java";
                    sh = new Handler(file, hm.group(2));
                }
                subs.putIfAbsent(sub, sh);
                subLine.putIfAbsent(sub, i);
            }
            Matcher u = USAGE_ALT.matcher(l);
            while (u.find()) {
                if (u.group(1).equals(cmd) && l.contains("Uso:")) {
                    for (String alt : u.group(2).split("\\|")) {
                        subs.putIfAbsent(alt, null);
                        subLine.putIfAbsent(alt, i);
                    }
                }
            }
        }
        Set<Integer> inSub = new HashSet<>();
        for (Map.Entry<String, Handler> e : subs.entrySet()) {
            String sub = e.getKey();
            add(new Item("cli:" + cmd + ":" + sub, "cli", "ide " + cmd + " " + sub, ref(h.file(), subLine.get(sub)),
                    List.of(cmd, sub)));
            Handler sh = e.getValue();
            if (sh != null) {
                int[] r = region(sh.file(), sh.method());
                if (sh.file().equals(h.file())) {
                    for (int i = r[0]; i <= r[1]; i++) {
                        inSub.add(i);
                    }
                }
                addOptions(cmd + ":" + sub, "ide " + cmd + " " + sub, sh.file(), r, List.of(cmd, sub));
            }
        }
        // Opciones de la orden que no caen en el método de una suborden
        addOptionsExcluding(cmd, "ide " + cmd, h.file(), all, inSub, List.of(cmd));
        // Opciones que la orden declara en una constante CMD_VALUE_OPTIONS = Set.of("--x", ...)
        for (int i = 1; i <= src.size(); i++) {
            Matcher c = VALUE_OPTIONS.matcher(src.get(i - 1));
            if (c.find() && c.group(1).equalsIgnoreCase(cmd)) {
                Matcher q = QUOTED.matcher(c.group(2));
                while (q.find()) {
                    add(new Item("opt:" + cmd + ":" + q.group(1), "opcion", "ide " + cmd + " " + q.group(1), ref(h.file(), i), List.of(cmd)));
                }
            }
        }
    }

    private void addOptions(String idBase, String nombre, String file, int[] r, List<String> ctx) throws IOException {
        addOptionsExcluding(idBase, nombre, file, r, Set.of(), ctx);
    }

    private void addOptionsExcluding(String idBase, String nombre, String file, int[] r, Set<Integer> skip, List<String> ctx)
            throws IOException {
        List<String> src = lines(Path.of(file));
        for (int i = r[0]; i <= r[1]; i++) {
            if (skip.contains(i)) {
                continue;
            }
            String l = src.get(i - 1);
            List<String> found = new ArrayList<>();
            for (Pattern p : List.of(OPT_EQUALS_A, OPT_EQUALS_B, OPT_STARTS)) {
                Matcher m = p.matcher(l);
                while (m.find()) {
                    found.add(m.group(1));
                }
            }
            if (l.trim().startsWith("case ") && l.contains("->")) {
                Matcher q = QUOTED.matcher(l.substring(0, l.indexOf("->")));
                while (q.find()) {
                    if (q.group(1).startsWith("-")) {
                        found.add(q.group(1));
                    }
                }
            }
            for (String opt : found) {
                if (opt.equals("--help") || opt.equals("-h")) {
                    continue;
                }
                add(new Item("opt:" + idBase + ":" + opt, "opcion", nombre + " " + opt, ref(file, i), ctx));
            }
        }
    }

    /** Líneas (1-based, ambas incluidas) del método o del fichero entero. */
    private int[] region(String file, String method) throws IOException {
        List<String> src = lines(Path.of(file));
        if (method == null) {
            return new int[] {1, src.size()};
        }
        Pattern decl = Pattern.compile("^ {4}(?:public |private |protected )?static\\s+[\\w<>\\[\\],.? ]+\\s+" + Pattern.quote(method) + "\\(");
        for (int i = 0; i < src.size(); i++) {
            if (decl.matcher(src.get(i)).find()) {
                int end = src.size();
                for (int j = i + 1; j < src.size(); j++) {
                    String l = src.get(j);
                    if (l.matches("^ {4}[A-Za-z@/].*")) {
                        end = j;
                        break;
                    }
                }
                return new int[] {i + 1, end};
            }
        }
        errors.add(file + ": no encuentro el método " + method);
        return new int[] {1, 0};
    }

    // ------------------------------------------------------------------------------------------------ HTTP

    private static final Pattern API_ROW = Pattern.compile("^\\|\\s*`(GET|POST|PUT|DELETE)`\\s*\\|\\s*`([^`]+)`\\s*\\|");
    private static final Pattern ROUTE = Pattern.compile("Route\\.(?:exact|withRunId)\\(\"(GET|POST|PUT|DELETE)\",\\s*\"([^\"]+)\"");

    private void collectHttp() throws IOException {
        String server = "src/ide/server/IdeServer.java";
        List<String> srv = lines(Path.of(server));
        Map<String, Integer> registered = new LinkedHashMap<>();
        for (int i = 0; i < srv.size(); i++) {
            Matcher m = ROUTE.matcher(srv.get(i));
            if (m.find()) {
                registered.put(m.group(1) + " " + m.group(2), i + 1);
            }
        }
        int rootLine = indexOf(srv, "\"/\".equals(path)");
        int webLine = indexOf(srv, "path.startsWith(\"/web/\")");
        List<String> api = lines(Path.of("docs/api.md"));
        Set<String> documented = new HashSet<>();
        for (int i = 0; i < api.size(); i++) {
            Matcher m = API_ROW.matcher(api.get(i));
            if (!m.find()) {
                continue;
            }
            String method = m.group(1);
            String path = m.group(2);
            String key = method + " " + path;
            documented.add(key);
            int line;
            if (path.equals("/")) {
                line = rootLine;
            } else if (path.startsWith("/web/")) {
                line = webLine;
            } else {
                line = registered.getOrDefault(key, 0);
            }
            if (line <= 0) {
                errors.add("docs/api.md:" + (i + 1) + ": " + key + " no está registrado en " + server);
                continue;
            }
            add(new Item("http:" + method + ":" + path, "http", path, ref(server, line)));
        }
        for (Map.Entry<String, Integer> e : registered.entrySet()) {
            if (!documented.contains(e.getKey())) {
                errors.add(server + ":" + e.getValue() + ": " + e.getKey() + " está registrado y falta en docs/api.md");
            }
        }
    }

    private static int indexOf(List<String> src, String needle) {
        for (int i = 0; i < src.size(); i++) {
            if (src.get(i).contains(needle)) {
                return i + 1;
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------------------------------------ ventana

    private void collectWeb() throws IOException {
        String app = "src/ide/web/app.js";
        List<String> a = lines(Path.of(app));
        boolean in = false;
        for (int i = 0; i < a.size(); i++) {
            String l = a.get(i);
            if (l.contains("const SHORTCUTS = [")) {
                in = true;
                continue;
            }
            if (in && l.trim().equals("];")) {
                break;
            }
            Matcher m = Pattern.compile("^\\s*\\[\"([^\"]+)\",\\s*\"([^\"]+)\"\\]").matcher(l);
            if (in && m.find()) {
                add(new Item("web:atajo:" + m.group(1), "ventana", m.group(1), ref(app, i + 1)));
            }
        }
        String pal = "src/ide/web/palette.js";
        List<String> p = lines(Path.of(pal));
        boolean cmds = false;
        for (int i = 0; i < p.size(); i++) {
            String l = p.get(i);
            if (l.contains("const cmds = [")) {
                cmds = true;
            }
            if (cmds && l.contains("return cmds;")) {
                break;
            }
            Matcher m = Pattern.compile("\\{ label: \"([^\"]+)\"").matcher(l);
            if (cmds && m.find()) {
                add(new Item("web:comando:" + m.group(1), "ventana", m.group(1), ref(pal, i + 1)));
            }
        }
        String core = "src/ide/web/entrega-core.js";
        List<String> c = lines(Path.of(core));
        for (int i = 0; i < c.size(); i++) {
            Matcher m = Pattern.compile("\\{ id: \"(prepush|checks|sonar)\", name: \"([^\"]+)\"").matcher(c.get(i));
            if (m.find()) {
                add(new Item("web:paso:" + m.group(2), "ventana", m.group(2), ref(core, i + 1)));
            }
        }
        String html = "src/ide/web/index.html";
        List<String> h = lines(Path.of(html));
        boolean chat = false;
        for (int i = 0; i < h.size(); i++) {
            String l = h.get(i);
            if (l.contains("class=\"pane-chat\"")) {
                chat = true;
            } else if (l.contains("</aside>")) {
                chat = false;
            }
            Matcher v = Pattern.compile("class=\"act-btn[^\"]*\"[^>]*title=\"([^\"]+)\"").matcher(l);
            if (v.find()) {
                add(new Item("web:vista:" + v.group(1), "ventana", v.group(1), ref(html, i + 1)));
            }
            Matcher t = Pattern.compile("class=\"bp-tab[^\"]*\"[^>]*>([A-Za-zÁÉÍÓÚáéíóúñ]+)").matcher(l);
            if (t.find()) {
                add(new Item("web:panel:" + t.group(1), "ventana", t.group(1), ref(html, i + 1)));
            }
            if (chat) {
                Matcher e = Pattern.compile("<(?:button|select|input|textarea)[^>]*(?:aria-label|title)=\"([^\"]+)\"").matcher(l);
                if (e.find()) {
                    String label = e.group(1).replaceAll("\\s*\\([^)]*\\)\\s*$", "");
                    add(new Item("web:chat:" + label, "ventana", label, ref(html, i + 1)));
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ configuración

    private void collectConfig() throws IOException {
        configKeys("src/ide/AppConfig.java", "config", Map.of("jdk.", "jdk.<versión>", "agent.command.", "agent.command.<agente>"));
        configKeys("src/ide/pr/PrConfig.java", "pr", Map.of("checks.pista.", "checks.pista.<check>"));
        configKeys("src/ide/pr/SonarConfig.java", "pr", Map.of("sonar.alias.", "sonar.alias.<alias>"));
    }

    private void configKeys(String file, String kind, Map<String, String> prefixes) throws IOException {
        List<String> src = lines(Path.of(file));
        Pattern key = Pattern.compile("(?<!System\\.)getProperty\\(\"([a-z][\\w.]*)\"");
        Pattern pre = Pattern.compile("(?:startsWith\\(|prefix = )\"([a-z][\\w.]*\\.)\"");
        for (int i = 0; i < src.size(); i++) {
            Matcher m = key.matcher(src.get(i));
            while (m.find()) {
                add(new Item("cfg:" + kind + ":" + m.group(1), ("config".equals(kind) ? "config" : "config-pr"), m.group(1), ref(file, i + 1)));
            }
            Matcher p = pre.matcher(src.get(i));
            while (p.find()) {
                String name = prefixes.get(p.group(1));
                if (name != null) {
                    add(new Item("cfg:" + kind + ":" + name, ("config".equals(kind) ? "config" : "config-pr"), name, ref(file, i + 1)));
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ lanzadores y skills

    private void collectLaunchers() throws IOException {
        for (String f : List.of("ide.sh", "ide.ps1", "prueba-vdi.ps1")) {
            if (Files.isRegularFile(root.resolve(f))) {
                add(new Item("lanz:" + f, "lanzador", f, ref(f, 1)));
            }
        }
        Pattern env = Pattern.compile("IDEFALSO_[A-Z_]+");
        for (String f : List.of("ide.sh", "ide.ps1", "src/ide/AppConfig.java")) {
            List<String> src = lines(Path.of(f));
            for (int i = 0; i < src.size(); i++) {
                Matcher m = env.matcher(src.get(i));
                while (m.find()) {
                    add(new Item("env:" + m.group(), "entorno", m.group(), ref(f, i + 1)));
                }
            }
        }
        Path skills = root.resolve("skills");
        if (Files.isDirectory(skills)) {
            try (Stream<Path> s = Files.list(skills)) {
                for (Path p : s.filter(x -> x.toString().endsWith(".md")).sorted().toList()) {
                    String name = p.getFileName().toString();
                    add(new Item("skill:" + name, "skill", "skills/" + name, ref("skills/" + name, 1)));
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ salida

    private void writeInventory() throws IOException {
        StringBuilder sb = new StringBuilder("id\ttipo\tnombre\tfichero:linea\n");
        for (Item it : inventory.values()) {
            sb.append(it.id()).append('\t').append(it.tipo()).append('\t').append(it.nombre()).append('\t')
                    .append(it.ref()).append('\n');
        }
        Path out = root.resolve("docs/funcionalidades.tsv");
        String text = sb.toString();
        if (!Files.exists(out) || !Files.readString(out, StandardCharsets.UTF_8).equals(text)) {
            Files.writeString(out, text, StandardCharsets.UTF_8);
        }
    }

    private Map<String, String> readOutside() throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        List<String> l = lines(Path.of("docs/readme-fuera.tsv"));
        if (l.isEmpty()) {
            errors.add("docs/readme-fuera.tsv no existe o está vacío");
            return out;
        }
        for (int i = 1; i < l.size(); i++) {
            if (l.get(i).isBlank()) {
                continue;
            }
            String[] c = l.get(i).split("\t", -1);
            if (c.length < 2 || c[0].isBlank() || c[1].isBlank()) {
                errors.add("docs/readme-fuera.tsv:" + (i + 1) + ": cada fila lleva id y motivo");
                continue;
            }
            if (out.put(c[0], c[1]) != null) {
                errors.add("docs/readme-fuera.tsv:" + (i + 1) + ": id repetido " + c[0]);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------ cobertura

    /** @param docs las líneas del README seguidas de las de la lista completa */
    private void checkCoverage(List<String> docs, Map<String, String> fuera) {
        String text = String.join("\n", docs);
        for (Item it : inventory.values()) {
            boolean escrita = mentioned(it, text, docs);
            boolean enFuera = fuera.containsKey(it.id());
            if (!escrita && !enFuera) {
                errors.add("ni en el README ni en " + LISTA + " ni con motivo: " + it.id() + " (" + it.nombre() + ", " + it.ref() + ")");
            } else if (escrita && enFuera) {
                errors.add("está escrita y también en docs/readme-fuera.tsv: " + it.id());
            }
        }
        for (String id : fuera.keySet()) {
            if (!inventory.containsKey(id)) {
                errors.add("docs/readme-fuera.tsv: el id " + id + " ya no está en el inventario");
            }
        }
    }

    /**
     * Prueba de la propia comprobación: si del README y de la lista se quitan las menciones literales de una orden
     * de la CLI, la comprobación tiene que notarlo. Si no lo nota, la protege otra palabra suelta y no la orden.
     */
    private void checkCliGuard(List<String> docs) {
        String text = String.join("\n", docs);
        for (Item it : inventory.values()) {
            if (!it.tipo().equals("cli") || !mentioned(it, text, docs)) {
                continue;
            }
            String sin = text;
            for (String form : cliForms(it)) {
                sin = sin.replace(form, "");
            }
            if (mentioned(it, sin, List.of(sin.split("\n")))) {
                errors.add("autoprueba: sin sus menciones literales, " + it.id() + " sigue contando como escrita");
            }
        }
    }

    private static List<String> cliForms(Item it) {
        return it.id().equals("cli:help") ? List.of("ide help", "ide --help") : List.of(it.nombre());
    }

    private static boolean mentioned(Item it, String text, List<String> readme) {
        switch (it.tipo()) {
            case "opcion" -> {
                String opt = it.nombre().substring(it.nombre().lastIndexOf(' ') + 1);
                Pattern o = Pattern.compile("(?<![\\w-])" + Pattern.quote(opt) + "(?![\\w-])");
                for (String l : readme) {
                    if (!o.matcher(l).find()) {
                        continue;
                    }
                    boolean all = true;
                    for (String w : it.contexto()) {
                        if (!Pattern.compile("(?<![\\w-])" + Pattern.quote(w) + "(?![\\w-])").matcher(l).find()) {
                            all = false;
                            break;
                        }
                    }
                    if (all) {
                        return true;
                    }
                }
                return false;
            }
            case "cli" -> {
                // Solo cuenta `ide <orden>` con límites de palabra: «ps» suelta está en «https» y «pasos».
                for (String form : cliForms(it)) {
                    if (Pattern.compile("(?<![\\w-])" + Pattern.quote(form) + "(?![\\w-])").matcher(text).find()) {
                        return true;
                    }
                }
                return false;
            }
            case "http" -> {
                // La raíz «/» está en cualquier texto: una ruta solo cuenta si se nombra con su camino entero.
                return it.nombre().length() > 1 && text.contains(it.nombre());
            }
            default -> {
                return text.contains(it.nombre());
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ enlaces

    private static final Pattern MD_LINK = Pattern.compile("!?\\[[^\\]]*\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)");
    private static final Pattern HTML_REF = Pattern.compile("(?:href|src|srcset)=\"([^\"]+)\"");

    /** Comprueba los enlaces de un fichero Markdown; las rutas relativas parten de su carpeta, como en GitHub. */
    private void checkLinks(Path md, List<String> mdLines) throws IOException {
        Set<String> ownAnchors = anchors(mdLines);
        boolean fence = false;
        for (int i = 0; i < mdLines.size(); i++) {
            String l = mdLines.get(i);
            if (l.trim().startsWith("```")) {
                fence = !fence;
                continue;
            }
            if (fence) {
                continue;
            }
            List<String> targets = new ArrayList<>();
            Matcher m = MD_LINK.matcher(l);
            while (m.find()) {
                targets.add(m.group(1));
            }
            Matcher h = HTML_REF.matcher(l);
            while (h.find()) {
                targets.add(h.group(1));
            }
            for (String t : targets) {
                checkTarget(md, t, i + 1, ownAnchors);
            }
        }
    }

    private void checkTarget(Path md, String target, int line, Set<String> ownAnchors) throws IOException {
        if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) {
            return;
        }
        String path = target;
        String anchor = "";
        int hash = target.indexOf('#');
        if (hash >= 0) {
            path = target.substring(0, hash);
            anchor = target.substring(hash + 1);
        }
        String where = md + ":" + line;
        if (path.isEmpty()) {
            if (!ownAnchors.contains(anchor)) {
                errors.add(where + ": la ancla #" + anchor + " no existe");
            }
            return;
        }
        Path dir = md.getParent() == null ? root : root.resolve(md.getParent());
        Path file = dir.resolve(path).normalize();
        if (!file.startsWith(root) || !Files.exists(file)) {
            errors.add(where + ": el enlace " + target + " no existe");
            return;
        }
        if (!anchor.isEmpty() && path.endsWith(".md") && !anchors(lines(root.relativize(file))).contains(anchor)) {
            errors.add(where + ": la ancla #" + anchor + " no existe en " + path);
        }
    }

    /** Anclas de los títulos como las calcula GitHub: minúsculas, sin signos, espacios a guiones, -1 si se repite. */
    static Set<String> anchors(List<String> md) {
        Set<String> out = new HashSet<>();
        Map<String, Integer> seen = new HashMap<>();
        boolean fence = false;
        for (String l : md) {
            if (l.trim().startsWith("```")) {
                fence = !fence;
                continue;
            }
            if (fence) {
                continue;
            }
            Matcher m = Pattern.compile("^#{1,6}\\s+(.*?)\\s*#*\\s*$").matcher(l);
            if (!m.matches()) {
                continue;
            }
            String t = m.group(1).replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1").replaceAll("[`*_]", "");
            String slug = t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} _-]", "").replace(' ', '-');
            int n = seen.merge(slug, 1, Integer::sum) - 1;
            out.add(n == 0 ? slug : slug + "-" + n);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------ tablas y código

    private void checkTablesAndCode(List<String> readme) {
        boolean fence = false;
        boolean mermaid = false;
        for (int i = 0; i < readme.size(); i++) {
            String l = readme.get(i);
            if (l.trim().startsWith("```")) {
                if (!fence) {
                    mermaid = l.trim().startsWith("```mermaid");
                }
                fence = !fence;
                continue;
            }
            if (fence) {
                if (!mermaid && l.length() > MAX_CODE_LINE) {
                    errors.add("README.md:" + (i + 1) + ": línea de código de " + l.length() + " caracteres (máximo " + MAX_CODE_LINE + ")");
                }
                continue;
            }
            if (l.trim().startsWith("|") && i + 1 < readme.size() && readme.get(i + 1).trim().matches("\\|[\\s:|-]+\\|?")
                    && (i == 0 || !readme.get(i - 1).trim().startsWith("|"))) {
                int cols = cells(l);
                if (cols > MAX_TABLE_COLS) {
                    errors.add("README.md:" + (i + 1) + ": tabla de " + cols + " columnas (máximo " + MAX_TABLE_COLS + ")");
                }
            }
        }
    }

    private static int cells(String row) {
        String r = row.trim().replace("\\|", "");
        r = r.replaceAll("`[^`]*`", "");
        if (r.startsWith("|")) {
            r = r.substring(1);
        }
        if (r.endsWith("|")) {
            r = r.substring(0, r.length() - 1);
        }
        return r.split("\\|", -1).length;
    }

    // ------------------------------------------------------------------------------------------------ capturas

    private static final Pattern PICTURE = Pattern.compile("<picture>(.*?)</picture>", Pattern.DOTALL);
    private static final Pattern IMG_SRC = Pattern.compile("<img[^>]*\\ssrc=\"([^\"]+)\"");
    private static final Pattern SRC_DARK = Pattern.compile("<source[^>]*prefers-color-scheme:\\s*dark[^>]*srcset=\"([^\"]+)\"");
    private static final Pattern SRC_DARK2 = Pattern.compile("<source[^>]*srcset=\"([^\"]+)\"[^>]*prefers-color-scheme:\\s*dark");

    private void checkImages(List<String> readme) throws IOException {
        String text = String.join("\n", readme);
        Set<String> inPicture = new HashSet<>();
        Set<String> all = new HashSet<>();
        Matcher pm = PICTURE.matcher(text);
        while (pm.find()) {
            String body = pm.group(1);
            Matcher img = IMG_SRC.matcher(body);
            String claro = img.find() ? img.group(1) : null;
            Matcher d = SRC_DARK.matcher(body);
            String oscuro = d.find() ? d.group(1) : null;
            if (oscuro == null) {
                Matcher d2 = SRC_DARK2.matcher(body);
                oscuro = d2.find() ? d2.group(1) : null;
            }
            if (claro == null || oscuro == null) {
                errors.add("README.md: un <picture> sin la pareja clara (img) y oscura (source con prefers-color-scheme: dark)");
                continue;
            }
            inPicture.add(claro);
            inPicture.add(oscuro);
            if (!claro.endsWith("-claro.png") || !oscuro.equals(claro.replace("-claro.png", "-oscuro.png"))) {
                errors.add("README.md: la pareja " + claro + " / " + oscuro + " no es X-claro.png / X-oscuro.png");
            }
        }
        Pattern imagen = Pattern.compile("(?:<img[^>]*\\ssrc=\"|!\\[[^\\]]*\\]\\()([^\")\\s]+)");
        Matcher im = imagen.matcher(text);
        while (im.find()) {
            all.add(im.group(1));
        }
        Matcher suelta = imagen.matcher(PICTURE.matcher(text).replaceAll(""));
        while (suelta.find()) {
            errors.add("README.md: la imagen " + suelta.group(1) + " está fuera de un <picture>");
        }
        all.addAll(inPicture);
        long total = 0;
        for (String img : new java.util.TreeSet<>(all)) {
            if (img.startsWith("http")) {
                continue;
            }
            Path f = root.resolve(img);
            if (!Files.isRegularFile(f)) {
                errors.add("la imagen " + img + " no existe");
                continue;
            }
            long size = Files.size(f);
            total += size;
            if (size > MAX_IMG_BYTES) {
                errors.add("la imagen " + img + " pesa " + size / 1024 + " KB (máximo " + MAX_IMG_BYTES / 1024 + " KB)");
            }
            if (!inPicture.contains(img)) {
                errors.add("la imagen " + img + " no está en un <picture> con su pareja clara y oscura");
            }
        }
        if (total > MAX_IMG_TOTAL) {
            errors.add("las imágenes pesan " + total / 1024 + " KB en total (máximo " + MAX_IMG_TOTAL / 1024 + " KB)");
        }
        Path imgDir = root.resolve("docs/img");
        if (Files.isDirectory(imgDir)) {
            try (Stream<Path> s = Files.list(imgDir)) {
                for (Path p : s.sorted().toList()) {
                    String rel = "docs/img/" + p.getFileName();
                    if (!all.contains(rel)) {
                        errors.add("la imagen " + rel + " no sale en el README");
                    }
                }
            }
        }
        System.out.println("Imágenes: " + all.size() + ", " + total / 1024 + " KB en total");
    }
}
