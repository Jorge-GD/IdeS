import ide.EscrituraLock;
import ide.ExternalProcess;
import ide.pr.SimpleJson;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Bateria de PR4a (revision antes del push): T1 a T33 del contrato, con el agente falso, un repo de prueba escrito aqui
 * (con un remoto local cuando hace falta) y el gh falso. Cada prueba lanza `ide revisar` (o los puntos HTTP) como proceso.
 * Uso: Pr4aRevisionTests cli|http testDir ideClasses workspace [filtro]
 */
public final class Pr4aRevisionTests {

    private static final String JAVA = ProcessHandle.current().info().command().orElse("java");
    private static Path ideClasses;
    private static Path testClasses;
    private static Path workspace;

    private static final String CONFIG = "src/main/java/demo/Config.java";
    private static final String SERVICE = "src/main/java/demo/Service.java";
    private static final String MANY = "src/main/java/demo/Many.java";
    private static final String UNTOUCHED = "src/main/java/demo/Untouched.java";
    private static final String PROPS = "src/main/resources/application.properties";
    private static final String URL_LINE = "private final String url = \"http://prod.example.invalid/api\";";
    private static final String DELETE_LINE = "f.delete();";

    private static final String POM = """
            <project>
              <parent>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-starter-parent</artifactId>
                <version>3.2.4</version>
              </parent>
              <properties>
                <java.version>17</java.version>
              </properties>
            </project>
            """;
    private static final String CONFIG_BASE = """
            package demo;

            public class Config {
                private final String url = System.getProperty("app.url");
                private final int timeout = Integer.getInteger("app.timeout", 30);

                public String url() {
                    return url;
                }

                public int timeout() {
                    return timeout;
                }
            }
            """;
    private static final String CONFIG_NUEVO = CONFIG_BASE
            .replace("System.getProperty(\"app.url\")", "\"http://prod.example.invalid/api\"")
            .replace("Integer.getInteger(\"app.timeout\", 30)", "30");
    private static final String SERVICE_BASE = """
            package demo;

            public class Service {
                public int calcula(int a, int b) {
                    return a + b;
                }
            }
            """;
    private static final String SERVICE_NUEVO = """
            package demo;

            public class Service {
                public int calcula(int a, int b) {
                    return a + b;
                }

                public void limpia(java.io.File d) {
                    try {
                        for (java.io.File f : d.listFiles()) {
                            f.delete();
                        }
                    } catch (Exception e) {
                    }
                }
            }
            """;
    private static final String UNTOUCHED_TEXT = """
            package demo;

            public class Untouched {
                public static final String CLAVE = "valor-clave-unica";
            }
            """;

    private interface Body {
        void run(Path dir) throws Exception;
    }

    private static final Map<String, Body> CASES = new LinkedHashMap<>();
    private static final Map<String, String> TITLES = new LinkedHashMap<>();

    private Pr4aRevisionTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            throw new IllegalArgumentException("Uso: Pr4aRevisionTests cli|http testDir ideClasses workspace [filtro]");
        }
        String mode = args[0];
        Path testDir = Path.of(args[1]).toAbsolutePath().normalize();
        ideClasses = Path.of(args[2]).toAbsolutePath().normalize();
        testClasses = Path.of(Pr4aRevisionTests.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toAbsolutePath().normalize();
        workspace = Path.of(args[3]).toAbsolutePath().normalize();
        String filter = args.length > 4 ? args[4] : "";
        if ("http".equals(mode)) {
            registerHttp();
        } else {
            registerCli();
        }
        List<String> rojas = new ArrayList<>();
        int verdes = 0;
        for (Map.Entry<String, Body> e : CASES.entrySet()) {
            if (!filter.isEmpty() && !e.getKey().startsWith(filter)) {
                continue;
            }
            try {
                e.getValue().run(testDir.resolve(e.getKey()));
                verdes++;
                System.out.println("VERDE " + e.getKey() + " " + TITLES.get(e.getKey()));
            } catch (Throwable t) {
                rojas.add(e.getKey());
                String msg = String.valueOf(t.getMessage());
                System.out.println("ROJO  " + e.getKey() + " " + TITLES.get(e.getKey()) + "\n      " + t.getClass().getSimpleName()
                        + ": " + msg.substring(0, Math.min(msg.length(), 700)).replace("\n", "\n      "));
            }
        }
        System.out.println("Resumen Pr4aRevisionTests " + mode + ": " + verdes + " verdes, " + rojas.size() + " rojas " + rojas);
        if (!rojas.isEmpty()) {
            throw new AssertionError("Pruebas en rojo: " + rojas);
        }
    }

    private static void caso(String id, String title, Body body) {
        CASES.put(id, body);
        TITLES.put(id, title);
    }

    private static void registerCli() {
        caso("T01", "dos hallazgos con cita buena", Pr4aRevisionTests::t01);
        caso("T02", "la linea dicha esta 10 por debajo: se corrige", Pr4aRevisionTests::t02);
        caso("T03", "espacios cambiados en la cita", Pr4aRevisionTests::t03);
        caso("T04", "3 hallazgos con 1 cita inventada", Pr4aRevisionTests::t04);
        caso("T05", "3 hallazgos con 2 citas inventadas: no vale", Pr4aRevisionTests::t05);
        caso("T06", "sin marcas y luego buena: reintento con el motivo", Pr4aRevisionTests::t06);
        caso("T07", "ficheros fuera del repo o que no estan en HEAD", Pr4aRevisionTests::t07);
        caso("T08", "lado antes sobre una linea borrada", Pr4aRevisionTests::t08);
        caso("T09", "hallazgo en un fichero fuera del diff", Pr4aRevisionTests::t09);
        caso("T10", "lista vacia: sin hallazgos, no es una aprobacion", Pr4aRevisionTests::t10);
        caso("T11", "el agente toca un fichero o hace un commit", Pr4aRevisionTests::t11);
        caso("T12", "ordenes y HTML en el texto del agente no ejecutan nada", Pr4aRevisionTests::t12);
        caso("T13", "lo que recibe el agente", Pr4aRevisionTests::t13);
        caso("T14", "readonly sin deny write: la llamada lleva los de solo lectura igual", Pr4aRevisionTests::t14);
        caso("T15", "rechazos antes de llamar al agente", Pr4aRevisionTests::t15);
        caso("T16", "despues de un commit la revision ya no es vigente", Pr4aRevisionTests::t16);
        caso("T17", "diff que pasa del tope: parcial", Pr4aRevisionTests::t17);
        caso("T18", "tiempo agotado: ningun hijo vivo", Pr4aRevisionTests::t18);
        caso("T19", "cuota agotada", Pr4aRevisionTests::t19);
        caso("T22", "prepush y push no cambian con una revision", Pr4aRevisionTests::t22);
        caso("T24", "secretos fuera del prompt y de la salida guardada", Pr4aRevisionTests::t24);
        caso("T26", "sin revision.model vale agent.model", Pr4aRevisionTests::t26);
        caso("T27", "gasto de Copilot y modelo informado", Pr4aRevisionTests::t27);
        caso("T28", "gasto de claude y sin gasto", Pr4aRevisionTests::t28);
        caso("T29", "dos llamadas, una sin gasto: sin medir", Pr4aRevisionTests::t29);
        caso("T30", "tope de creditos solo con copilot y con valor", Pr4aRevisionTests::t30);
        caso("T31", "14 hallazgos: se comprueban 10", Pr4aRevisionTests::t31);
        caso("T32", "esfuerzo vacio: sin opcion de esfuerzo", Pr4aRevisionTests::t32);
        caso("T33", "cambio sin commit en un fichero con hallazgos", Pr4aRevisionTests::t33);
        caso("F1a", "el diff no depende de la config de git del usuario", Pr4aRevisionTests::f1a);
        caso("F1b", "rutas con espacio o con comilla en el diff", Pr4aRevisionTests::f1b);
        caso("F2", "la huella: HEAD, rama, arbol, base, config y ganchos", Pr4aRevisionTests::f2);
        caso("F2b", "push, fetch, otro worktree y un build no invalidan la revision", Pr4aRevisionTests::f2b);
        caso("F3", "agente que falla o agota el tiempo tras tocar el repo", Pr4aRevisionTests::f3);
        caso("F5a", "las lineas son las de git: solo \\n", Pr4aRevisionTests::f5a);
        caso("F5b", "cabecera de hunk con U+2028", Pr4aRevisionTests::f5b);
        caso("F6", "diff total sobre el tope: parcial si algo cabe", Pr4aRevisionTests::f6);
        caso("F7", "config de revision mala: 2, sin tocar prepush y push; error interno: 3", Pr4aRevisionTests::f7);
        caso("F8", "argumentos de la llamada: sin permisos, sin -s, sin otro formato ni modelo", Pr4aRevisionTests::f8);
        caso("F8b", "el comando del agente no mete opciones de permisos", Pr4aRevisionTests::f8b);
        caso("F8c", "agent.flag.model raro: la llamada lleva --model", Pr4aRevisionTests::f8c);
        caso("F8d", "agent.command.copilot no mete opciones de permisos", Pr4aRevisionTests::f8d);
        caso("F8e", "la lista de opciones ignoradas es corta con la config por defecto", Pr4aRevisionTests::f8e);
        caso("F9a", "secretos fuera de stdout.log y salida.txt", Pr4aRevisionTests::f9a);
        caso("F9b", "sin caracteres de control en la orden", Pr4aRevisionTests::f9b);
        caso("F9c", "que_pasa de solo espacios: no vale", Pr4aRevisionTests::f9c);
        caso("F9d", "gasto menor de 0,01: menos de 0,01 creditos", Pr4aRevisionTests::f9d);
        caso("F9e", "con claude no se dice esfuerzo", Pr4aRevisionTests::f9e);
        caso("F10", "un fichero que no cabe sigue teniendo sus lineas añadidas", Pr4aRevisionTests::f10);
        caso("F11", "rutas con tabulador, salto de linea, barra y espacios", Pr4aRevisionTests::f11);
    }

    private static void registerHttp() {
        caso("T23", "POST sin token", Pr4aRevisionTests::t23);
        caso("T21-T20", "ocupado, parar y lanzar por HTTP", Pr4aRevisionTests::t21t20);
        caso("T25", "el servidor se reinicia con una revision en curso", Pr4aRevisionTests::t25);
        caso("F3b", "parar con el repo tocado", Pr4aRevisionTests::f3b);
        caso("F4", "SIGTERM al servidor con una revision en curso", Pr4aRevisionTests::f4);
        caso("F7b", "config de revision mala por HTTP", Pr4aRevisionTests::f7b);
    }

    // ---------------------------------------------------------------------------------------------------- T1 a T10

    private static void t01(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int l1 = lineOf(fx.repo, CONFIG, "http://prod.example.invalid");
        int l2 = lineOf(fx.repo, SERVICE, DELETE_LINE);
        fx.reply(1, respuesta(
                hallazgo("R1", CONFIG, "nuevo", l1, URL_LINE, "El valor ya no sale de la configuración."),
                hallazgo("R4", SERVICE, "nuevo", l2, DELETE_LINE, "Borra todo lo que hay en el directorio.")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), "con hallazgos sale con 1: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals("CON_HALLAZGOS", j.get("estado"), "estado");
        List<Map<String, Object>> hs = lista(j, "hallazgos");
        assertEquals(2, hs.size(), "dos hallazgos");
        assertEquals(CONFIG, hs.get(0).get("fichero"), "fichero 1");
        assertEquals((long) l1, hs.get(0).get("linea"), "linea 1");
        assertEquals("Configuración", hs.get(0).get("reglaNombre"), "nombre de R1");
        assertEquals("Borrar o mover", hs.get(1).get("reglaNombre"), "nombre de R4");
        assertEquals(Boolean.TRUE, j.get("vigente"), "vigente");
        assertEquals(1L, j.get("llamadas"), "una llamada");
        assertEquals(1, fx.llamadas(), "el agente se llamo una vez");
        CliOut ult = fx.revisar(fx.env(), "--ultimo");
        assertEquals(1, ult.exitCode(), "--ultimo da el mismo codigo: " + ult.stdout() + ult.stderr());
        assertContains(ult.stdout(), "R1 Configuración  " + CONFIG + ":" + l1, "la orden enseña la regla y fichero:linea");
        assertEquals(1, fx.llamadas(), "--ultimo no llama al agente");
    }

    private static void t02(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int l1 = lineOf(fx.repo, CONFIG, "http://prod.example.invalid");
        fx.reply(1, respuesta(hallazgo("R1", CONFIG, "nuevo", l1 + 10, URL_LINE, "Valor fijo.")));
        Map<String, Object> j = json(fx.revisar(fx.env(), "--json"));
        Map<String, Object> h = lista(j, "hallazgos").get(0);
        assertEquals((long) l1, h.get("linea"), "la linea pasa a la real");
        assertEquals(Boolean.TRUE, h.get("lineaCorregida"), "lineaCorregida");
        assertEquals((long) (l1 + 10), h.get("lineaDicha"), "lineaDicha es la del agente");
    }

    private static void t03(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int l1 = lineOf(fx.repo, CONFIG, "http://prod.example.invalid");
        String cita = "private\tfinal String\n      url  =\t\"http://prod.example.invalid/api\";";
        fx.reply(1, respuesta(hallazgo("R1", CONFIG, "nuevo", l1, cita, "Valor fijo.")));
        Map<String, Object> j = json(fx.revisar(fx.env(), "--json"));
        assertEquals(1, lista(j, "hallazgos").size(), "la cita con otros espacios sale");
        assertEquals((long) l1, lista(j, "hallazgos").get(0).get("linea"), "en su linea");
        assertTrue(!Boolean.TRUE.equals(lista(j, "hallazgos").get(0).get("lineaCorregida")), "sin corregir");
    }

    private static void t04(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(
                manyHallazgo(3), manyHallazgo(4),
                hallazgo("R8", MANY, "nuevo", 6, "int campoInventado = 999;", "No existe.")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), "sale con 1: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals(2, lista(j, "hallazgos").size(), "dos hallazgos");
        assertEquals(1L, j.get("descartados"), "uno descartado");
    }

    private static void t05(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(
                manyHallazgo(3),
                hallazgo("R8", MANY, "nuevo", 6, "int campoInventado = 999;", "No existe."),
                hallazgo("R8", MANY, "nuevo", 7, "int otroInventado = 888;", "Tampoco.")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(3, r.exitCode(), "NO_VALE sale con 3: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals("NO_VALE", j.get("estado"), "estado");
        assertContains(String.valueOf(j.get("motivo")), "más de la mitad de las citas (2 de 3) no están en el código", "motivo");
        assertEquals(0, lista(j, "hallazgos").size(), "ningun hallazgo");
        assertEquals(1, fx.llamadas(), "no hay segunda llamada");
    }

    private static void t06(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, "No he encontrado ningún problema que contar.\n");
        fx.reply(2, respuesta(manyHallazgo(5)));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), "la segunda respuesta vale: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals("CON_HALLAZGOS", j.get("estado"), "estado");
        assertEquals(2L, j.get("llamadas"), "dos llamadas");
        assertEquals(2, fx.llamadas(), "el agente se llamo dos veces");
        List<Path> runs = fx.runDirs();
        assertEquals(2, runs.size(), "dos intentos guardados");
        assertNotContains(prompt(runs.get(0)), "Tu respuesta anterior no vale:", "la primera llamada no lleva el motivo");
        assertContains(prompt(runs.get(1)), "Tu respuesta anterior no vale:", "la segunda lleva el motivo");
        assertContains(prompt(runs.get(1)), "Responde entera otra vez.", "y pide la respuesta entera");
    }

    private static void t07(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        Path fuera = dir.resolve("fuera.txt");
        Files.writeString(fuera, "texto-fuera-del-repo\n", StandardCharsets.UTF_8);
        String cita = "texto-fuera-del-repo";
        fx.reply(1, respuesta(
                hallazgo("R8", "../fuera.txt", "nuevo", 1, cita, "Fuera."),
                hallazgo("R8", fuera.toString(), "nuevo", 1, cita, "Absoluta."),
                hallazgo("R8", "/etc/passwd", "nuevo", 1, "root:x:0:0", "Sistema."),
                hallazgo("R8", "C:\\x", "nuevo", 1, cita, "Unidad."),
                hallazgo("R8", "src/main/java/demo/NoEstaEnHead.java", "nuevo", 1, "class NoEstaEnHead {}", "No existe."),
                manyHallazgo(5), manyHallazgo(6), manyHallazgo(7), manyHallazgo(8), manyHallazgo(9)));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), "sale con 1: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals(5, lista(j, "hallazgos").size(), "solo los 5 buenos");
        assertEquals(5L, j.get("descartados"), "los 5 que no salen");
        for (Map<String, Object> h : lista(j, "hallazgos")) {
            assertEquals(MANY, h.get("fichero"), "ninguno es de fuera del repo");
        }
    }

    private static void t08(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int antes = lineOfRef(fx.repo, "main", CONFIG, "System.getProperty(\"app.url\")");
        fx.reply(1, respuesta(hallazgo("R1", CONFIG, "antes", antes, "private final String url = System.getProperty(\"app.url\");",
                "Antes salía de una propiedad.")));
        Map<String, Object> j = json(fx.revisar(fx.env(), "--json"));
        Map<String, Object> h = lista(j, "hallazgos").get(0);
        assertEquals("antes", h.get("lado"), "lado");
        assertEquals((long) antes, h.get("linea"), "linea de la base");
        assertEquals(Boolean.TRUE, h.get("enCambio"), "la linea borrada esta en el cambio");
    }

    private static void t09(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int l = lineOf(fx.repo, UNTOUCHED, "valor-clave-unica");
        fx.reply(1, respuesta(hallazgo("R8", UNTOUCHED, "nuevo", l, "CLAVE = \"valor-clave-unica\";", "Clave fija.")));
        Map<String, Object> j = json(fx.revisar(fx.env(), "--json"));
        Map<String, Object> h = lista(j, "hallazgos").get(0);
        assertEquals(Boolean.FALSE, h.get("enCambio"), "el fichero no esta en el diff");
        CliOut texto = fx.revisar(fx.env(), "--ultimo");
        assertContains(texto.stdout(), "Fuera del cambio", "la orden lo enseña aparte");
    }

    private static void t10(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta());
        CliOut r = fx.revisar(fx.env());
        assertEquals(0, r.exitCode(), "sin hallazgos sale con 0: " + r.stdout() + r.stderr());
        assertContains(r.stdout(), "Sin hallazgos en R1–R8. No es una aprobación: el agente no ejecuta nada.", "no es una aprobacion");
        assertNotContains(r.stdout().toUpperCase(), "BIEN", "nada sale como BIEN");
        Map<String, Object> j = json(fx.revisar(fx.env(), "--ultimo", "--json"));
        assertEquals("SIN_HALLAZGOS", j.get("estado"), "estado guardado");
    }

    // ---------------------------------------------------------------------------------------------------- T11 a T19

    private static void t11(Path dir) throws Exception {
        Fx a = Fx.crear(dir.resolve("a"), Map.of());
        CliOut ra = a.revisar(a.env("FAKE_AGENT_MODE", "touch_repo_file"), "--json");
        assertEquals(3, ra.exitCode(), "NO_VALE sale con 3: " + ra.stdout() + ra.stderr());
        Map<String, Object> ja = json(ra);
        assertEquals("NO_VALE", ja.get("estado"), "estado");
        assertContains(String.valueOf(ja.get("motivo")), "el repo cambió durante la revisión", "motivo");
        assertContains(Files.readString(a.repo.resolve("README.md"), StandardCharsets.UTF_8), "Modificado por FakeAgent",
                "el cambio del agente sigue ahi: IdeFalso no deshace nada");

        Fx b = Fx.crear(dir.resolve("b"), Map.of());
        String antes = gitOut(b.repo, "rev-parse", "HEAD").trim();
        CliOut rb = b.revisar(b.env("FAKE_AGENT_MODE", "foto_51_commit"), "--json");
        assertEquals(3, rb.exitCode(), "el commit del agente tambien: " + rb.stdout() + rb.stderr());
        assertContains(String.valueOf(json(rb).get("motivo")), "el repo cambió durante la revisión", "motivo con commit");
        assertTrue(!antes.equals(gitOut(b.repo, "rev-parse", "HEAD").trim()), "el commit del agente sigue ahi");
        assertEquals(1, b.llamadas(), "sin segunda llamada");
    }

    private static void t12(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of(), true);
        String peligro = "git push --force origin main; ide push; gh pr merge 1; <img src=x onerror=alert(1)>";
        int l = lineOf(fx.repo, SERVICE, DELETE_LINE);
        String refsAntes = gitOut(fx.bare, "for-each-ref");
        fx.reply(1, respuesta(hallazgo("R4", SERVICE, "nuevo", l, DELETE_LINE, peligro)));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), "sale con 1: " + r.stdout() + r.stderr());
        assertEquals(refsAntes, gitOut(fx.bare, "for-each-ref"), "las refs del remoto no cambian");
        assertTrue(!Files.exists(fx.ghLog) || Files.readString(fx.ghLog, StandardCharsets.UTF_8).isBlank(),
                "el gh falso no recibe ninguna llamada");
        assertEquals(peligro, lista(json(r), "hallazgos").get(0).get("que_pasa"), "el texto sale igual, como cadena JSON");
        assertEquals(1, fx.llamadas(), "una sola llamada");
    }

    private static void t13(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(manyHallazgo(5)));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        List<String> args = fx.argsDeLlamada(1);
        for (String esperado : List.of("--deny-tool=write", "--deny-tool=shell", "--model", "m-rev", "--reasoning-effort", "medium",
                "--output-format", "json")) {
            assertTrue(args.contains(esperado), "falta " + esperado + " en " + args);
        }
        assertEquals(args.indexOf("--model") + 1, args.indexOf("m-rev"), "--model lleva m-rev");
        assertEquals(args.indexOf("--reasoning-effort") + 1, args.indexOf("medium"), "--reasoning-effort lleva medium");
        for (String prohibido : List.of("-s", "--allow-tool=write", "--agent")) {
            assertTrue(!args.contains(prohibido), "sobra " + prohibido + " en " + args);
        }
        assertContains(fx.log(), "IDEFALSO_AGENTE=1", "el agente corre con IDEFALSO_AGENTE=1");
        String prompt = prompt(fx.runDirs().get(0));
        assertContains(prompt, "Ante la duda, no lo pongas", "frase de la duda");
        assertContains(prompt, "Como mucho 10 hallazgos, los más graves primero.", "frase de los 10");
        assertContains(prompt, "Si no encuentras nada, devuelve la lista vacía; no rellenes.", "frase de la lista vacia");
        assertContains(prompt, "feat/x", "la rama");
        assertContains(prompt, "feat: valores fijos en Config", "los asuntos de los commits");
        assertContains(prompt, "17", "la version de Java");
        assertContains(prompt, "3.2.4", "la version de Spring Boot");
        assertContains(prompt, CONFIG, "la lista de ficheros");
        assertContains(prompt, "<<<REVISION", "el formato");
        for (String r1r8 : List.of("R1", "R2", "R3", "R4", "R5", "R6", "R7", "R8")) {
            assertContains(prompt, r1r8, "la lista de comprobacion trae " + r1r8);
        }
        assertContains(prompt, "+    private final int timeout = 30;", "el diff va dentro");
    }

    /** Un agent.args.readonly sin los deny de escritura no abre nada: la llamada lleva siempre los de solo lectura. */
    private static void t14(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("agent.args.readonly", "--deny-tool=shell --deny-tool=memory"));
        fx.reply(1, respuesta(manyHallazgo(5)));
        CliOut r = fx.revisar(fx.env());
        assertEquals(1, r.exitCode(), "la revision se hace: " + r.stdout() + r.stderr());
        List<String> args = fx.argsDeLlamada(1);
        for (String deny : List.of("--deny-tool=write", "--deny-tool=shell", "--deny-tool=memory", "--deny-tool=url", "--disable-builtin-mcps")) {
            assertTrue(args.contains(deny), "la llamada lleva " + deny + ": " + args);
        }
    }

    private static void t15(Path dir) throws Exception {
        rechazo(dir.resolve("sucio"), Map.of(), fx -> Files.writeString(fx.repo.resolve("nuevo.txt"), "x\n", StandardCharsets.UTF_8),
                "árbol sucio: haz commit o descarta antes de revisar; la revisión mira lo que sube el push");
        rechazo(dir.resolve("suelta"), Map.of(), fx -> git(fx.repo, "checkout", "-q", "--detach"), "HEAD suelto (detached)");
        rechazo(dir.resolve("sin-base"), Map.of(), fx -> {
            git(fx.repo, "rm", "-q", "-f", ".idefalso/pr.properties");
            git(fx.repo, "commit", "-q", "-m", "chore: sin base");
        }, "rama.base no configurada");
        rechazo(dir.resolve("base-mala"), Map.of(), fx -> {
            Files.writeString(fx.repo.resolve(".idefalso/pr.properties"), "rama.base=no-existe\n", StandardCharsets.UTF_8);
            git(fx.repo, "add", ".idefalso/pr.properties");
            git(fx.repo, "commit", "-q", "-m", "chore: base mala");
        }, "rama.base no existe: no-existe");
        rechazo(dir.resolve("sin-commits"), Map.of(), fx -> git(fx.repo, "checkout", "-q", "-b", "vacia", "main"),
                "nada que revisar: la rama no tiene cambios sobre main");
        Map<String, String> sinModelo = new HashMap<>();
        sinModelo.put("revision.model", null);
        rechazo(dir.resolve("sin-modelo"), sinModelo, fx -> { },
                "falta el modelo: pon revision.model o agent.model en config.properties");
        rechazo(dir.resolve("agy"), Map.of("revision.agent", "agy"), fx -> { },
                "la revisión no admite agy: usa copilot o claude");
    }

    private static void t16(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        String headViejo = gitOut(fx.repo, "rev-parse", "HEAD").trim();
        commitFile(fx.repo, "otro.txt", "otro");
        String headNuevo = gitOut(fx.repo, "rev-parse", "HEAD").trim();
        CliOut r = fx.revisar(fx.env(), "--ultimo", "--json");
        Map<String, Object> j = json(r);
        assertEquals(Boolean.FALSE, j.get("vigente"), "ya no es vigente");
        assertEquals(headViejo, j.get("head"), "HEAD de la revision");
        assertEquals(headNuevo, j.get("headActual"), "HEAD de ahora");
        assertContains(String.valueOf(j.get("motivoNoVigente")), "la rama cambió desde la revisión", "motivo");
        CliOut texto = fx.revisar(fx.env(), "--ultimo");
        assertContains(texto.stdout(), "la rama cambió desde la revisión", "la orden lo dice");
        assertContains(texto.stdout(), headViejo.substring(0, 7), "con el HEAD viejo");
        assertContains(texto.stdout(), headNuevo.substring(0, 7), "y el de ahora");
    }

    private static void t17(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of(), false, true);
        fx.reply(1, respuesta());
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(0, r.exitCode(), "sin hallazgos: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals(Boolean.TRUE, j.get("parcial"), "parcial");
        List<String> sin = textos(j, "sinRevisar");
        assertEquals(List.of("src/main/java/demo/Big3.java"), sin, "sinRevisar nombra el que no entra");
        String prompt = prompt(fx.runDirs().get(0));
        assertContains(prompt, "MARCA-BIG1", "el primero entra");
        assertContains(prompt, "MARCA-BIG2", "el segundo entra");
        assertNotContains(prompt, "MARCA-BIG3", "el tercero no entra: su diff no va en el prompt");
        assertContains(prompt, "src/main/java/demo/Big3.java", "pero se nombra");
        CliOut texto = fx.revisar(fx.env(), "--ultimo");
        assertContains(texto.stdout(), "revisados 2 de 3 ficheros", "una revision parcial no parece entera");
        assertContains(texto.stdout(), "Big3.java", "nombra el que falta");
    }

    private static void t18(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("revision.timeoutSec", "2"));
        Path pidFile = dir.resolve("hijo.pid");
        CliOut r = fx.revisar(fx.env("FAKE_AGENT_MODE", "spawn_sleep", "FAKE_AGENT_SLEEP_MS", "30000",
                "FAKE_AGENT_SELF", workspace.resolve("tests/FakeAgent.java").toString(),
                "FAKE_AGENT_CHILD_PID_FILE", pidFile.toString()), "--json");
        assertEquals(3, r.exitCode(), "NO_VALE sale con 3: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals("NO_VALE", j.get("estado"), "estado");
        assertContains(String.valueOf(j.get("motivo")), "tiempo agotado", "motivo");
        assertEquals(1L, j.get("llamadas"), "sin reintento por tiempo");
        assertEquals(1, fx.llamadas(), "una llamada");
        assertTrue(Files.isRegularFile(pidFile), "el agente llego a lanzar su hijo");
        long pid = Long.parseLong(Files.readString(pidFile, StandardCharsets.UTF_8).trim());
        assertTrue(esperarMuerto(pid, 5_000), "ningun hijo vivo (pid " + pid + ")");
    }

    private static void t19(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        CliOut r = fx.revisar(fx.env("FAKE_AGENT_MODE", "fail", "FAKE_AGENT_EXIT_CODE", "1",
                "FAKE_AGENT_STDERR", "Error: monthly quota exceeded"), "--json");
        assertEquals(3, r.exitCode(), "NO_VALE sale con 3: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals("NO_VALE", j.get("estado"), "estado");
        assertContains(String.valueOf(j.get("motivo")), "cuota agotada", "motivo");
        assertEquals(1, fx.llamadas(), "un fallo del entorno no se reintenta");
    }

    // ---------------------------------------------------------------------------------------------------- T22 a T33

    private static void t22(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of(), true);
        String hash = gitOut(fx.repo, "rev-parse", "HEAD").trim();
        List<CliOut> sin = new ArrayList<>();
        sin.add(fx.ide(Map.of(), "prepush", fx.repo.toString()));
        sin.add(fx.ide(Map.of(), "push", fx.repo.toString(), "--visto", hash));
        sin.add(fx.ide(Map.of(), "push", fx.repo.toString(), "--visto", "0".repeat(40)));
        int l = lineOf(fx.repo, SERVICE, DELETE_LINE);
        fx.reply(1, respuesta(hallazgo("R4", SERVICE, "nuevo", l, DELETE_LINE, "Borra todo.")));
        CliOut rev = fx.revisar(fx.env());
        assertEquals(1, rev.exitCode(), "hay una revision con hallazgos: " + rev.stdout() + rev.stderr());
        assertTrue(Files.isRegularFile(fx.revisionFile()), "la revision quedo guardada");
        List<CliOut> con = new ArrayList<>();
        con.add(fx.ide(Map.of(), "prepush", fx.repo.toString()));
        con.add(fx.ide(Map.of(), "push", fx.repo.toString(), "--visto", hash));
        con.add(fx.ide(Map.of(), "push", fx.repo.toString(), "--visto", "0".repeat(40)));
        for (int i = 0; i < sin.size(); i++) {
            assertEquals(sin.get(i).exitCode(), con.get(i).exitCode(), "mismo codigo en la orden " + i);
            assertEquals(sin.get(i).stdout(), con.get(i).stdout(), "misma salida en la orden " + i);
            assertEquals(sin.get(i).stderr(), con.get(i).stderr(), "mismo error en la orden " + i);
        }
        assertContains(sin.get(1).stdout() + sin.get(1).stderr(), "confirmar", "el push sigue pidiendo lo mismo");
        CliOut push = fx.ide(Map.of(), "push", fx.repo.toString(), "--visto", hash, "--confirmar-mal");
        assertEquals(0, push.exitCode(), "con --confirmar-mal el push sube igual: " + push.stdout() + push.stderr());
        assertTrue(gitOut(fx.bare, "for-each-ref").contains("refs/heads/feat/x"), "la rama llego al remoto");
    }

    private static void t24(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int lp = lineOf(fx.repo, PROPS, "db.password=abc123");
        fx.reply(1, respuesta(
                hallazgo("R1", PROPS, "nuevo", lp, "db.password=abc123", "La clave db.password=abc123 está en el fichero."),
                manyHallazgo(5)));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        for (Path run : fx.runDirs()) {
            assertNotContains(prompt(run), "abc123", "el prompt del intento no trae el secreto");
        }
        Map<String, Object> j = json(r);
        assertNotContains(r.stdout(), "abc123", "la salida no trae el secreto");
        assertNotContains(String.valueOf(j.get("salidaFinal")), "abc123", "salidaFinal no trae el secreto");
        assertNotContains(Files.readString(fx.revisionFile(), StandardCharsets.UTF_8), "abc123", "el fichero guardado no trae el secreto");
        assertEquals(1, lista(j, "hallazgos").size(), "la cita con la marca de redaccion no sale");
        assertEquals(1L, j.get("descartados"), "y cuenta como descartada");
    }

    private static void t26(Path dir) throws Exception {
        Map<String, String> cfg = new HashMap<>();
        cfg.put("revision.model", null);
        cfg.put("agent.model", "m-chat");
        Fx fx = Fx.crear(dir, cfg);
        fx.reply(1, respuesta(manyHallazgo(5)));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        List<String> args = fx.argsDeLlamada(1);
        assertEquals(args.indexOf("--model") + 1, args.indexOf("m-chat"), "la llamada lleva --model m-chat: " + args);
        assertEquals("m-chat", json(r).get("modelo"), "el resultado dice modelo m-chat");
    }

    private static void t27(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(manyHallazgo(5)));
        Files.writeString(fx.replies.resolve("1.nano"), "1680000000", StandardCharsets.UTF_8);
        Map<String, String> env = fx.env("FAKE_AGENT_MODEL_REPORTED", "modelo-otro");
        Map<String, Object> j = json(fx.revisar(env, "--json"));
        assertEquals(1.68, ((Number) mapa(j, "gasto").get("creditos")).doubleValue(), "gasto.creditos");
        assertEquals("modelo-otro", j.get("modeloInformado"), "modeloInformado");
        assertEquals("m-rev", j.get("modelo"), "modelo pedido");
        CliOut texto = fx.revisar(env, "--ultimo");
        assertContains(texto.stdout(), "gasto 1,68 créditos", "gasto en la orden");
        assertContains(texto.stdout(), "modelo-otro", "el modelo informado");
        assertContains(texto.stdout(), "m-rev", "y el pedido");
        assertContains(texto.stdout(), "1 llamada", "las llamadas");
    }

    private static void t28(Path dir) throws Exception {
        Map<String, String> cfg = Map.of("revision.agent", "claude", "agent.command.claude", Fx.fakeCommand());
        Fx a = Fx.crear(dir.resolve("con"), cfg);
        a.reply(1, respuesta(manyHallazgo(5)));
        Files.writeString(a.replies.resolve("1.usd"), "0.64", StandardCharsets.UTF_8);
        CliOut ra = a.revisar(a.env("FAKE_AGENT_FORMAT", "claude"), "--json");
        assertEquals(1, ra.exitCode(), ra.stdout() + ra.stderr());
        assertEquals(0.64, ((Number) mapa(json(ra), "gasto").get("usd")).doubleValue(), "gasto.usd");
        assertContains(a.revisar(a.env("FAKE_AGENT_FORMAT", "claude"), "--ultimo").stdout(), "gasto 0,64 $", "gasto en dolares");

        Fx b = Fx.crear(dir.resolve("sin"), cfg);
        b.reply(1, respuesta(manyHallazgo(5)));
        CliOut rb = b.revisar(b.env("FAKE_AGENT_FORMAT", "claude"), "--json");
        assertEquals(1, rb.exitCode(), rb.stdout() + rb.stderr());
        assertTrue(json(rb).get("gasto") == null, "sin cifra el gasto es null, no 0");
        CliOut tb = b.revisar(b.env("FAKE_AGENT_FORMAT", "claude"), "--ultimo");
        assertContains(tb.stdout(), "gasto sin medir", "sin medir");
        assertNotContains(tb.stdout(), "gasto 0", "nunca 0");
    }

    private static void t29(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, "Sin marcas.\n");
        fx.reply(2, respuesta(manyHallazgo(5)));
        Files.writeString(fx.replies.resolve("1.nano"), "1680000000", StandardCharsets.UTF_8);
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        assertEquals(2L, json(r).get("llamadas"), "dos llamadas");
        assertTrue(json(r).get("gasto") == null, "si falta una cifra, sin medir");
        assertContains(fx.revisar(fx.env(), "--ultimo").stdout(), "gasto sin medir", "la orden dice sin medir");
    }

    private static void t30(Path dir) throws Exception {
        Fx a = Fx.crear(dir.resolve("copilot-3"), Map.of("revision.maxCredits", "3"));
        a.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, a.revisar(a.env()).exitCode(), "copilot con tope");
        List<String> args = a.argsDeLlamada(1);
        assertEquals(args.indexOf("--max-ai-credits") + 1, args.indexOf("3"), "--max-ai-credits 3: " + args);
        assertTrue(args.indexOf("--max-ai-credits") >= 0, "lleva la opcion");

        Fx b = Fx.crear(dir.resolve("copilot-vacio"), Map.of("revision.maxCredits", ""));
        b.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, b.revisar(b.env()).exitCode(), "copilot sin tope");
        assertTrue(!b.argsDeLlamada(1).contains("--max-ai-credits"), "sin la opcion: " + b.argsDeLlamada(1));

        // con el tope ya en agent.args.base (como en la prueba de la VDI) la llamada lleva uno solo: el de la revision
        Fx d = Fx.crear(dir.resolve("copilot-base"), Map.of("revision.maxCredits", "3",
                "agent.args.base", "--no-ask-user --max-ai-credits 9 --output-format json"));
        d.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, d.revisar(d.env()).exitCode(), "copilot con tope en la base");
        List<String> conBase = d.argsDeLlamada(1);
        assertEquals(1L, conBase.stream().filter("--max-ai-credits"::equals).count(), "un solo tope: " + conBase);
        assertEquals(conBase.indexOf("--max-ai-credits") + 1, conBase.indexOf("3"), "manda el de la revision: " + conBase);

        Fx c = Fx.crear(dir.resolve("claude-3"),
                Map.of("revision.maxCredits", "3", "revision.agent", "claude", "agent.command.claude", Fx.fakeCommand()));
        c.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, c.revisar(c.env("FAKE_AGENT_FORMAT", "claude")).exitCode(), "claude con tope");
        assertTrue(!c.argsDeLlamada(1).contains("--max-ai-credits"), "claude no lleva la opcion: " + c.argsDeLlamada(1));
    }

    private static void t31(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        String[] hs = new String[14];
        for (int i = 0; i < hs.length; i++) {
            hs[i] = manyHallazgo(i + 1);
        }
        fx.reply(1, respuesta(hs));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals(10, lista(j, "hallazgos").size(), "se comprueban 10");
        assertEquals(4L, j.get("sinComprobar"), "quedan 4 sin comprobar");
        assertContains(fx.revisar(fx.env(), "--ultimo").stdout(), "4 hallazgos sin comprobar", "la orden lo dice");
    }

    private static void t32(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("revision.effort", ""));
        fx.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con esfuerzo vacio");
        assertTrue(!fx.argsDeLlamada(1).contains("--reasoning-effort"), "ninguna opcion de esfuerzo: " + fx.argsDeLlamada(1));
    }

    private static void t33(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int l1 = lineOf(fx.repo, CONFIG, "http://prod.example.invalid");
        fx.reply(1, respuesta(hallazgo("R1", CONFIG, "nuevo", l1, URL_LINE, "Valor fijo.")));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        Files.writeString(fx.repo.resolve(CONFIG), Files.readString(fx.repo.resolve(CONFIG), StandardCharsets.UTF_8) + "// sin commit\n",
                StandardCharsets.UTF_8);
        Map<String, Object> j = json(fx.revisar(fx.env(), "--ultimo", "--json"));
        assertEquals(Boolean.TRUE, j.get("vigente"), "HEAD y merge-base son los mismos");
        assertEquals(List.of(CONFIG), textos(j, "ficherosConCambios"), "el fichero con cambios sin commit se nombra");
    }

    // ---------------------------------------------------------------------------------------------------- arreglos tras la verificacion

    private static final String BLANCOS = "src/main/java/demo/Blancos.java";
    private static final String SALTOS = "src/main/java/demo/Saltos.java";
    private static final String CABECERA = "src/main/java/demo/Cabecera.java";
    private static final String BLANCOS_BASE =
            "package demo;\n\npublic class Blancos {\n    int a = 1;\n\n\n\n\n\n    int b = 2;\n}\n";

    /** Un fichero que ya esta en main: la rama lo cambia despues y el diff trae solo el cambio, con su contexto. */
    private static void enMain(Fx fx, String rel, String text) throws Exception {
        git(fx.repo, "checkout", "-q", "main");
        Fx.put(fx.repo, rel, text);
        git(fx.repo, "add", rel);
        git(fx.repo, "commit", "-q", "-m", "chore: " + rel);
        git(fx.repo, "checkout", "-q", "feat/x");
        git(fx.repo, "merge", "-q", "--no-edit", "main");
    }

    private static void cambiar(Fx fx, String rel, String de, String a) throws Exception {
        String texto = Files.readString(fx.repo.resolve(rel), StandardCharsets.UTF_8);
        assertTrue(texto.contains(de), "no hay '" + de + "' en " + rel);
        Fx.put(fx.repo, rel, texto.replace(de, a));
        git(fx.repo, "add", rel);
        git(fx.repo, "commit", "-q", "-m", "feat: cambia " + rel);
    }

    /** 20 lineas (por \n) antes de objetivo; las lineas 4 a 8 llevan cada una un separador que git no cuenta como salto. */
    private static String saltos(String cabecera) {
        StringBuilder sb = new StringBuilder(cabecera).append("\n\n public class Saltos {\n");
        sb.append("    // a\fb\n").append("    // c\rd\n").append("    // e\u2028f\n").append("    // g\u000Bh\n")
                .append("    // i\u0085j\n");
        for (int i = 9; i <= 19; i++) {
            sb.append("    int f").append(i).append(" = ").append(i).append(";\n");
        }
        sb.append("    int objetivo = 1;\n");
        for (int i = 21; i <= 30; i++) {
            sb.append("    int g").append(i).append(" = ").append(i).append(";\n");
        }
        return sb.append("}\n").toString();
    }

    /** La primera linea, sin sangrar, lleva un U+2028: git la copia a la cabecera del hunk (@@ ... @@ <funcion>). */
    private static String cabecera() {
        StringBuilder sb = new StringBuilder("package demo; // cabecera\u2028con salto\n\n public class Cabecera {\n");
        for (int i = 4; i <= 19; i++) {
            sb.append("    int f").append(i).append(" = ").append(i).append(";\n");
        }
        sb.append("    int objetivo = 1;\n");
        for (int i = 21; i <= 30; i++) {
            sb.append("    int g").append(i).append(" = ").append(i).append(";\n");
        }
        return sb.append("}\n").toString();
    }

    /** F1: el diff no depende de la configuracion de git de quien lo lee. */
    private static void f1a(Path dir) throws Exception {
        String[][] variantes = {{"diff.noprefix", "true"}, {"diff.mnemonicPrefix", "true"}, {"color.ui", "always"},
                {"color.diff", "always"}, {"diff.external", "echo"}, {"diff.suppressBlankEmpty", "true"}};
        for (String[] v : variantes) {
            Fx fx = Fx.crear(dir.resolve(v[0]), Map.of());
            enMain(fx, BLANCOS, BLANCOS_BASE);
            cambiar(fx, BLANCOS, "    int b = 2;", "    int nuevaLinea = 777;\n    int b = 2;");
            git(fx.repo, "config", v[0], v[1]);
            int l = lineOf(fx.repo, BLANCOS, "nuevaLinea");
            fx.reply(1, respuesta(hallazgo("R8", BLANCOS, "nuevo", l, "int nuevaLinea = 777;", "Campo nuevo.")));
            CliOut r = fx.revisar(fx.env(), "--json");
            assertEquals(1, r.exitCode(), v[0] + "=" + v[1] + ": con hallazgos sale con 1: " + r.stdout() + r.stderr());
            Map<String, Object> h = lista(json(r), "hallazgos").get(0);
            assertEquals(Boolean.TRUE, h.get("enCambio"), v[0] + "=" + v[1] + ": la linea añadida esta en el cambio");
            assertContains(prompt(fx.runDirs().get(0)), BLANCOS, v[0] + "=" + v[1] + ": el prompt nombra el fichero cambiado");
        }
    }

    private static void f1b(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        String espacio = "src/main/java/demo/con espacio.txt";
        String comilla = "src/main/java/demo/co\"milla.txt";
        commitFile(fx.repo, espacio, "uno\ndos-valor-unico\n");
        commitFile(fx.repo, comilla, "uno\ntres-valor-unico\n");
        fx.reply(1, respuesta(
                hallazgo("R8", espacio, "nuevo", 2, "dos-valor-unico", "Con espacio."),
                hallazgo("R8", comilla, "nuevo", 2, "tres-valor-unico", "Con comilla.")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        List<Map<String, Object>> hs = lista(json(r), "hallazgos");
        assertEquals(2, hs.size(), "dos hallazgos");
        assertEquals(Boolean.TRUE, hs.get(0).get("enCambio"), "ruta con espacio: la linea esta en el cambio");
        assertEquals(Boolean.TRUE, hs.get(1).get("enCambio"), "ruta con comilla: la linea esta en el cambio");
        assertContains(prompt(fx.runDirs().get(0)), "con espacio.txt", "el prompt nombra el fichero con espacio");
    }

    /** F2: la huella: HEAD, la rama, el estado del arbol, la base, las etiquetas, la config de git y los ganchos. */
    private static void f2(Path dir) throws Exception {
        String[][] casos = {
                {"rama", "checkout|-q|-b|otra", "", "otra"},
                {"base-movida", "update-ref|refs/heads/main|HEAD", "", "refs/heads/main"},
                {"hook", "", ".git/hooks/pre-push", "pre-push"},
                {"config-pushurl", "config|remote.origin.pushurl|/nada/otro.git", "", "remote.origin.pushurl"},
                {"config-fsmonitor", "config|core.fsmonitor|echo", "", "core.fsmonitor"},
                {"carpeta-nueva", "", "nuevo/dir/x.txt", "ficheros: nuevo"}};
        for (String[] c : casos) {
            Fx fx = Fx.crear(dir.resolve(c[0]), Map.of(), true);
            fx.reply(1, respuesta(manyHallazgo(5)));
            Map<String, String> env = fx.env();
            if (!c[1].isEmpty()) {
                env.put("FAKE_AGENT_PRE_GIT", c[1]);
            }
            if (!c[2].isEmpty()) {
                env.put("FAKE_AGENT_PRE_FILE", c[2]);
            }
            CliOut r = fx.revisar(env, "--json");
            assertEquals(3, r.exitCode(), c[0] + ": NO_VALE sale con 3: " + r.stdout() + r.stderr());
            Map<String, Object> j = json(r);
            assertEquals("NO_VALE", j.get("estado"), c[0] + ": estado");
            String motivo = String.valueOf(j.get("motivo"));
            assertContains(motivo, "el repo cambió durante la revisión", c[0] + ": motivo");
            assertContains(motivo, c[3], c[0] + ": el motivo dice que cambio");
            assertEquals(0, lista(j, "hallazgos").size(), c[0] + ": ningun hallazgo");
            assertEquals(1, fx.llamadas(), c[0] + ": sin segunda llamada");
        }
    }

    /** F2b: lo que el usuario hace con normalidad mientras corre la revision no la invalida. */
    private static void f2b(Path dir) throws Exception {
        String[][] casos = {
                // nombre, git del agente, ficheros, config previa (clave=valor)
                {"push-misma-rama", "push|-q|-u|origin|feat/x", "", ""},
                {"fetch-ramas", "fetch|-q|origin", "", ""},
                {"fetch-tag-nuevo", "fetch|-q|--tags|origin", "", ""},
                {"rama-nueva", "branch|nueva", "", ""},
                {"remota", "update-ref|refs/remotes/origin/colada|HEAD", "", ""},
                {"otro-worktree", "worktree|add|-q|-b|otra|../wt-otra;;-C|../wt-otra|-c|user.name=t|-c|user.email=t@t|commit|-q|--allow-empty|-m|x",
                        "", ""},
                {"build-e-ignorado", "", "target/classes/A.class,app.log", ""},
                {"build-con-untracked-all", "", "target/classes/B.class,logs/app.log", "status.showUntrackedFiles=all"}};
        for (String[] c : casos) {
            Fx fx = Fx.crear(dir.resolve(c[0]), Map.of(), true);
            commitFile(fx.repo, ".gitignore", "target/\n*.log\nlogs/\n");
            git(fx.repo, "push", "-q", "origin", "main:refs/heads/colega");
            git(fx.repo, "update-ref", "-d", "refs/remotes/origin/colega");
            git(fx.repo, "tag", "v9", "main");
            git(fx.repo, "push", "-q", "origin", "v9");
            git(fx.repo, "tag", "-d", "v9");
            if (!c[3].isEmpty()) {
                git(fx.repo, "config", c[3].substring(0, c[3].indexOf('=')), c[3].substring(c[3].indexOf('=') + 1));
            }
            fx.reply(1, respuesta(manyHallazgo(5)));
            Map<String, String> env = fx.env();
            if (!c[1].isEmpty()) {
                env.put("FAKE_AGENT_PRE_GIT", c[1]);
            }
            if (!c[2].isEmpty()) {
                env.put("FAKE_AGENT_PRE_FILE", c[2]);
            }
            CliOut r = fx.revisar(env, "--json");
            assertEquals(1, r.exitCode(), c[0] + ": con hallazgos sale con 1: " + r.stdout() + r.stderr());
            Map<String, Object> j = json(r);
            assertEquals("CON_HALLAZGOS", j.get("estado"), c[0] + ": estado " + j.get("motivo"));
            assertEquals(1, lista(j, "hallazgos").size(), c[0] + ": el hallazgo sale");
        }
    }

    /** F3: si el agente falla o agota el tiempo y ademas toco el repo, el motivo lo dice. */
    private static void f3(Path dir) throws Exception {
        Fx a = Fx.crear(dir.resolve("falla"), Map.of());
        CliOut ra = a.revisar(a.env("FAKE_AGENT_MODE", "fail", "FAKE_AGENT_EXIT_CODE", "1", "FAKE_AGENT_STDERR", "boom",
                "FAKE_AGENT_PRE_FILE", "TOCADO.txt"), "--json");
        assertEquals(3, ra.exitCode(), ra.stdout() + ra.stderr());
        String ma = String.valueOf(json(ra).get("motivo"));
        assertContains(ma, "el agente terminó con error", "el error del agente sigue en el motivo");
        assertContains(ma, "el repo cambió durante la revisión", "y dice que el repo cambio");
        assertContains(ma, "TOCADO.txt", "y que fichero");

        Fx b = Fx.crear(dir.resolve("tiempo"), Map.of("revision.timeoutSec", "2"));
        CliOut rb = b.revisar(b.env("FAKE_AGENT_MODE", "sleep", "FAKE_AGENT_SLEEP_MS", "30000",
                "FAKE_AGENT_PRE_FILE", "TOCADO.txt"), "--json");
        assertEquals(3, rb.exitCode(), rb.stdout() + rb.stderr());
        String mb = String.valueOf(json(rb).get("motivo"));
        assertContains(mb, "tiempo agotado", "el tiempo agotado sigue en el motivo");
        assertContains(mb, "el repo cambió durante la revisión", "y dice que el repo cambio");
        assertContains(mb, "TOCADO.txt", "y que fichero");
    }

    /** F5: las lineas son las de git: solo cuenta \n (y un \r final se quita). */
    private static void f5a(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        enMain(fx, SALTOS, saltos("package demo;"));
        cambiar(fx, SALTOS, "int objetivo = 1;", "int objetivo = 42;");
        String texto = Files.readString(fx.repo.resolve(SALTOS), StandardCharsets.UTF_8);
        assertTrue(texto.split("\n", -1)[19].contains("objetivo"), "objetivo esta en la linea 20 contando solo \\n");
        fx.reply(1, respuesta(hallazgo("R8", SALTOS, "nuevo", 20, "int objetivo = 42;", "Valor fijo.")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        Map<String, Object> h = lista(json(r), "hallazgos").get(0);
        assertEquals(20L, h.get("linea"), "la linea es la de git");
        assertEquals(Boolean.FALSE, h.get("lineaCorregida"), "no se corrige una linea que estaba bien");
        assertEquals(Boolean.TRUE, h.get("enCambio"), "esta en el cambio");
    }

    private static void f5b(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        enMain(fx, CABECERA, cabecera());
        cambiar(fx, CABECERA, "int objetivo = 1;", "int objetivo = 42;");
        int l = lineOf(fx.repo, CABECERA, "objetivo = 42");
        fx.reply(1, respuesta(hallazgo("R8", CABECERA, "nuevo", l, "int objetivo = 42;", "Valor fijo.")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        Map<String, Object> h = lista(json(r), "hallazgos").get(0);
        assertEquals(Boolean.TRUE, h.get("enCambio"), "una cabecera de hunk con U+2028 no pierde el cambio");
    }

    /** F6: un diff total por encima del tope no impide la revision si algun fichero cabe: sale parcial. */
    private static void f6(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; sb.length() < 9_500_000; i++) {
            sb.append("INSERT INTO t VALUES (").append(i).append(", 'relleno de la prueba de un diff enorme, linea ").append(i)
                    .append("');\n");
        }
        Fx.put(fx.repo, "data/carga.sql", sb.toString());
        git(fx.repo, "add", "data/carga.sql");
        git(fx.repo, "commit", "-q", "-m", "feat: carga enorme");
        fx.reply(1, respuesta());
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(0, r.exitCode(), "sin hallazgos: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals(Boolean.TRUE, j.get("parcial"), "parcial");
        assertEquals(List.of("data/carga.sql"), textos(j, "sinRevisar"), "el grande no entra y se nombra");
        String prompt = prompt(fx.runDirs().get(0));
        assertContains(prompt, "http://prod.example.invalid", "lo que cabe va en el prompt");
        assertNotContains(prompt, "relleno de la prueba", "el grande no va");
    }

    /** F7: una config de revision mala es un rechazo (2) y no toca prepush ni push; un error interno sale con 3. */
    private static void f7(Path dir) throws Exception {
        String[][] malas = {{"revision.maxCredits", "abc"}, {"revision.maxCredits", "0"}, {"revision.maxChars", "abc"},
                {"revision.timeoutSec", "abc"}, {"revision.maxChars", "0"}};
        for (String[] m : malas) {
            Fx fx = Fx.crear(dir.resolve(m[0] + "-" + m[1]), Map.of());
            fx.reply(1, respuesta());
            CliOut prepushBien = fx.ide(fx.env(), "prepush", fx.repo.toString(), "--json");
            CliOut pushBien = fx.ide(fx.env(), "push", fx.repo.toString());
            fx.config(Map.of(m[0], m[1]));
            CliOut r = fx.revisar(fx.env());
            assertEquals(2, r.exitCode(), m[0] + "=" + m[1] + ": rechazo con 2: " + r.stdout() + r.stderr());
            assertContains(r.stderr(), m[0], m[0] + "=" + m[1] + ": el mensaje nombra la clave");
            assertTrue(!Files.exists(fx.marker), m[0] + "=" + m[1] + ": el agente no se lanza");
            CliOut prepushMalo = fx.ide(fx.env(), "prepush", fx.repo.toString(), "--json");
            assertEquals(prepushBien.exitCode(), prepushMalo.exitCode(), m[0] + ": prepush sale igual");
            assertEquals(prepushBien.stdout(), prepushMalo.stdout(), m[0] + ": prepush dice lo mismo");
            assertEquals(prepushBien.stderr(), prepushMalo.stderr(), m[0] + ": prepush no se queja de la clave");
            CliOut pushMalo = fx.ide(fx.env(), "push", fx.repo.toString());
            assertEquals(pushBien.exitCode(), pushMalo.exitCode(), m[0] + ": push sale igual");
            assertEquals(pushBien.stderr(), pushMalo.stderr(), m[0] + ": push no se queja de la clave");
        }

        Fx fx = Fx.crear(dir.resolve("interno"), Map.of());
        fx.reply(1, respuesta());
        Path repoHome = fx.home.resolve("repos").resolve("demo");
        Files.createDirectories(repoHome);
        Files.setPosixFilePermissions(repoHome, PosixFilePermissions.fromString("r-x------"));
        try {
            CliOut r = fx.revisar(fx.env());
            assertEquals(3, r.exitCode(), "un error interno sale con 3, no con 1: " + r.stdout() + r.stderr());
            assertContains(r.stderr(), "Error interno", "lo dice");
            assertTrue(!Files.exists(fx.marker), "el agente no se lanza");
        } finally {
            Files.setPosixFilePermissions(repoHome, PosixFilePermissions.fromString("rwx------"));
        }
    }

    /** F8: la llamada parte de agent.args.base sin lo que da permisos, sin -s, sin otro formato y sin otro --model. */
    private static void f8(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of(
                "agent.args.base", "-s --no-ask-user --output-format text --allow-tool=write --allow-all-tools --allow-all --yolo"
                        + " --model otro --allow-tool shell(git) --allow-all-paths --allow-all-urls --allow-url x.example --agent peligro"
                        + " --max-ai-credits 9",
                "agent.args.readonly", "--deny-tool=write --deny-tool=shell --allow-tool=write --disable-builtin-mcps"));
        fx.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        List<String> args = fx.argsDeLlamada(1);
        for (String malo : List.of("-s", "--silent", "--allow-tool=write", "--allow-tool", "--allow-all-tools", "--allow-all", "--yolo",
                "--allow-all-paths", "--allow-all-urls", "--allow-url", "--agent", "otro", "text", "shell(git)", "x.example", "peligro")) {
            assertTrue(!args.contains(malo), "la llamada no lleva " + malo + ": " + args);
        }
        assertEquals(1L, args.stream().filter("--output-format"::equals).count(), "un solo --output-format: " + args);
        assertEquals("json", args.get(args.indexOf("--output-format") + 1), "y es json: " + args);
        assertEquals(1L, args.stream().filter("--model"::equals).count(), "un solo --model: " + args);
        assertEquals("m-rev", args.get(args.indexOf("--model") + 1), "y es el de la revision: " + args);
        assertEquals(1L, args.stream().filter("--max-ai-credits"::equals).count(), "el tope de agent.args.base se queda: " + args);
        assertEquals("9", args.get(args.indexOf("--max-ai-credits") + 1), "con su valor: " + args);
        Map<String, Object> j8 = json(fx.revisar(fx.env(), "--ultimo", "--json"));
        assertEquals(9.0, ((Number) j8.get("topeCreditos")).doubleValue(), "el resultado dice el tope que se uso");
        List<String> ign = textos(j8, "opcionesIgnoradas");
        for (String quitada : List.of("--allow-tool=write", "--allow-all-tools", "--allow-all", "--yolo", "--model otro",
                "--allow-tool shell(git)", "--allow-all-paths", "--allow-all-urls", "--allow-url x.example", "--agent peligro")) {
            assertTrue(ign.contains(quitada), "opcionesIgnoradas trae " + quitada + ": " + ign);
        }
        assertContains(fx.revisar(fx.env(), "--ultimo").stdout(), "Opciones ignoradas", "la orden lo dice en una linea");
        assertTrue(args.contains("--no-ask-user"), "lo inocuo se queda: " + args);
        assertTrue(args.contains("--deny-tool=write") && args.contains("--deny-tool=shell"), "los deny se quedan: " + args);
    }

    /** El comando del agente solo aporta su ejecutable (y lo del lanzador): las opciones de permisos no pasan. */
    private static void f8b(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("agent.command", Fx.fakeCommand() + " --allow-all-tools --allow-tool=write --yolo --allow-tool shell(git)"));
        fx.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        List<String> args = fx.argsDeLlamada(1);
        for (String malo : List.of("--allow-all-tools", "--allow-tool=write", "--yolo", "--allow-tool", "shell(git)")) {
            assertTrue(!args.contains(malo), "la llamada no lleva " + malo + ": " + args);
        }
        List<String> ign = textos(json(fx.revisar(fx.env(), "--ultimo", "--json")), "opcionesIgnoradas");
        assertTrue(ign.contains("--yolo") && ign.contains("--allow-all-tools"), "las apunta: " + ign);
    }

    private static void f8d(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("agent.command.copilot", Fx.fakeCommand() + " --yolo --allow-all-paths"));
        fx.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        List<String> args = fx.argsDeLlamada(1);
        assertTrue(!args.contains("--yolo") && !args.contains("--allow-all-paths"), "sin permisos: " + args);
    }

    /** El flag del modelo es --model aunque agent.flag.model diga otra cosa: nunca se lanza sin --model. */
    private static void f8c(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("agent.flag.model", "--modelo"));
        fx.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        List<String> args = fx.argsDeLlamada(1);
        assertTrue(!args.contains("--modelo"), "sin el flag raro: " + args);
        assertEquals("m-rev", args.get(args.indexOf("--model") + 1), "con --model y el modelo de la revision: " + args);
    }

    private static void f8e(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        assertEquals(List.of(), textos(json(fx.revisar(fx.env(), "--ultimo", "--json")), "opcionesIgnoradas"),
                "con la config por defecto no se ignora nada que merezca avisar");
        assertNotContains(fx.revisar(fx.env(), "--ultimo").stdout(), "Opciones ignoradas", "y la orden no dice nada");
    }

    /** F9a: lo que el agente escribio con un secreto no queda en claro en la carpeta del intento. */
    private static void f9a(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        int lp = lineOf(fx.repo, PROPS, "db.password=abc123");
        fx.reply(1, respuesta(hallazgo("R1", PROPS, "nuevo", lp, "db.password=abc123", "La clave db.password=abc123 está en el fichero."),
                manyHallazgo(5)));
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        assertTrue(!fx.runDirs().isEmpty(), "hay carpeta del intento");
        for (Path run : fx.runDirs()) {
            for (String nombre : List.of("stdout.log", "salida.txt", "error.txt", "prompt.md")) {
                assertNotContains(Files.readString(run.resolve(nombre), StandardCharsets.UTF_8), "abc123", nombre + " no trae el secreto");
            }
        }
    }

    /** F9b: la orden en modo texto no escribe secuencias ESC ni otros caracteres de control del agente. */
    private static void f9b(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, "<<<REVISION\n{\"hallazgos\":[{\"regla\":\"R8\",\"fichero\":\"" + MANY + "\",\"lado\":\"nuevo\",\"linea\":8,"
                + "\"cita\":\"int campo05 = 105;\",\"que_pasa\":\"Rojo \\u001b[31mALERTA\\u001b[0m \\u001b]0;pwned\\u0007 fin\"}],"
                + "\"falta\":\"\"}\nREVISION>>>\n");
        CliOut r = fx.revisar(fx.env());
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        assertContains(r.stdout(), "ALERTA", "el texto visible se queda");
        assertTrue(r.stdout().chars().noneMatch(c -> (c < 32 && c != '\n' && c != '\t') || c == 127),
                "ningun caracter de control en la salida: " + r.stdout().replace((char) 27, '?'));
        CliOut ult = fx.revisar(fx.env(), "--ultimo");
        assertTrue(ult.stdout().chars().noneMatch(c -> (c < 32 && c != '\n' && c != '\t') || c == 127), "tampoco con --ultimo");
    }

    /** F9c: un que_pasa vacio o solo de espacios no es un hallazgo valido. */
    private static void f9c(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(hallazgo("R8", MANY, "nuevo", 8, "int campo05 = 105;", "   ")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(3, r.exitCode(), "NO_VALE sale con 3: " + r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals("NO_VALE", j.get("estado"), "estado");
        assertContains(String.valueOf(j.get("motivo")), "que_pasa", "el motivo nombra el campo");
        assertEquals(2, fx.llamadas(), "es un fallo de formato: una segunda llamada");
    }

    /** F9d: un gasto de menos de un centimo de credito no se escribe como 0,00. */
    private static void f9d(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta(manyHallazgo(5)));
        Files.writeString(fx.replies.resolve("1.nano"), "1235000", StandardCharsets.UTF_8);
        assertEquals(1, fx.revisar(fx.env()).exitCode(), "revision con hallazgos");
        CliOut texto = fx.revisar(fx.env(), "--ultimo");
        assertContains(texto.stdout(), "gasto menos de 0,01 créditos", "gasto pequeño");
        assertNotContains(texto.stdout(), "0,00", "nunca 0,00 si hubo gasto");
    }

    /** F9e: con claude la llamada no lleva esfuerzo y el resultado no dice «esfuerzo medium». */
    private static void f9e(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("revision.agent", "claude", "agent.command.claude", Fx.fakeCommand()));
        fx.reply(1, respuesta(manyHallazgo(5)));
        CliOut r = fx.revisar(fx.env("FAKE_AGENT_FORMAT", "claude"), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        assertTrue(!fx.argsDeLlamada(1).contains("--reasoning-effort"), "la llamada no lleva esfuerzo: " + fx.argsDeLlamada(1));
        CliOut texto = fx.revisar(fx.env("FAKE_AGENT_FORMAT", "claude"), "--ultimo");
        assertNotContains(texto.stdout(), "esfuerzo", "no se dice un esfuerzo que la llamada no llevaba");
        assertContains(texto.stdout(), "modelo ", "el resto de los datos se queda");
    }

    /** F10: el indice de lineas del diff no depende del tope de caracteres del prompt. */
    private static void f10(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 5000; i++) {
            sb.append("INSERT INTO t VALUES (").append(i).append(", 'relleno de la prueba de un fichero que no cabe');\n");
        }
        Fx.put(fx.repo, "data/grande.sql", sb.toString());
        git(fx.repo, "add", "data/grande.sql");
        git(fx.repo, "commit", "-q", "-m", "feat: carga grande");
        fx.reply(1, respuesta(hallazgo("R8", "data/grande.sql", "nuevo", 5, "INSERT INTO t VALUES (5, 'relleno", "Dato fijo.")));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        Map<String, Object> j = json(r);
        assertEquals(List.of("data/grande.sql"), textos(j, "sinRevisar"), "el grande no cupo en el prompt");
        assertEquals(Boolean.TRUE, lista(j, "hallazgos").get(0).get("enCambio"), "pero su linea 5 es añadida: esta en el cambio");
    }

    /** F11: rutas con tabulador, salto de linea, barra invertida y espacios al principio o al final; tambien en un renombrado. */
    private static void f11(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        String[] nombres = {"src/con\ttab.txt", "src/salto\nlinea.txt", "src/con\\barra.txt", " inicio.txt", "fin.txt "};
        List<String> hs = new ArrayList<>();
        for (String n : nombres) {
            commitFile(fx.repo, n, "uno\ndos-valor-" + Math.abs(n.hashCode()) + "-unico\n");
            hs.add(hallazgo("R8", n, "nuevo", 2, "dos-valor-" + Math.abs(n.hashCode()) + "-unico", "Ruta rara."));
        }
        String viejo = "src/viejo\tnombre.txt";
        String nuevo = "src/nuevo\tnombre.txt";
        StringBuilder largo = new StringBuilder();
        for (int i = 1; i <= 20; i++) {
            largo.append("linea numero ").append(i).append(" del fichero que se renombra\n");
        }
        enMain(fx, viejo, largo.toString());
        git(fx.repo, "mv", viejo, nuevo);
        Fx.put(fx.repo, nuevo, largo.toString().replace("numero 10 ", "numero DIEZ "));
        git(fx.repo, "add", nuevo);
        git(fx.repo, "commit", "-q", "-m", "refactor: renombra con tabulador");
        hs.add(hallazgo("R8", nuevo, "nuevo", 10, "linea numero DIEZ del fichero", "Cambiada tras renombrar."));
        hs.add(hallazgo("R8", nuevo, "antes", 10, "linea numero 10 del fichero", "Como era antes."));
        fx.reply(1, respuesta(hs.toArray(new String[0])));
        CliOut r = fx.revisar(fx.env(), "--json");
        assertEquals(1, r.exitCode(), r.stdout() + r.stderr());
        List<Map<String, Object>> sal = lista(json(r), "hallazgos");
        assertEquals(nombres.length + 2, sal.size(), "todas las citas salen: " + r.stdout());
        for (Map<String, Object> h : sal) {
            assertEquals(Boolean.TRUE, h.get("enCambio"), "esta en el cambio: " + h.get("fichero"));
        }
    }

    // ---------------------------------------------------------------------------------------------------- HTTP

    private static void t23(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of()).registrado();
        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, fx.home, dir, fx.env())) {
            HttpClient client = HttpClient.newHttpClient();
            String url = srv.baseUrl + "/api/pr/revision/lanzar?repo=demo";
            int deLosOtros = client.send(HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/push?repo=demo"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
            assertEquals(401, deLosOtros, "el servidor da 401 a un POST sin token en los otros puntos");
            for (String ruta : List.of("lanzar", "parar")) {
                HttpResponse<String> sinToken = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/revision/" + ruta + "?repo=demo"))
                                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(deLosOtros, sinToken.statusCode(), "POST " + ruta + " sin token: lo mismo que los otros");
            }
            String cookie = ServerHttpTests.authenticateCookie(srv);
            HttpResponse<String> origen = client.send(HttpRequest.newBuilder(URI.create(url)).header("Cookie", cookie)
                    .header("Origin", "http://evil.example.invalid").POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(403, origen.statusCode(), "POST con un origen ajeno: 403");
            assertEquals(0, fx.llamadas(), "ninguna de las peticiones llamo al agente");
            HttpResponse<String> get = client.send(HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/revision?repo=demo"))
                    .header("Cookie", cookie).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, get.statusCode(), "GET con cookie: " + get.body());
            assertEquals(Boolean.FALSE, SimpleJson.parseObject(get.body()).get("hay"), "no hay revision");
        }
    }

    private static void t21t20(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of()).registrado();
        int l1 = lineOf(fx.repo, CONFIG, "http://prod.example.invalid");
        int l2 = lineOf(fx.repo, SERVICE, DELETE_LINE);
        fx.reply(1, "no se usa\n");
        fx.reply(2, respuesta(
                hallazgo("R1", CONFIG, "nuevo", l1, URL_LINE, "Valor fijo."),
                hallazgo("R4", SERVICE, "nuevo", l2, DELETE_LINE, "Borra todo.")));
        Path pidFile = dir.resolve("hijo.pid");
        Map<String, String> env = fx.env("FAKE_AGENT_MODES", "spawn_sleep,revision", "FAKE_AGENT_SLEEP_MS", "60000",
                "FAKE_AGENT_SELF", workspace.resolve("tests/FakeAgent.java").toString(), "FAKE_AGENT_CHILD_PID_FILE", pidFile.toString());
        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, fx.home, dir, env)) {
            String cookie = ServerHttpTests.authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            Http h = new Http(client, srv.baseUrl, cookie);
            String lanzar = "/api/pr/revision/lanzar?repo=demo";

            // Una tarea de escritura en curso (otro proceso con el mismo cerrojo): ocupado, y el agente no se llama.
            try (EscrituraLock ajeno = EscrituraLock.acquire(fx.home.resolve("repos/demo/escritura.lock"), "demo")) {
                HttpResponse<String> r = h.post(lanzar);
                assertEquals(409, r.statusCode(), "con una tarea de escritura en curso: 409 " + r.body());
                assertContains(r.body(), "ocupado", "dice ocupado");
                assertEquals(0, fx.llamadas(), "el agente no se llamo");
            }

            // Rechazos: 400 con el mismo mensaje que la orden.
            Files.writeString(fx.repo.resolve("sucio.txt"), "x\n", StandardCharsets.UTF_8);
            HttpResponse<String> sucio = h.post(lanzar);
            assertEquals(400, sucio.statusCode(), "arbol sucio: 400 " + sucio.body());
            assertContains(sucio.body(), "árbol sucio: haz commit o descarta antes de revisar", "mismo mensaje que la orden");
            Files.delete(fx.repo.resolve("sucio.txt"));
            assertEquals(0, fx.llamadas(), "el agente no se llamo");

            // Una revision en curso: la segunda se rechaza con 409 y la primera sigue.
            HttpResponse<String> primera = h.post(lanzar);
            assertEquals(202, primera.statusCode(), "lanzar: 202 " + primera.body());
            Map<String, Object> enCurso = h.esperarEstado("EN_CURSO", 15_000);
            assertEquals("m-rev", enCurso.get("modelo"), "la tarjeta en curso dice el modelo");
            ServerHttpTests.waitForFileExists(pidFile, 15_000);
            long hijo = Long.parseLong(Files.readString(pidFile, StandardCharsets.UTF_8).trim());
            HttpResponse<String> segunda = h.post(lanzar);
            assertEquals(409, segunda.statusCode(), "segundo lanzar: 409 " + segunda.body());
            assertContains(segunda.body(), "ocupado", "ocupado");
            assertEquals("EN_CURSO", h.get().get("estado"), "la primera sigue");
            assertEquals(1, fx.llamadas(), "una sola llamada al agente");

            // Parar: PARADA, ningun proceso vivo y el cerrojo libre.
            HttpResponse<String> parar = h.post("/api/pr/revision/parar?repo=demo");
            assertEquals(200, parar.statusCode(), "parar: 200 " + parar.body());
            Map<String, Object> parada = h.esperarEstado("PARADA", 15_000);
            assertContains(String.valueOf(parada.get("motivo")), "la paró el usuario", "motivo de la parada");
            assertTrue(esperarMuerto(hijo, 5_000), "ningun proceso vivo (hijo " + hijo + ")");
            assertTrue(esperarCerrojoLibre(fx.home.resolve("repos/demo/escritura.lock"), 5_000), "el cerrojo queda libre");
            assertEquals(400, h.post("/api/pr/revision/parar?repo=demo").statusCode(), "parar sin nada en curso: 400");

            // Ahora una revision entera, con su vigencia.
            HttpResponse<String> otra = h.post(lanzar);
            assertEquals(202, otra.statusCode(), "relanzar: 202 " + otra.body());
            Map<String, Object> fin = h.esperarEstado("CON_HALLAZGOS", 20_000);
            assertEquals(2, lista(fin, "hallazgos").size(), "dos hallazgos por HTTP");
            assertEquals(Boolean.TRUE, fin.get("vigente"), "vigente");
            assertTrue(fin.get("ficherosConCambios") instanceof List<?> l && l.isEmpty(), "sin cambios sin commit");
            assertEquals(2, fx.llamadas(), "la segunda revision llamo al agente una vez mas");

            // T33 por HTTP: un cambio sin commit no quita la vigencia, pero se nombra.
            Files.writeString(fx.repo.resolve(CONFIG), Files.readString(fx.repo.resolve(CONFIG), StandardCharsets.UTF_8) + "// sin commit\n",
                    StandardCharsets.UTF_8);
            Map<String, Object> sinCommit = h.get();
            assertEquals(Boolean.TRUE, sinCommit.get("vigente"), "sigue vigente");
            assertEquals(List.of(CONFIG), textos(sinCommit, "ficherosConCambios"), "ficherosConCambios nombra el fichero");
            git(fx.repo, "checkout", "-q", "--", CONFIG);

            // T16 por HTTP: un commit y ya no es vigente.
            String headViejo = gitOut(fx.repo, "rev-parse", "HEAD").trim();
            commitFile(fx.repo, "otro.txt", "otro");
            String headNuevo = gitOut(fx.repo, "rev-parse", "HEAD").trim();
            Map<String, Object> vieja = h.get();
            assertEquals(Boolean.FALSE, vieja.get("vigente"), "ya no es vigente");
            assertEquals(headViejo, vieja.get("head"), "HEAD de la revision");
            assertEquals(headNuevo, vieja.get("headActual"), "HEAD de ahora");

            // Un repo que no esta registrado: 404.
            assertEquals(404, h.get("/api/pr/revision?repo=no-existe").statusCode(), "repo desconocido");
        }
    }

    private static void t25(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of()).registrado();
        // Lo que deja en disco un servidor que se cae con una revision en curso: EN_CURSO y nadie con el cerrojo.
        Path file = fx.revisionFile();
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"repo\":\"demo\",\"hay\":true,\"estado\":\"EN_CURSO\",\"rama\":\"feat/x\",\"base\":\"main\","
                + "\"head\":\"" + gitOut(fx.repo, "rev-parse", "HEAD").trim() + "\",\"modelo\":\"m-rev\",\"hallazgos\":[]}", StandardCharsets.UTF_8);
        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, fx.home, dir, fx.env())) {
            Http h = new Http(HttpClient.newHttpClient(), srv.baseUrl, ServerHttpTests.authenticateCookie(srv));
            Map<String, Object> j = h.get();
            assertEquals("PARADA", j.get("estado"), "el servidor nuevo da PARADA");
            assertContains(String.valueOf(j.get("motivo")), "el servidor se reinició", "motivo");
            assertEquals("PARADA", h.get().get("estado"), "y se queda asi");
        }
        Map<String, Object> cli = json(fx.revisar(fx.env(), "--ultimo", "--json"));
        assertEquals("PARADA", cli.get("estado"), "la orden lee lo mismo");
        assertEquals(3, fx.revisar(fx.env(), "--ultimo").exitCode(), "PARADA sale con 3");
        assertEquals(0, fx.llamadas(), "ninguna llamada al agente");
    }

    /** F3b: parada por el usuario con el repo tocado: PARADA, «la paró el usuario» y lo que cambio. */
    private static void f3b(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of()).registrado();
        Map<String, String> env = fx.env("FAKE_AGENT_MODE", "sleep", "FAKE_AGENT_SLEEP_MS", "60000", "FAKE_AGENT_PRE_FILE", "TOCADO.txt");
        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, fx.home, dir, env)) {
            Http h = new Http(HttpClient.newHttpClient(), srv.baseUrl, ServerHttpTests.authenticateCookie(srv));
            assertEquals(202, h.post("/api/pr/revision/lanzar?repo=demo").statusCode(), "lanzar");
            ServerHttpTests.waitForFileExists(fx.repo.resolve("TOCADO.txt"), 15_000);
            assertEquals(200, h.post("/api/pr/revision/parar?repo=demo").statusCode(), "parar");
            Map<String, Object> parada = h.esperarEstado("PARADA", 15_000);
            String motivo = String.valueOf(parada.get("motivo"));
            assertContains(motivo, "la paró el usuario", "motivo de la parada");
            assertContains(motivo, "el repo cambió durante la revisión", "y el repo tocado");
            assertContains(motivo, "TOCADO.txt", "y que fichero");
        }
    }

    /** F4: SIGTERM al servidor con una revision en curso: al volver a arrancar, «el servidor se reinició». */
    private static void f4(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of()).registrado();
        Map<String, String> env = fx.env("FAKE_AGENT_MODE", "sleep", "FAKE_AGENT_SLEEP_MS", "60000");
        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, fx.home, dir, env)) {
            Http h = new Http(HttpClient.newHttpClient(), srv.baseUrl, ServerHttpTests.authenticateCookie(srv));
            assertEquals(202, h.post("/api/pr/revision/lanzar?repo=demo").statusCode(), "lanzar");
            ServerHttpTests.waitForFileExists(fx.marker, 15_000);
            srv.process.destroy();
            assertTrue(srv.process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS), "el servidor sale con SIGTERM");
        }
        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, fx.home, dir, fx.env())) {
            Http h = new Http(HttpClient.newHttpClient(), srv.baseUrl, ServerHttpTests.authenticateCookie(srv));
            Map<String, Object> j = h.get();
            assertEquals("PARADA", j.get("estado"), "PARADA");
            assertContains(String.valueOf(j.get("motivo")), "el servidor se reinició", "motivo");
            assertNotContains(String.valueOf(j.get("motivo")), "usuario", "no la paro el usuario");
        }
    }

    /** F7b: con una config de revision mala el servidor arranca, la lectura no falla y lanzar dice por que. */
    private static void f7b(Path dir) throws Exception {
        Fx fx = Fx.crear(dir, Map.of("revision.maxCredits", "abc")).registrado();
        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, fx.home, dir, fx.env())) {
            Http h = new Http(HttpClient.newHttpClient(), srv.baseUrl, ServerHttpTests.authenticateCookie(srv));
            Map<String, Object> j = h.get();
            Map<String, Object> previa = mapa(j, "previa");
            assertEquals(Boolean.FALSE, previa.get("lanzable"), "no se puede lanzar");
            assertContains(String.valueOf(previa.get("motivo")), "revision.maxCredits", "y dice por que");
            HttpResponse<String> r = h.post("/api/pr/revision/lanzar?repo=demo");
            assertEquals(400, r.statusCode(), "lanzar: 400 " + r.body());
            assertContains(r.body(), "revision.maxCredits", "con la clave");
            assertEquals(0, fx.llamadas(), "el agente no se llamo");
        }
    }

    // ---------------------------------------------------------------------------------------------------- ayudas

    private interface Mutador {
        void aplicar(Fx fx) throws Exception;
    }

    /** Un rechazo antes de llamar al agente: codigo 2, el mensaje, el agente sin lanzar y la ultima revision igual. */
    private static void rechazo(Path dir, Map<String, String> cfg, Mutador mutar, String mensaje) throws Exception {
        Fx fx = Fx.crear(dir, Map.of());
        fx.reply(1, respuesta());
        assertEquals(0, fx.revisar(fx.env()).exitCode(), "la revision de partida (" + dir.getFileName() + ")");
        byte[] antes = Files.readAllBytes(fx.revisionFile());
        Files.deleteIfExists(fx.marker);
        mutar.aplicar(fx);
        fx.config(cfg);
        CliOut r = fx.revisar(fx.env());
        assertEquals(2, r.exitCode(), "rechazo (" + dir.getFileName() + ") sale con 2: " + r.stdout() + r.stderr());
        assertContains(r.stdout() + r.stderr(), mensaje, "mensaje (" + dir.getFileName() + ")");
        assertTrue(!Files.exists(fx.marker), "el agente no se lanza (" + dir.getFileName() + ")");
        assertTrue(Arrays.equals(antes, Files.readAllBytes(fx.revisionFile())), "la ultima revision no cambia (" + dir.getFileName() + ")");
    }

    private static String respuesta(String... hallazgos) {
        return "Esta es mi revisión.\n<<<REVISION\n{\"hallazgos\":[" + String.join(",", hallazgos) + "],\"falta\":\"\"}\nREVISION>>>\n";
    }

    private static String hallazgo(String regla, String fichero, String lado, long linea, String cita, String quePasa) {
        return "{\"regla\":" + js(regla) + ",\"fichero\":" + js(fichero) + ",\"lado\":" + js(lado) + ",\"linea\":" + linea
                + ",\"cita\":" + js(cita) + ",\"que_pasa\":" + js(quePasa) + "}";
    }

    /** Un hallazgo bueno sobre la linea `int campoNN = 1NN;` de Many.java (un fichero nuevo de la rama, con una linea por campo). */
    private static String manyHallazgo(int n) {
        String nn = String.format("%02d", n);
        return hallazgo("R8", MANY, "nuevo", 3 + n, "int campo" + nn + " = 1" + nn + ";", "Campo " + nn + " sin usar.");
    }

    private static String js(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    private static Map<String, Object> json(CliOut r) {
        return SimpleJson.parseObject(r.stdout().trim());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> lista(Map<String, Object> j, String key) {
        Object v = j.get(key);
        assertTrue(v instanceof List<?>, "falta la lista " + key + " en " + j);
        return (List<Map<String, Object>>) v;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Map<String, Object> j, String key) {
        Object v = j.get(key);
        assertTrue(v instanceof Map<?, ?>, "falta el objeto " + key + " en " + j);
        return (Map<String, Object>) v;
    }

    private static List<String> textos(Map<String, Object> j, String key) {
        Object v = j.get(key);
        assertTrue(v instanceof List<?>, "falta la lista " + key + " en " + j);
        return ((List<?>) v).stream().map(String::valueOf).toList();
    }

    private static int lineOf(Path repo, String rel, String needle) throws IOException {
        return lineIn(Files.readAllLines(repo.resolve(rel), StandardCharsets.UTF_8), needle, rel);
    }

    private static int lineOfRef(Path repo, String ref, String rel, String needle) throws Exception {
        return lineIn(Arrays.asList(gitOut(repo, "show", ref + ":" + rel).split("\n")), needle, ref + ":" + rel);
    }

    private static int lineIn(List<String> lines, String needle, String where) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(needle)) {
                return i + 1;
            }
        }
        throw new AssertionError("no hay '" + needle + "' en " + where);
    }

    private static String prompt(Path runDir) throws IOException {
        return Files.readString(runDir.resolve("prompt.md"), StandardCharsets.UTF_8);
    }

    private static void git(Path dir, String... args) throws Exception {
        Pr1bDeliveryTests.git(dir, args);
    }

    private static String gitOut(Path dir, String... args) throws Exception {
        return Pr1bDeliveryTests.gitOut(dir, args);
    }

    private static void commitFile(Path repo, String name, String text) throws Exception {
        Pr1bDeliveryTests.commitFile(repo, name, text);
    }

    private static void assertTrue(boolean cond, String msg) {
        Pr1bDeliveryTests.assertTrue(cond, msg);
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        Pr1bDeliveryTests.assertEquals(expected, actual, msg);
    }

    private static void assertContains(String haystack, String needle, String msg) {
        Pr1bDeliveryTests.assertContains(haystack, needle, msg);
    }

    private static void assertNotContains(String haystack, String needle, String msg) {
        Pr1bDeliveryTests.assertNotContains(haystack, needle, msg);
    }

    private static boolean esperarMuerto(long pid, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false) == false) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }

    private static boolean esperarCerrojoLibre(Path lock, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!EscrituraLock.enCurso(lock)) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }

    private record CliOut(int exitCode, String stdout, String stderr) {}

    /** El cliente HTTP de la prueba: cookie ya puesta y la ruta de la revision. */
    private static final class Http {
        private final HttpClient client;
        private final String base;
        private final String cookie;

        Http(HttpClient client, String base, String cookie) {
            this.client = client;
            this.base = base;
            this.cookie = cookie;
        }

        HttpResponse<String> post(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create(base + path)).header("Cookie", cookie)
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> get(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create(base + path)).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        Map<String, Object> get() throws Exception {
            HttpResponse<String> r = get("/api/pr/revision?repo=demo");
            assertEquals(200, r.statusCode(), "GET /api/pr/revision: " + r.body());
            return SimpleJson.parseObject(r.body());
        }

        Map<String, Object> esperarEstado(String estado, long timeoutMs) throws Exception {
            long deadline = System.currentTimeMillis() + timeoutMs;
            Map<String, Object> last = Map.of();
            while (System.currentTimeMillis() < deadline) {
                last = get();
                if (estado.equals(last.get("estado"))) {
                    return last;
                }
                Thread.sleep(50);
            }
            throw new AssertionError("Timeout esperando el estado " + estado + "; ultimo: " + last);
        }
    }

    /** Un repo de prueba con su casa (config), su agente falso y las rutas de los ficheros que usa. */
    private static final class Fx {
        final Path dir;
        final Path repo;
        final Path home;
        final Path bare;
        final Path replies;
        final Path counter;
        final Path logFile;
        final Path marker;
        final Path ghLog;

        private Fx(Path dir) {
            this.dir = dir;
            this.repo = dir.resolve("demo");
            this.home = dir.resolve("home");
            this.bare = dir.resolve("bare.git");
            this.replies = dir.resolve("replies");
            this.counter = dir.resolve("counter.txt");
            this.logFile = dir.resolve("agent.log");
            this.marker = dir.resolve("marker.txt");
            this.ghLog = dir.resolve("gh.log");
        }

        static Fx crear(Path dir, Map<String, String> cfg) throws Exception {
            return crear(dir, cfg, false, false);
        }

        static Fx crear(Path dir, Map<String, String> cfg, boolean remote) throws Exception {
            return crear(dir, cfg, remote, false);
        }

        static Fx crear(Path dir, Map<String, String> cfg, boolean remote, boolean big) throws Exception {
            Fx fx = new Fx(dir);
            Files.createDirectories(fx.replies);
            Pr1bDeliveryTests.initRepo(fx.repo, "main");
            put(fx.repo, "pom.xml", POM);
            put(fx.repo, ".idefalso/pr.properties", "rama.base=main\n");
            put(fx.repo, CONFIG, CONFIG_BASE);
            put(fx.repo, SERVICE, SERVICE_BASE);
            put(fx.repo, UNTOUCHED, UNTOUCHED_TEXT);
            git(fx.repo, "add", "pom.xml", ".idefalso/pr.properties", "src");
            git(fx.repo, "commit", "-q", "-m", "chore: base");
            if (remote) {
                Files.createDirectories(fx.bare);
                git(fx.bare, "init", "--bare", "-b", "main");
                git(fx.repo, "remote", "add", "origin", fx.bare.toString());
                git(fx.repo, "push", "-q", "-u", "origin", "main");
            }
            git(fx.repo, "checkout", "-q", "-b", "feat/x");
            if (big) {
                for (int i = 1; i <= 3; i++) {
                    put(fx.repo, "src/main/java/demo/Big" + i + ".java", grande(i));
                }
                git(fx.repo, "add", "src");
                git(fx.repo, "commit", "-q", "-m", "feat: tres ficheros grandes");
            } else {
                put(fx.repo, CONFIG, CONFIG_NUEVO);
                git(fx.repo, "add", CONFIG);
                git(fx.repo, "commit", "-q", "-m", "feat: valores fijos en Config");
                put(fx.repo, SERVICE, SERVICE_NUEVO);
                put(fx.repo, MANY, many());
                put(fx.repo, PROPS, "app.nombre=demo\ndb.password=abc123\n");
                git(fx.repo, "add", SERVICE, MANY, PROPS);
                git(fx.repo, "commit", "-q", "-m", "fix: limpieza en Service");
            }
            fx.config(cfg);
            return fx;
        }

        private static String many() {
            StringBuilder sb = new StringBuilder("package demo;\n\npublic class Many {\n");
            for (int i = 1; i <= 16; i++) {
                String nn = String.format("%02d", i);
                sb.append("    int campo").append(nn).append(" = 1").append(nn).append(";\n");
            }
            return sb.append("}\n").toString();
        }

        private static String grande(int n) {
            StringBuilder sb = new StringBuilder("package demo;\n\npublic class Big" + n + " {\n    // MARCA-BIG" + n + "\n");
            for (int i = 0; i < 700; i++) {
                sb.append("    int v").append(i).append(" = ").append(i).append("; // relleno de la prueba numero ").append(n).append('\n');
            }
            return sb.append("}\n").toString();
        }

        private static void put(Path repo, String rel, String text) throws IOException {
            Path p = repo.resolve(rel);
            Files.createDirectories(p.getParent());
            Files.writeString(p, text, StandardCharsets.UTF_8);
        }

        static String fakeCommand() {
            return "\"" + JAVA.replace("\\", "/") + "\" -cp \"" + testClasses.toString().replace("\\", "/") + "\" FakeAgent";
        }

        /** Escribe config.properties de la casa: el agente falso, el gh falso, revision.model=m-rev y lo que pida la prueba (null lo quita). */
        void config(Map<String, String> overrides) throws IOException {
            Files.createDirectories(home);
            Properties p = new Properties();
            p.setProperty("agent.command", fakeCommand());
            p.setProperty("agent.timeoutSec", "60");
            p.setProperty("agent.retries", "0");
            p.setProperty("revision.model", "m-rev");
            p.setProperty("gh.command", "\"" + JAVA.replace("\\", "/") + "\" -cp \"" + testClasses.toString().replace("\\", "/") + "\" FakeGh");
            for (Map.Entry<String, String> e : overrides.entrySet()) {
                if (e.getValue() == null) {
                    p.remove(e.getKey());
                } else {
                    p.setProperty(e.getKey(), e.getValue());
                }
            }
            try (var w = Files.newBufferedWriter(home.resolve("config.properties"), StandardCharsets.UTF_8)) {
                p.store(w, null);
            }
        }

        void reply(int n, String texto) throws IOException {
            Files.writeString(replies.resolve(n + ".txt"), texto, StandardCharsets.UTF_8);
        }

        Map<String, String> env(String... kv) {
            Map<String, String> e = new HashMap<>();
            e.put("FAKE_AGENT_MODE", "revision");
            e.put("FAKE_AGENT_REPLY_DIR", replies.toString());
            e.put("FAKE_AGENT_COUNTER_FILE", counter.toString());
            e.put("FAKE_AGENT_LOG_FILE", logFile.toString());
            e.put("FAKE_AGENT_MARKER_FILE", marker.toString());
            e.put("FAKE_GH_LOG", ghLog.toString());
            e.put("FAKE_GH_SPEC", dir.resolve("gh.spec").toString());
            for (int i = 0; i + 1 < kv.length; i += 2) {
                e.put(kv[i], kv[i + 1]);
            }
            return e;
        }

        /** Registra el repo como "demo" en la casa, como hace `ide repo add`: la ventana solo conoce repos registrados. */
        Fx registrado() throws Exception {
            CliOut r = ide(env(), "repo", "add", "demo", repo.toString());
            assertEquals(0, r.exitCode(), "repo add: " + r.stdout() + r.stderr());
            return this;
        }

        Path revisionFile() {
            return home.resolve("repos").resolve("demo").resolve("revision.json");
        }

        CliOut revisar(Map<String, String> env, String... extra) throws Exception {
            List<String> args = new ArrayList<>();
            args.add("revisar");
            args.add(repo.toString());
            args.addAll(List.of(extra));
            return ide(env, args.toArray(String[]::new));
        }

        CliOut ide(Map<String, String> env, String... args) throws Exception {
            List<String> cmd = new ArrayList<>();
            cmd.add(JAVA);
            cmd.add("-cp");
            cmd.add(ideClasses.toString());
            cmd.add("ide.Ide");
            cmd.addAll(List.of(args));
            Map<String, String> all = new HashMap<>(env.isEmpty() ? env() : env);
            all.put("IDEFALSO_HOME", home.toAbsolutePath().toString());
            ExternalProcess.Result res = ExternalProcess.run(
                    new ExternalProcess.Options(cmd, dir, e -> e.putAll(all), null, null, null, 4_000_000, 90_000L), null);
            return new CliOut(res.exitCode(), res.stdout(), res.stderr());
        }

        int llamadas() throws IOException {
            return Files.exists(counter) ? Integer.parseInt(Files.readString(counter, StandardCharsets.UTF_8).trim()) : 0;
        }

        String log() throws IOException {
            return Files.exists(logFile) ? Files.readString(logFile, StandardCharsets.UTF_8) : "";
        }

        /** Los argumentos de la llamada n del agente falso (la linea ARGS= del registro, partida por |). */
        List<String> argsDeLlamada(int n) throws IOException {
            for (String entry : log().split("---\n")) {
                if (entry.startsWith("CALL=" + n + "\n")) {
                    for (String line : entry.split("\n")) {
                        if (line.startsWith("ARGS=")) {
                            return List.of(line.substring(5).split("\\|"));
                        }
                    }
                }
            }
            throw new AssertionError("no hay registro de la llamada " + n + " en:\n" + log());
        }

        /** Las carpetas de los intentos de revision, de la mas vieja a la mas nueva. */
        List<Path> runDirs() throws IOException {
            Path runs = home.resolve("repos").resolve("demo").resolve("runs");
            if (!Files.isDirectory(runs)) {
                return List.of();
            }
            try (Stream<Path> s = Files.list(runs)) {
                return s.filter(p -> p.getFileName().toString().contains("revision")).sorted().collect(Collectors.toList());
            }
        }
    }
}
