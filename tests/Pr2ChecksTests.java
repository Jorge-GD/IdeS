import ide.AppConfig;
import ide.ExternalProcess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bateria TDD de PR2 (ide pr <repo> [--json]): estados desde bucket, 26 checks con exit 0 y 1 rojo,
 * falta check con pista, No checks reported, borrador, log de 2000 lineas filtrado y errores de gh.
 */
public final class Pr2ChecksTests {

    private Pr2ChecksTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Uso: Pr2ChecksTests <testDir> <ideClasses>");
        }
        runAll(Path.of(args[0]), Path.of(args[1]));
    }

    public static void runAll(Path testDir, Path ideClasses) throws Exception {
        Path testClasses = ideClasses.getParent().resolve("test-classes");
        testSinPr(testDir.resolve("01-sin-pr"), ideClasses, testClasses);
        testVerdeYBorrador(testDir.resolve("02-verde"), ideClasses, testClasses);
        testPendienteCodigo8(testDir.resolve("03-pendiente"), ideClasses, testClasses);
        test26ChecksUnRojoExit0(testDir.resolve("04-26-checks-rojo"), ideClasses, testClasses);
        testFaltaCheckConPista(testDir.resolve("05-falta-check"), ideClasses, testClasses);
        testNoChecksReported(testDir.resolve("06-no-checks"), ideClasses, testClasses);
        testLog2000LineasFiltrado(testDir.resolve("07-log-2000"), ideClasses, testClasses);
        testLogConMuchosErroresTope40(testDir.resolve("09-log-errores"), ideClasses, testClasses);
        testErroresGhCodigo2SinTraza(testDir.resolve("08-gh-errores"), ideClasses, testClasses);
        testGhFallaPorOtraCausa(testDir.resolve("10-gh-falla"), ideClasses, testClasses);
        testCheckSinEnlaceDeActionsNoBajaLog(testDir.resolve("11-sin-enlace"), ideClasses, testClasses);
        testBucketDesconocidoNoEsVerde(testDir.resolve("12-bucket-raro"), ideClasses, testClasses);
        testLogConLineasLargasSeCorta(testDir.resolve("13-lineas-largas"), ideClasses, testClasses);
    }

    private static void testSinPr(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/sin-pr");
        Path spec = dir.resolve("gh.spec");
        writeSpec(spec, """
                pr.view.exit=1
                pr.view.stderr=no pull requests found for branch "feat/sin-pr"
                """);
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo", "--json");
        assertEquals(0, res.exitCode(), "sin PR debe salir con 0: " + res.stderr());
        assertContains(res.stdout(), "\"estado\":\"SIN_PR\"", "estado SIN_PR en JSON");
    }

    private static void testVerdeYBorrador(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/verde");
        Path spec = dir.resolve("gh.spec");
        writeSpec(spec, """
                pr.view.exit=0
                pr.view.stdout={"number":42,"title":"[sec] feat","url":"https://example.invalid/pr/42","isDraft":true,"baseRefName":"development","state":"OPEN"}
                pr.checks.exit=0
                pr.checks.stdout=[{"name":"ci-build","state":"COMPLETED","bucket":"pass","workflow":"CI","link":"https://example.invalid/runs/1001"},{"name":"quality-gate","state":"COMPLETED","bucket":"pass","workflow":"QG","link":"https://example.invalid/runs/1002"}]
                """);
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(0, res.exitCode(), "PR verde debe salir con 0: " + res.stderr());
        assertContains(res.stdout(), "VERDE", "debe indicar VERDE");
        assertContains(res.stdout(), "borrador", "debe avisar de PR en borrador");
    }

    private static void testPendienteCodigo8(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/pend");
        Path spec = dir.resolve("gh.spec");
        writeSpec(spec, """
                pr.view.exit=0
                pr.view.stdout={"number":43,"title":"feat","url":"https://example.invalid/pr/43","isDraft":false,"baseRefName":"development","state":"OPEN"}
                pr.checks.exit=8
                pr.checks.stdout=[{"name":"ci-build","state":"COMPLETED","bucket":"pass","workflow":"CI","link":""},{"name":"sec-scan","state":"IN_PROGRESS","bucket":"pending","workflow":"SEC","link":""}]
                """);
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(3, res.exitCode(), "PR con checks pendientes sin rojos debe salir con 3");
        assertContains(res.stdout(), "PENDIENTE", "debe indicar PENDIENTE");
    }

    private static void test26ChecksUnRojoExit0(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/26");
        StringBuilder checksJson = new StringBuilder("[");
        for (int i = 1; i <= 19; i++) {
            checksJson.append("{\"name\":\"pass-").append(i)
                    .append("\",\"state\":\"COMPLETED\",\"bucket\":\"pass\",\"workflow\":\"W\",\"link\":\"\"},");
        }
        for (int i = 1; i <= 6; i++) {
            checksJson.append("{\"name\":\"skip-").append(i)
                    .append("\",\"state\":\"SKIPPED\",\"bucket\":\"skipping\",\"workflow\":\"W\",\"link\":\"\"},");
        }
        // El rojo va al final en la salida de gh, pero bucket="fail" y exit=0
        checksJson.append("{\"name\":\"ci-build-fail\",\"state\":\"COMPLETED\",\"bucket\":\"fail\",\"workflow\":\"CI\",\"link\":\"https://example.invalid/runs/777\"}]");

        Path spec = dir.resolve("gh.spec");
        writeSpec(spec,
                "pr.view.exit=0\n"
                        + "pr.view.stdout={\"number\":44,\"title\":\"feat\",\"url\":\"https://example.invalid/pr/44\",\"isDraft\":false,\"baseRefName\":\"development\",\"state\":\"OPEN\"}\n"
                        + "pr.checks.exit=0\n"
                        + "pr.checks.stdout=" + checksJson + "\n"
                        + "run.view.exit=0\n"
                        + "run.view.stdout=[ERROR] Fallo en test\n");
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(1, res.exitCode(), "26 checks con 1 fail y exit 0 de gh debe salir con 1");
        assertContains(res.stdout(), "ROJO", "estado debe ser ROJO");
        int idxFail = res.stdout().indexOf("ci-build-fail");
        int idxPass = res.stdout().indexOf("pass-1");
        assertTrue(idxFail >= 0 && idxPass >= 0 && idxFail < idxPass,
                "el check en rojo debe ir primero antes que los verdes:\n" + res.stdout());

        CliOut jsonRes = runIde(ideClasses, home, Map.of(), "pr", "demo", "--json");
        assertEquals(1, jsonRes.exitCode(), "json con rojo debe salir con 1");
        int jFail = jsonRes.stdout().indexOf("\"name\":\"ci-build-fail\"");
        int jPass = jsonRes.stdout().indexOf("\"name\":\"pass-1\"");
        assertTrue(jFail >= 0 && jPass >= 0 && jFail < jPass,
                "en JSON el check en rojo debe ir primero");
    }

    private static void testFaltaCheckConPista(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/falta");
        writePrProperties(repo, """
                checks.esperados=ci-build,security-scan
                checks.pista.security-scan=el título no lleva la marca
                """);
        Path spec = dir.resolve("gh.spec");
        writeSpec(spec, """
                pr.view.exit=0
                pr.view.stdout={"number":45,"title":"feat","url":"https://example.invalid/pr/45","isDraft":false,"baseRefName":"development","state":"OPEN"}
                pr.checks.exit=0
                pr.checks.stdout=[{"name":"ci-build","state":"COMPLETED","bucket":"pass","workflow":"CI","link":""}]
                """);
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(1, res.exitCode(), "falta un check esperado debe salir con 1");
        assertContains(res.stdout(), "security-scan", "debe nombrar el check que falta");
        assertContains(res.stdout(), "el título no lleva la marca", "debe mostrar la pista");
    }

    private static void testNoChecksReported(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/nochecks");
        Path spec = dir.resolve("gh.spec");
        writeSpec(spec, """
                pr.view.exit=0
                pr.view.stdout={"number":46,"title":"feat","url":"https://example.invalid/pr/46","isDraft":false,"baseRefName":"development","state":"OPEN"}
                pr.checks.exit=1
                pr.checks.stderr=no checks reported on the 'feat/nochecks' branch
                """);
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(3, res.exitCode(), "No checks reported sin checks esperados debe salir con 3");
        assertContains(res.stdout(), "SIN_CHECKS", "debe indicar estado SIN_CHECKS");
        assertContains(res.stdout(), "sin checks todavía", "debe indicar sin checks todavía");
        assertNotContains(res.stdout(), "[VERDE]", "nunca debe mostrar [VERDE]");

        // Tambien con stdout=[]
        writeSpec(spec, """
                pr.view.exit=0
                pr.view.stdout={"number":46,"title":"feat","url":"https://example.invalid/pr/46","isDraft":false,"baseRefName":"development","state":"OPEN"}
                pr.checks.exit=0
                pr.checks.stdout=[]
                """);
        CliOut emptyArr = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(3, emptyArr.exitCode(), "[] sin checks esperados debe salir con 3");
        assertContains(emptyArr.stdout(), "SIN_CHECKS", "[] debe indicar SIN_CHECKS");
        assertContains(emptyArr.stdout(), "sin checks todavía", "[] debe indicar sin checks todavía");

        // Con checks.esperados configurados y sin checks -> FALTA_CHECK exit 1
        writePrProperties(repo, "checks.esperados=build-ci\n");
        CliOut missingRes = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(1, missingRes.exitCode(), "sin checks pero con checks.esperados debe salir con 1");
        assertContains(missingRes.stdout(), "FALTA_CHECK", "debe indicar FALTA_CHECK");
    }

    private static void testLog2000LineasFiltrado(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/log2000");
        writePrProperties(repo, "log.lineas.clave=MI_PATRON_CLAVE\n");

        Path logFile = dir.resolve("fake-run.log");
        StringBuilder logSb = new StringBuilder();
        for (int i = 1; i <= 2000; i++) {
            if (i == 120) {
                logSb.append("[ERROR] Tests run: 185, Failures: 1, Errors: 0, Skipped: 0\n");
            } else if (i == 850) {
                logSb.append("MI_PATRON_CLAVE: fallo custom en analisis\n");
            } else if (i == 1998) {
                logSb.append("[INFO] BUILD FAILURE\n");
            } else {
                logSb.append("linea de relleno ").append(i).append('\n');
            }
        }
        Files.writeString(logFile, logSb.toString(), StandardCharsets.UTF_8);

        Path spec = dir.resolve("gh.spec");
        writeSpec(spec,
                "pr.view.exit=0\n"
                        + "pr.view.stdout={\"number\":47,\"title\":\"feat\",\"url\":\"https://example.invalid/pr/47\",\"isDraft\":false,\"baseRefName\":\"development\",\"state\":\"OPEN\"}\n"
                        + "pr.checks.exit=0\n"
                        + "pr.checks.stdout=[{\"name\":\"ci-build\",\"state\":\"COMPLETED\",\"bucket\":\"fail\",\"workflow\":\"CI\",\"link\":\"https://example.invalid/runs/9184\"}]\n"
                        + "run.view.exit=0\n"
                        + "run.view.file=" + logFile.toAbsolutePath() + "\n");
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(1, res.exitCode(), "check rojo con log de 2000 lineas debe salir con 1");
        assertContains(res.stdout(), "Failures: 1", "debe incluir linea clave 1");
        assertContains(res.stdout(), "MI_PATRON_CLAVE", "debe incluir linea clave 2 (de pr.properties)");
        assertContains(res.stdout(), "BUILD FAILURE", "debe incluir linea clave 3");
        assertContains(res.stdout(), "linea de relleno 2000", "debe incluir las 25 del final");
        assertNotContains(res.stdout(), "linea de relleno 500", "no debe volcar el log entero de 2000 lineas");
        assertTrue(Files.isDirectory(home.resolve("repos/demo/pr")),
                "el log debe guardarse en IDEFALSO_HOME/repos/demo/pr");
        assertTrue(!Files.exists(repo.resolve(".idefalso/pr")),
                "el log nunca debe guardarse dentro del repo");
    }

    private static void testLogConMuchosErroresTope40(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/errores");

        Path logFile = dir.resolve("fake-run.log");
        StringBuilder logSb = new StringBuilder();
        for (int i = 1; i <= 2000; i++) {
            logSb.append("[ERROR] fallo numero ").append(i).append('\n');
        }
        Files.writeString(logFile, logSb.toString(), StandardCharsets.UTF_8);

        Path spec = dir.resolve("gh.spec");
        writeSpec(spec,
                "pr.view.exit=0\n"
                        + "pr.view.stdout={\"number\":48,\"title\":\"feat\",\"url\":\"https://example.invalid/pr/48\",\"isDraft\":false,\"baseRefName\":\"development\",\"state\":\"OPEN\"}\n"
                        + "pr.checks.exit=0\n"
                        + "pr.checks.stdout=[{\"name\":\"ci-build\",\"state\":\"COMPLETED\",\"bucket\":\"fail\",\"workflow\":\"CI\",\"link\":\"https://example.invalid/runs/9185\"}]\n"
                        + "run.view.exit=0\n"
                        + "run.view.file=" + logFile.toAbsolutePath() + "\n");
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);
        String saved = home.resolve("repos/demo/pr/run-9185-failed.log").toAbsolutePath().toString();

        // 40 clave + 25 del final = 65 como mucho; el resto, contado y con la ruta del log guardado
        CliOut text = runIde(ideClasses, home, Map.of(), "pr", "demo");
        long keyText = text.stdout().lines().filter(l -> l.contains("[ERROR] fallo numero")).count();
        assertEquals(65L, keyText, "texto: 40 lineas clave y las 25 del final");
        assertContains(text.stdout(), "[ERROR] fallo numero 40\n", "texto: la clave 40 sigue");
        assertNotContains(text.stdout(), "[ERROR] fallo numero 41\n", "texto: la clave 41 ya no sale");
        assertContains(text.stdout(), "[ERROR] fallo numero 2000", "texto: las 25 del final siguen");
        assertContains(text.stdout(), "… y 1935 más", "texto: dice cuantas faltan");
        assertContains(text.stdout(), saved, "texto: da la ruta del log guardado");
        assertTrue(Files.readString(Path.of(saved), StandardCharsets.UTF_8).contains("fallo numero 500"),
                "el log guardado sigue entero");

        CliOut json = runIde(ideClasses, home, Map.of(), "pr", "demo", "--json");
        long keyJson = json.stdout().split("\\[ERROR\\] fallo numero ", -1).length - 1;
        assertEquals(65L, keyJson, "json: 40 lineas clave y las 25 del final");
        assertContains(json.stdout(), "… y 1935 más", "json: dice cuantas faltan");
        assertContains(json.stdout(), "\"savedPath\":\"" + saved + "\"", "json: la ruta del log guardado");
        assertNotContains(json.stdout(), "fallo numero 500", "json: no vuelca el log entero");
    }

    /** X1: 30 lineas de 200 KB en el log del check fallido salen cortadas a 2.000 en la orden y en --json; el log guardado queda entero. */
    private static void testLogConLineasLargasSeCorta(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/largas");

        Path logFile = dir.resolve("fake-run.log");
        String larga = "[ERROR] " + "x".repeat(199_992);
        StringBuilder logSb = new StringBuilder("inicio del job\n");
        for (int i = 0; i < 30; i++) {
            logSb.append(larga).append('\n');
        }
        logSb.append("[INFO] BUILD FAILURE\n");
        Files.writeString(logFile, logSb.toString(), StandardCharsets.UTF_8);

        Path spec = dir.resolve("gh.spec");
        writeSpec(spec,
                "pr.view.exit=0\n"
                        + "pr.view.stdout={\"number\":49,\"title\":\"feat\",\"url\":\"https://example.invalid/pr/49\",\"isDraft\":false,\"baseRefName\":\"development\",\"state\":\"OPEN\"}\n"
                        + "pr.checks.exit=0\n"
                        + "pr.checks.stdout=[{\"name\":\"ci-build\",\"state\":\"COMPLETED\",\"bucket\":\"fail\",\"workflow\":\"CI\",\"link\":\"https://example.invalid/runs/9186\"}]\n"
                        + "run.view.exit=0\n"
                        + "run.view.file=" + logFile.toAbsolutePath() + "\n");
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        String marca = "… (198000 caracteres más)";
        for (String[] args : new String[][] {{"pr", "demo"}, {"pr", "demo", "--json"}}) {
            String modo = String.join(" ", args);
            CliOut res = runIde(ideClasses, home, Map.of(), args);
            assertEquals(1, res.exitCode(), modo + ": check rojo sale con 1");
            assertContains(res.stdout(), marca, modo + ": la linea larga se corta y dice cuantos caracteres faltan");
            assertTrue(res.stdout().length() < 100_000, modo + ": se enseñan " + res.stdout().length() + " caracteres, no 6 MB");
            assertContains(res.stdout(), "BUILD FAILURE", modo + ": las lineas cortas salen igual");
        }
        Path saved = home.resolve("repos/demo/pr/run-9186-failed.log");
        assertTrue(Files.size(saved) > 6_000_000L, "el log guardado queda entero: " + Files.size(saved));
        assertEquals(logSb.toString(), Files.readString(saved, StandardCharsets.UTF_8), "el log guardado no se toca");
    }

    private static void testErroresGhCodigo2SinTraza(Path dir, Path ideClasses, Path testClasses) throws Exception {
        // 1. gh inexistente -> codigo 2, sin stacktrace
        {
            Path home = dir.resolve("missing-home");
            Path repo = initRepo(dir.resolve("missing-repo"), "feat/err");
            Files.createDirectories(home);
            Files.writeString(home.resolve("config.properties"),
                    "gh.command=gh-que-no-existe-en-la-jaula\n", StandardCharsets.UTF_8);
            registerRepo(ideClasses, home, "demo", repo);
            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
            assertEquals(2, res.exitCode(), "sin gh debe salir con 2");
            assertNotContains(res.stderr(), "at ide.", "sin traza Java");
        }

        // 2. gh sin sesion -> codigo 2, sin stacktrace
        {
            Path home = dir.resolve("noauth-home");
            Path repo = initRepo(dir.resolve("noauth-repo"), "feat/err");
            Path spec = dir.resolve("noauth.spec");
            writeSpec(spec, """
                    pr.view.exit=1
                    pr.view.stderr=To get started with GitHub CLI, please run: gh auth login
                    """);
            setupHomeWithFakeGh(home, testClasses, spec, null);
            registerRepo(ideClasses, home, "demo", repo);
            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
            assertEquals(2, res.exitCode(), "gh sin sesion debe salir con 2");
            assertNotContains(res.stderr(), "at ide.", "sin traza Java");
        }

        // 3. gh viejo que no admite --json en pr checks -> codigo 2, sin stacktrace
        {
            Path home = dir.resolve("oldgh-home");
            Path repo = initRepo(dir.resolve("oldgh-repo"), "feat/err");
            Path spec = dir.resolve("oldgh.spec");
            writeSpec(spec, """
                    pr.view.exit=0
                    pr.view.stdout={"number":48,"title":"feat","url":"https://example.invalid/pr/48","isDraft":false,"baseRefName":"development","state":"OPEN"}
                    pr.checks.exit=1
                    pr.checks.stderr=unknown flag: --json
                    """);
            setupHomeWithFakeGh(home, testClasses, spec, null);
            registerRepo(ideClasses, home, "demo", repo);
            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
            assertEquals(2, res.exitCode(), "gh sin --json debe salir con 2");
            assertNotContains(res.stderr(), "at ide.", "sin traza Java");
        }
    }

    private static final String PR_VIEW_OPEN = "pr.view.exit=0\n"
            + "pr.view.stdout={\"number\":60,\"title\":\"feat\",\"url\":\"https://example.invalid/pr/60\",\"isDraft\":false,\"baseRefName\":\"development\",\"state\":\"OPEN\"}\n";

    /** TP6: un 502, una salida que no es JSON o 30 s colgado salen como «gh ha fallado: ...», con codigo 2 y sin traza. */
    private static void testGhFallaPorOtraCausa(Path dir, Path ideClasses, Path testClasses) throws Exception {
        String[][] casos = {
                {"502", "pr.view.exit=1\npr.view.stderr=HTTP 502: Bad Gateway (https://api.github.com/graphql)\n"},
                {"no-json-view", "pr.view.exit=0\npr.view.stdout=<html><body>502 Bad Gateway</body></html>\n"},
                {"no-json-checks", PR_VIEW_OPEN + "pr.checks.exit=0\npr.checks.stdout=[{\"name\": roto\n"},
                {"502-checks", PR_VIEW_OPEN + "pr.checks.exit=1\npr.checks.stderr=HTTP 502: Bad Gateway\n"},
        };
        for (String[] caso : casos) {
            Path home = dir.resolve(caso[0] + "-home");
            Path repo = initRepo(dir.resolve(caso[0] + "-repo"), "feat/gh");
            Path spec = dir.resolve(caso[0] + ".spec");
            writeSpec(spec, caso[1]);
            setupHomeWithFakeGh(home, testClasses, spec, null);
            registerRepo(ideClasses, home, "demo", repo);

            CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
            assertEquals(2, res.exitCode(), caso[0] + ": gh que falla debe salir con 2 (no con 1, que es rojo): " + res.stderr());
            assertContains(res.stderr(), "gh ha fallado:", caso[0] + ": mensaje legible");
            assertNotContains(res.stderr(), "Error interno", caso[0] + ": sin Error interno");
            assertNotContains(res.stderr(), "at ide.", caso[0] + ": sin traza Java");

            CliOut json = runIde(ideClasses, home, Map.of(), "pr", "demo", "--json");
            assertEquals(2, json.exitCode(), caso[0] + ": --json tambien sale con 2");
            assertContains(json.stdout(), "\"ghAvailable\":false", caso[0] + ": el JSON dice que gh no ha contestado");
            assertContains(json.stdout(), "gh ha fallado:", caso[0] + ": el JSON lleva el error legible");
        }

        // 30 s colgado: gh no contesta en el tope de tiempo
        Path home = dir.resolve("cuelga-home");
        Path repo = initRepo(dir.resolve("cuelga-repo"), "feat/gh");
        Path spec = dir.resolve("cuelga.spec");
        writeSpec(spec, "pr.view.exit=0\npr.view.sleepMs=60000\n");
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);
        CliOut hung = runIdeWithin(60_000L, ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(2, hung.exitCode(), "gh colgado debe salir con 2: " + hung.stderr());
        assertContains(hung.stderr(), "gh ha fallado:", "gh colgado: mensaje legible");
        assertContains(hung.stderr(), "30 s", "gh colgado: dice cuanto esperó");
        assertNotContains(hung.stderr(), "at ide.", "gh colgado: sin traza Java");
    }

    /** TP8: un check en rojo sin enlace a un run de Actions no baja el log de otro run. */
    private static void testCheckSinEnlaceDeActionsNoBajaLog(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/sin-enlace");
        Path spec = dir.resolve("gh.spec");
        Path ghLog = dir.resolve("gh.log");
        writeSpec(spec, PR_VIEW_OPEN
                + "pr.checks.exit=0\n"
                + "pr.checks.stdout=[{\"name\":\"Sonar\",\"state\":\"FAILURE\",\"bucket\":\"fail\",\"workflow\":\"\",\"link\":\"https://sonar.example.invalid/dashboard?id=x\"},"
                + "{\"name\":\"sin-link\",\"state\":\"FAILURE\",\"bucket\":\"fail\",\"workflow\":\"CI\",\"link\":\"\"}]\n"
                + "run.view.exit=0\n"
                + "run.view.stdout=[ERROR] log de OTRO run\n");
        setupHomeWithFakeGh(home, testClasses, spec, ghLog);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(1, res.exitCode(), "dos checks en rojo salen con 1: " + res.stderr());
        assertContains(res.stdout(), "este check no es de Actions: ábrelo en su enlace", "dice que no es de Actions");
        assertNotContains(res.stdout(), "log de OTRO run", "no enseña el log de otro run");
        assertNotContains(Files.readString(ghLog, StandardCharsets.UTF_8), "run|", "no llama a gh run list ni a gh run view");

        CliOut json = runIde(ideClasses, home, Map.of(), "pr", "demo", "--json");
        assertContains(json.stdout(), "este check no es de Actions: ábrelo en su enlace", "el JSON lleva el aviso");
        assertNotContains(json.stdout(), "log de OTRO run", "el JSON no lleva el log de otro run");
    }

    /** TP10: lo que no se reconoce no es verde: «sin clasificar» y codigo 3. */
    private static void testBucketDesconocidoNoEsVerde(Path dir, Path ideClasses, Path testClasses) throws Exception {
        Path home = dir.resolve("home");
        Path repo = initRepo(dir.resolve("repo"), "feat/bucket");
        Path spec = dir.resolve("gh.spec");
        writeSpec(spec, PR_VIEW_OPEN
                + "pr.checks.exit=0\n"
                + "pr.checks.stdout=[{\"name\":\"ci-build\",\"state\":\"SUCCESS\",\"bucket\":\"pass\",\"workflow\":\"CI\",\"link\":\"\"},"
                + "{\"name\":\"sin-bucket\",\"state\":\"FAILURE\",\"workflow\":\"X\",\"link\":\"\"},"
                + "{\"name\":\"bucket-raro\",\"state\":\"SUCCESS\",\"bucket\":\"mystery\",\"workflow\":\"X\",\"link\":\"\"}]\n");
        setupHomeWithFakeGh(home, testClasses, spec, null);
        registerRepo(ideClasses, home, "demo", repo);

        CliOut res = runIde(ideClasses, home, Map.of(), "pr", "demo");
        assertEquals(3, res.exitCode(), "checks sin clasificar salen con 3: " + res.stdout() + res.stderr());
        assertNotContains(res.stdout(), "[VERDE]", "no es verde");
        assertContains(res.stdout(), "SIN_CLASIFICAR", "el estado dice sin clasificar");
        assertContains(res.stdout(), "sin clasificar\tsin-bucket", "el check sin bucket se enseña como sin clasificar");
        assertContains(res.stdout(), "sin clasificar\tbucket-raro", "el check con bucket desconocido tambien");

        CliOut json = runIde(ideClasses, home, Map.of(), "pr", "demo", "--json");
        assertEquals(3, json.exitCode(), "--json sale con 3");
        assertContains(json.stdout(), "\"estado\":\"SIN_CLASIFICAR\"", "el JSON lleva el estado");
    }

    private static void setupHomeWithFakeGh(Path home, Path testClasses, Path spec, Path log) throws IOException {
        Files.createDirectories(home);
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        StringBuilder cfg = new StringBuilder();
        cfg.append("gh.command=\"").append(javaExe.replace("\\", "\\\\")).append("\" -cp \"")
                .append(testClasses.toString().replace("\\", "\\\\")).append("\" FakeGh\n");
        Files.writeString(home.resolve("config.properties"), cfg.toString(), StandardCharsets.UTF_8);
        // Guardamos la ruta del spec en un fichero auxiliar o la pasamos por env en runIde
        Files.writeString(home.resolve(".fake-gh-spec-path"), spec.toAbsolutePath().toString(), StandardCharsets.UTF_8);
        if (log != null) {
            Files.writeString(home.resolve(".fake-gh-log-path"), log.toAbsolutePath().toString(), StandardCharsets.UTF_8);
        }
    }

    private static void registerRepo(Path ideClasses, Path home, String id, Path repo) throws Exception {
        CliOut res = runIde(ideClasses, home, Map.of(), "repo", "add", id, repo.toString());
        assertEquals(0, res.exitCode(), "repo add fallo: " + res.stderr());
    }

    private record CliOut(int exitCode, String stdout, String stderr) {}

    private static CliOut runIde(Path ideClasses, Path home, Map<String, String> extraEnv, String... args)
            throws IOException, InterruptedException {
        return runIdeWithin(15_000L, ideClasses, home, extraEnv, args);
    }

    private static CliOut runIdeWithin(long timeoutMs, Path ideClasses, Path home, Map<String, String> extraEnv,
            String... args) throws IOException, InterruptedException {
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        cmd.add("-cp");
        cmd.add(ideClasses.toString());
        cmd.add("ide.Ide");
        cmd.addAll(List.of(args));

        var env = new java.util.HashMap<String, String>();
        env.put("IDEFALSO_HOME", home.toAbsolutePath().toString());
        Path specPtr = home.resolve(".fake-gh-spec-path");
        if (Files.isRegularFile(specPtr)) {
            env.put("FAKE_GH_SPEC", Files.readString(specPtr, StandardCharsets.UTF_8).trim());
        }
        Path logPtr = home.resolve(".fake-gh-log-path");
        if (Files.isRegularFile(logPtr)) {
            env.put("FAKE_GH_LOG", Files.readString(logPtr, StandardCharsets.UTF_8).trim());
        }
        env.putAll(extraEnv);

        ExternalProcess.Result res = ExternalProcess.run(
                new ExternalProcess.Options(cmd, home, e -> e.putAll(env), null, null, null, 2_000_000, timeoutMs),
                null);
        return new CliOut(res.exitCode(), res.stdout(), res.stderr());
    }

    private static Path initRepo(Path dir, String branch) throws Exception {
        Files.createDirectories(dir);
        git(dir, "init", "-b", branch);
        git(dir, "config", "user.name", "Test");
        git(dir, "config", "user.email", "test@local");
        git(dir, "config", "commit.gpgsign", "false");
        Files.writeString(dir.resolve("README.md"), "init\n", StandardCharsets.UTF_8);
        git(dir, "add", "README.md");
        git(dir, "commit", "-m", "init");
        return dir;
    }

    private static void writePrProperties(Path repo, String content) throws IOException {
        Path p = repo.resolve(".idefalso/pr.properties");
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    private static void writeSpec(Path spec, String content) throws IOException {
        Files.createDirectories(spec.getParent());
        Files.writeString(spec, content, StandardCharsets.UTF_8);
    }

    private static void git(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        var res = ExternalProcess.run(cmd, dir, 15_000);
        if (res.exitCode() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " exit=" + res.exitCode()
                    + " err=" + res.stderr());
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | esperado=" + expected + " actual=" + actual);
        }
    }

    private static void assertContains(String haystack, String needle, String msg) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError(msg + " | falta '" + needle + "' en:\n" + haystack);
        }
    }

    private static void assertNotContains(String haystack, String needle, String msg) {
        if (haystack != null && haystack.contains(needle)) {
            throw new AssertionError(msg + " | no debia contener '" + needle + "' en:\n" + haystack);
        }
    }
}
