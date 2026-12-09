import ide.AppConfig;
import ide.ExternalProcess;
import ide.FotoStore;
import ide.GitClient;
import ide.RepoConfig;
import ide.RepoStore;
import ide.pr.PrDeliveryService;
import ide.pr.PrepushCommand;
import ide.pr.PrepushReport;
import ide.pr.PrepushService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bateria TDD de PR1 (prepush): 8 comprobaciones (BIEN/MAL/SIN_MEDIR), sin pr.properties,
 * cuerpo propuesto, codigos de salida CLI y salida --json.
 */
public final class Pr1PrepushTests {

    private Pr1PrepushTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Uso: Pr1PrepushTests <testDir> <ideClasses> [case]");
        }
        Path testDir = Path.of(args[0]);
        Path ideClasses = Path.of(args[1]);
        String only = args.length >= 3 ? args[2] : "";
        if (only.isBlank()) {
            runAll(testDir, ideClasses);
            return;
        }
        switch (only) {
            case "n1" -> testN1Renames(testDir.resolve("n1"));
            case "n2" -> testN2RemoteBase(testDir.resolve("n2"));
            case "n3" -> testN3StaleSurefire(testDir.resolve("n3"));
            case "n4" -> testN4Comments(testDir.resolve("n4"));
            case "v4" -> testV4NoOwnCommits(testDir.resolve("v4"));
            case "r6" -> testR6RamaSueltaYArbolSucio(testDir.resolve("r6"));
            case "r7" -> testR7BaseConRamaIgualQueUnaEtiqueta(testDir.resolve("r7"));
            default -> throw new IllegalArgumentException("Caso desconocido en Pr1PrepushTests: " + only);
        }
    }

    public static void runAll(Path testDir, Path ideClasses) throws Exception {
        testVeredicto(testDir.resolve("01-veredicto"));
        testRama(testDir.resolve("02-rama"));
        testTests(testDir.resolve("03-tests"));
        testCobertura(testDir.resolve("04-cobertura"));
        testPuertas(testDir.resolve("05-puertas"));
        testMarcadores(testDir.resolve("06-marcadores"));
        testParent(testDir.resolve("07-parent"));
        testTituloCuerpoSinPropertiesYCli(testDir.resolve("08-titulo-cli"), ideClasses);
        testN1Renames(testDir.resolve("09-n1-renames"));
        testN2RemoteBase(testDir.resolve("10-n2-remote-base"));
        testN3StaleSurefire(testDir.resolve("11-n3-stale-surefire"));
        testN4Comments(testDir.resolve("12-n4-comments"));
        testV4NoOwnCommits(testDir.resolve("13-v4-no-own-commits"));
        testR6RamaSueltaYArbolSucio(testDir.resolve("14-r6-rama-suelta"));
        testR7BaseConRamaIgualQueUnaEtiqueta(testDir.resolve("15-r7-base-etiqueta"));
    }

    private static void testVeredicto(Path dir) throws Exception {
        // SIN_MEDIR: sin foto activa ni veredicto.properties
        {
            Path home = dir.resolve("sin-foto-home");
            Path repo = initGitRepo(dir.resolve("sin-foto-repo"), "main");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "veredicto", PrepushReport.Status.SIN_MEDIR, "");
        }

        // BIEN: VERDE vigente en veredicto.properties
        {
            Path home = dir.resolve("verde-home");
            Path repo = initGitRepo(dir.resolve("verde-repo"), "main");
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.writeString(repo.resolve("src/main/java/App.java"), "class App {}\n", StandardCharsets.UTF_8);
            git(repo, "add", "src/main/java/App.java");
            git(repo, "commit", "-m", "init app");
            RepoConfig rc = registerRepo(home, "demo", repo);
            AppConfig cfg = AppConfig.load(home);
            FotoStore fs = new FotoStore(cfg);
            fs.capture(rc, "base");
            FotoStore.FotoMeta foto = fs.latestActive(rc);

            Files.writeString(repo.resolve("src/main/java/App.java"), "class App { int x = 1; }\n", StandardCharsets.UTF_8);
            String deltaHash = computeDeltaHash(cfg, fs, rc);
            writeVeredictoProperties(foto.dir(), "VERDE", true, "los tests afectados pasan (2 ejecutados, 0 saltados)",
                    2, 0, 0, deltaHash, List.of());

            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "veredicto", PrepushReport.Status.BIEN, "");

            // MAL: editar fichero tras VERDE -> veredicto desactualizado
            Files.writeString(repo.resolve("src/main/java/App.java"), "class App { int x = 2; }\n", StandardCharsets.UTF_8);
            PrepushReport outdated = evaluate(home, rc, "");
            assertCheck(outdated, "veredicto", PrepushReport.Status.MAL, "desactualizado");
        }

        // MAL: ROJO con fichero:linea
        {
            Path home = dir.resolve("rojo-home");
            Path repo = initGitRepo(dir.resolve("rojo-repo"), "main");
            Files.createDirectories(repo.resolve("src/test/java/demo"));
            Files.writeString(repo.resolve("src/test/java/demo/AppTest.java"),
                    "package demo;\nclass AppTest {\n  void t() {}\n}\n", StandardCharsets.UTF_8);
            git(repo, "add", "src/test/java/demo/AppTest.java");
            git(repo, "commit", "-m", "init test");
            RepoConfig rc = registerRepo(home, "demo", repo);
            AppConfig cfg = AppConfig.load(home);
            FotoStore fs = new FotoStore(cfg);
            fs.capture(rc, "base");
            FotoStore.FotoMeta foto = fs.latestActive(rc);

            Files.writeString(repo.resolve("src/test/java/demo/AppTest.java"),
                    "package demo;\nclass AppTest {\n  void t() { int a = 1; }\n}\n", StandardCharsets.UTF_8);
            String deltaHash = computeDeltaHash(cfg, fs, rc);
            writeVeredictoProperties(foto.dir(), "ROJO", false, "fallaron 1 test(s) de 1 ejecutados",
                    1, 0, 1, deltaHash,
                    List.<String[]>of(new String[]{"demo.AppTest", "t", "expected 1", "src/test/java/demo/AppTest.java", "3"}));

            PrepushReport rep = evaluate(home, rc, "");
            PrepushReport.Check c = assertCheck(rep, "veredicto", PrepushReport.Status.MAL, "");
            assertEquals("src/test/java/demo/AppTest.java:3", c.ubicacion(), "ubicacion de fallo en veredicto");
        }
    }

    private static void testRama(Path dir) throws Exception {
        // BIEN: arbol limpio en una rama de trabajo y sin pr.properties (main, master, development y develop ya cuentan siempre)
        {
            Path home = dir.resolve("sin-props-home");
            Path repo = initGitRepo(dir.resolve("sin-props-repo"), "feat/demo");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "rama", PrepushReport.Status.BIEN, "");
        }

        // C5: la misma regla que el push. Lo que pone ramas.protegidas se suma: main sigue protegida con release,x
        for (String rama : List.of("main", "master", "develop", "development", "release", "x")) {
            Path home = dir.resolve("suma-" + rama + "-home");
            Path repo = initGitRepo(dir.resolve("suma-" + rama + "-repo"), rama);
            writePrProperties(repo, "ramas.protegidas=release,x\n");
            git(repo, "add", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "pr props");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "rama", PrepushReport.Status.MAL, "rama protegida: " + rama);
        }

        // C5: la rama por defecto del remoto (refs/remotes/origin/HEAD -> trunk) tambien es protegida; una de trabajo no
        for (String rama : List.of("trunk", "feat/uno")) {
            Path home = dir.resolve("remoto-" + rama.replace('/', '-') + "-home");
            Path repo = initGitRepo(dir.resolve("remoto-" + rama.replace('/', '-') + "-repo"), "trunk");
            Path bare = dir.resolve("remoto-" + rama.replace('/', '-') + ".git");
            Files.createDirectories(bare);
            git(bare, "init", "-q", "--bare", "-b", "trunk");
            git(repo, "remote", "add", "origin", bare.toString());
            git(repo, "push", "-q", "-u", "origin", "trunk");
            git(repo, "remote", "set-head", "origin", "trunk");
            if (!rama.equals("trunk")) {
                git(repo, "checkout", "-q", "-b", rama);
            }
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            if (rama.equals("trunk")) {
                assertCheck(rep, "rama", PrepushReport.Status.MAL, "rama protegida: trunk");
            } else {
                assertCheck(rep, "rama", PrepushReport.Status.BIEN, "");
            }
        }

        // BIEN: rama de trabajo limpia + ramas.protegidas=main,master
        {
            Path home = dir.resolve("bien-home");
            Path repo = initGitRepo(dir.resolve("bien-repo"), "feat/ok");
            writePrProperties(repo, "ramas.protegidas=main,master\n");
            git(repo, "add", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "pr props");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "rama", PrepushReport.Status.BIEN, "");
        }

        // MAL: arbol sucio con cambios sin commit
        {
            Path home = dir.resolve("sucio-home");
            Path repo = initGitRepo(dir.resolve("sucio-repo"), "feat/dirty");
            writePrProperties(repo, "ramas.protegidas=main,master\n");
            git(repo, "add", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "pr props");
            Files.writeString(repo.resolve("dirty.txt"), "sin commit\n", StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "rama", PrepushReport.Status.MAL, "");
        }

        // MAL: rama actual en ramas.protegidas
        {
            Path home = dir.resolve("prot-home");
            Path repo = initGitRepo(dir.resolve("prot-repo"), "master");
            writePrProperties(repo, "ramas.protegidas=main,master\n");
            git(repo, "add", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "pr props");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "rama", PrepushReport.Status.MAL, "master");
        }
    }

    private static void testTests(Path dir) throws Exception {
        // SIN_MEDIR: proyecto sin pom.xml ni informes Surefire
        {
            Path home = dir.resolve("sin-pom-home");
            Path repo = initGitRepo(dir.resolve("sin-pom-repo"), "feat/t");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "tests", PrepushReport.Status.SIN_MEDIR, "");
        }

        // MAL: proyecto con pom.xml sin informes Surefire
        {
            Path home = dir.resolve("sin-xml-home");
            Path repo = initGitRepo(dir.resolve("sin-xml-repo"), "feat/t");
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "tests", PrepushReport.Status.MAL, "");
        }

        // BIEN: XMLs de Surefire verdes, cuenta total
        {
            Path home = dir.resolve("verde-home");
            Path repo = initGitRepo(dir.resolve("verde-repo"), "feat/t");
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Path sr = repo.resolve("target/surefire-reports");
            Files.createDirectories(sr);
            Files.writeString(sr.resolve("TEST-demo.OneTest.xml"),
                    "<testsuite name=\"demo.OneTest\" tests=\"3\" failures=\"0\" errors=\"0\" skipped=\"1\">"
                            + "<testcase classname=\"demo.OneTest\" name=\"a\"/>"
                            + "<testcase classname=\"demo.OneTest\" name=\"b\"/>"
                            + "<testcase classname=\"demo.OneTest\" name=\"c\"><skipped/></testcase>"
                            + "</testsuite>\n",
                    StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "tests", PrepushReport.Status.BIEN, "3");
        }

        // MAL: XML con fallo y su fichero:linea
        {
            Path home = dir.resolve("fallo-home");
            Path repo = initGitRepo(dir.resolve("fallo-repo"), "feat/t");
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/test/java/demo"));
            Files.writeString(repo.resolve("src/test/java/demo/FailTest.java"),
                    "package demo;\nclass FailTest {\n  void bad() {}\n}\n", StandardCharsets.UTF_8);
            Path sr = repo.resolve("target/surefire-reports");
            Files.createDirectories(sr);
            Files.writeString(sr.resolve("TEST-demo.FailTest.xml"),
                    "<testsuite name=\"demo.FailTest\" tests=\"1\" failures=\"1\" errors=\"0\" skipped=\"0\">"
                            + "<testcase classname=\"demo.FailTest\" name=\"bad\">"
                            + "<failure message=\"boom\">AssertionError: boom\n"
                            + "\tat demo.FailTest.bad(FailTest.java:42)\n"
                            + "</failure></testcase></testsuite>\n",
                    StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            PrepushReport.Check c = assertCheck(rep, "tests", PrepushReport.Status.MAL, "");
            assertEquals("src/test/java/demo/FailTest.java:42", c.ubicacion(), "ubicacion de fallo Surefire");
        }

        // MAL: XML ilegible
        {
            Path home = dir.resolve("ilegible-home");
            Path repo = initGitRepo(dir.resolve("ilegible-repo"), "feat/t");
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Path sr = repo.resolve("target/surefire-reports");
            Files.createDirectories(sr);
            Files.writeString(sr.resolve("TEST-demo.BadXmlTest.xml"), "<testsuite><broken", StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "tests", PrepushReport.Status.MAL, "");
        }
    }

    private static void testCobertura(Path dir) throws Exception {
        // BIEN: dos modulos sumados por columnas LINE_MISSED, LINE_COVERED, BRANCH_MISSED, BRANCH_COVERED
        {
            Path home = dir.resolve("bien-home");
            Path repo = initGitRepo(dir.resolve("bien-repo"), "feat/cov");
            writePrProperties(repo, "cobertura.minima.lineas=70\ncobertura.minima.ramas=60\n");
            // mod-a: 80/100 lines, 15/20 branches
            writeJacocoCsv(repo.resolve("mod-a/target/site/jacoco/jacoco.csv"), 20, 80, 5, 15);
            // mod-b: 70/100 lines, 10/20 branches -> total: 150/200=75%, 25/40=62.5%
            writeJacocoCsv(repo.resolve("mod-b/target/site/jacoco/jacoco.csv"), 30, 70, 10, 10);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "cobertura", PrepushReport.Status.BIEN, "");
        }

        // MAL: lineas o ramas por debajo del minimo
        {
            Path home = dir.resolve("mal-home");
            Path repo = initGitRepo(dir.resolve("mal-repo"), "feat/cov");
            writePrProperties(repo, "cobertura.minima.lineas=80\ncobertura.minima.ramas=60\n");
            writeJacocoCsv(repo.resolve("target/site/jacoco/jacoco.csv"), 50, 50, 5, 15);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "cobertura", PrepushReport.Status.MAL, "");
        }

        // SIN_MEDIR (a): sin jacoco.csv -> SIN_MEDIR y nunca dice 0 % ni 0%
        {
            Path home = dir.resolve("sin-csv-home");
            Path repo = initGitRepo(dir.resolve("sin-csv-repo"), "feat/cov");
            writePrProperties(repo, "cobertura.minima.lineas=65\ncobertura.minima.ramas=65\n");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            PrepushReport.Check c = assertCheck(rep, "cobertura", PrepushReport.Status.SIN_MEDIR, "");
            assertNotContains(c.detalle(), "0 %", "cobertura sin informe no debe decir 0 %");
            assertNotContains(c.detalle(), "0%", "cobertura sin informe no debe decir 0%");
            assertNotContains(rep.cuerpoPropuesto(), "0 %", "cuerpo sin cobertura no debe decir 0 %");
            assertNotContains(rep.cuerpoPropuesto(), "0%", "cuerpo sin cobertura no debe decir 0%");
        }

        // SIN_MEDIR (b): jacoco.csv mas viejo que un fichero de src/main -> SIN_MEDIR conteniendo "informe viejo"
        {
            Path home = dir.resolve("viejo-home");
            Path repo = initGitRepo(dir.resolve("viejo-repo"), "feat/cov");
            writePrProperties(repo, "cobertura.minima.lineas=65\ncobertura.minima.ramas=65\n");
            Path csv = repo.resolve("target/site/jacoco/jacoco.csv");
            writeJacocoCsv(csv, 10, 90, 2, 18);
            Files.setLastModifiedTime(csv, FileTime.from(Instant.now().minusSeconds(3600)));

            Path mainJava = repo.resolve("src/main/java/Demo.java");
            Files.createDirectories(mainJava.getParent());
            Files.writeString(mainJava, "class Demo {}\n", StandardCharsets.UTF_8);
            Files.setLastModifiedTime(mainJava, FileTime.from(Instant.now()));

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "cobertura", PrepushReport.Status.SIN_MEDIR, "informe viejo");
        }

        // SIN_MEDIR (c): sin cobertura.minima.* en pr.properties -> SIN_MEDIR
        {
            Path home = dir.resolve("sin-min-home");
            Path repo = initGitRepo(dir.resolve("sin-min-repo"), "feat/cov");
            writeJacocoCsv(repo.resolve("target/site/jacoco/jacoco.csv"), 10, 90, 2, 18);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "cobertura", PrepushReport.Status.SIN_MEDIR, "");
        }
    }

    private static void testPuertas(Path dir) throws Exception {
        // SIN_MEDIR: sin rama.base o rama base inexistente
        {
            Path home = dir.resolve("sin-base-home");
            Path repo = initGitRepo(dir.resolve("sin-base-repo"), "feat/p");
            writePrProperties(repo, "rama.base=no-existe\n");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.SIN_MEDIR, "");
        }

        // BIEN: diff limpio contra rama.base añadiendo asserts
        {
            Path home = dir.resolve("bien-home");
            Path repo = initGitRepo(dir.resolve("bien-repo"), "main");
            Files.createDirectories(repo.resolve("src/test/java"));
            Files.writeString(repo.resolve("src/test/java/ATest.java"),
                    "class ATest {\n  void t() {\n    assertTrue(true);\n  }\n}\n", StandardCharsets.UTF_8);
            git(repo, "add", ".");
            git(repo, "commit", "-m", "base");
            git(repo, "checkout", "-b", "feat/ok");
            writePrProperties(repo, "rama.base=main\n");
            Files.writeString(repo.resolve("src/test/java/ATest.java"),
                    "class ATest {\n  void t() {\n    assertTrue(true);\n    assertEquals(1, 1);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", ".");
            git(repo, "commit", "-m", "add assert");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.BIEN, "");
        }

        // MAL (a): añade @Disabled -> MAL con fichero:linea exacto
        {
            Path home = dir.resolve("disabled-home");
            Path repo = initGitRepo(dir.resolve("disabled-repo"), "main");
            Files.createDirectories(repo.resolve("src/test/java"));
            Files.writeString(repo.resolve("src/test/java/DTest.java"),
                    "class DTest {\n  void t() {\n    assertTrue(true);\n  }\n}\n", StandardCharsets.UTF_8);
            git(repo, "add", ".");
            git(repo, "commit", "-m", "base");
            git(repo, "checkout", "-b", "feat/dis");
            writePrProperties(repo, "rama.base=main\n");
            Files.writeString(repo.resolve("src/test/java/DTest.java"),
                    "class DTest {\n  @Disabled\n  void t() {\n    assertTrue(true);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", ".");
            git(repo, "commit", "-m", "disable test");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            PrepushReport.Check c = assertCheck(rep, "puertas", PrepushReport.Status.MAL, "@Disabled");
            assertEquals("src/test/java/DTest.java:2", c.ubicacion(), "ubicacion exacta de @Disabled");
        }

        // MAL (b): quita 2 assert y añade 1 -> MAL
        {
            Path home = dir.resolve("asserts-home");
            Path repo = initGitRepo(dir.resolve("asserts-repo"), "main");
            Files.createDirectories(repo.resolve("src/test/java"));
            Files.writeString(repo.resolve("src/test/java/BTest.java"),
                    "class BTest {\n  void t() {\n    assertTrue(true);\n    assertFalse(false);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", ".");
            git(repo, "commit", "-m", "base");
            git(repo, "checkout", "-b", "feat/less-asserts");
            writePrProperties(repo, "rama.base=main\n");
            Files.writeString(repo.resolve("src/test/java/BTest.java"),
                    "class BTest {\n  void t() {\n    assertEquals(1, 1);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", ".");
            git(repo, "commit", "-m", "fewer asserts");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.MAL, "");
        }

        // MAL (c): borra un fichero de test -> MAL
        {
            Path home = dir.resolve("del-home");
            Path repo = initGitRepo(dir.resolve("del-repo"), "main");
            Files.createDirectories(repo.resolve("src/test/java"));
            Files.writeString(repo.resolve("src/test/java/GoneTest.java"), "class GoneTest {}\n", StandardCharsets.UTF_8);
            git(repo, "add", ".");
            git(repo, "commit", "-m", "base");
            git(repo, "checkout", "-b", "feat/del");
            writePrProperties(repo, "rama.base=main\n");
            Files.delete(repo.resolve("src/test/java/GoneTest.java"));
            git(repo, "add", "-A");
            git(repo, "commit", "-m", "delete test");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.MAL, "");
        }
    }

    private static void testMarcadores(Path dir) throws Exception {
        // SIN_MEDIR: faltan claves o no existen carpetas
        {
            Path home = dir.resolve("sin-home");
            Path repo = initGitRepo(dir.resolve("sin-repo"), "feat/m");
            writePrProperties(repo, "marcadores.prohibidos=FIXME_DEPLOY\nmarcadores.carpetas=noexiste\n");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "marcadores", PrepushReport.Status.SIN_MEDIR, "");
        }

        // BIEN: carpetas configuradas sin coincidencias
        {
            Path home = dir.resolve("bien-home");
            Path repo = initGitRepo(dir.resolve("bien-repo"), "feat/m");
            Files.createDirectories(repo.resolve("ci"));
            Files.writeString(repo.resolve("ci/pipeline.yml"), "steps:\n  - build\n", StandardCharsets.UTF_8);
            writePrProperties(repo, "marcadores.prohibidos=PLANTILLA_BORRAR\nmarcadores.carpetas=ci,cd\n");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "marcadores", PrepushReport.Status.BIEN, "");
        }

        // MAL: patron prohibido encontrado con fichero:linea
        {
            Path home = dir.resolve("mal-home");
            Path repo = initGitRepo(dir.resolve("mal-repo"), "feat/m");
            Files.createDirectories(repo.resolve("cd"));
            Files.writeString(repo.resolve("cd/deploy.yml"), "env:\n  mode: prod\n  token: PLANTILLA_BORRAR\n",
                    StandardCharsets.UTF_8);
            writePrProperties(repo, "marcadores.prohibidos=PLANTILLA_BORRAR\nmarcadores.carpetas=ci,cd\n");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            PrepushReport.Check c = assertCheck(rep, "marcadores", PrepushReport.Status.MAL, "");
            assertEquals("cd/deploy.yml:3", c.ubicacion(), "ubicacion exacta de marcador prohibido");
        }
    }

    private static void testParent(Path dir) throws Exception {
        // BIEN: comparacion por segmentos numericos: 3.10.2 >= 3.2.0
        {
            Path home = dir.resolve("bien-home");
            Path repo = initGitRepo(dir.resolve("bien-repo"), "feat/p");
            writePrProperties(repo, "pom.parent.artefacto=demo-parent\npom.parent.minimo=3.2.0\n");
            Files.writeString(repo.resolve("pom.xml"), """
                    <project>
                      <parent>
                        <groupId>org.example</groupId>
                        <artifactId>demo-parent</artifactId>
                        <version>3.10.2</version>
                      </parent>
                    </project>
                    """, StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "parent", PrepushReport.Status.BIEN, "3.10.2");
        }

        // MAL: 3.4.0 < 4.0.0 con pom.xml:<linea>
        {
            Path home = dir.resolve("mal-home");
            Path repo = initGitRepo(dir.resolve("mal-repo"), "feat/p");
            writePrProperties(repo, "pom.parent.artefacto=demo-parent\npom.parent.minimo=4.0.0\n");
            Files.writeString(repo.resolve("pom.xml"), """
                    <project>
                      <parent>
                        <groupId>org.example</groupId>
                        <artifactId>demo-parent</artifactId>
                        <version>3.4.0</version>
                      </parent>
                    </project>
                    """, StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            PrepushReport.Check c = assertCheck(rep, "parent", PrepushReport.Status.MAL, "3.4.0");
            assertEquals("pom.xml:5", c.ubicacion(), "ubicacion de version del parent en pom.xml");
        }

        // SIN_MEDIR: parent con otro artifactId
        {
            Path home = dir.resolve("otro-home");
            Path repo = initGitRepo(dir.resolve("otro-repo"), "feat/p");
            writePrProperties(repo, "pom.parent.artefacto=demo-parent\npom.parent.minimo=4.0.0\n");
            Files.writeString(repo.resolve("pom.xml"), """
                    <project>
                      <parent>
                        <groupId>org.example</groupId>
                        <artifactId>otro-parent</artifactId>
                        <version>1.0.0</version>
                      </parent>
                    </project>
                    """, StandardCharsets.UTF_8);
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "parent", PrepushReport.Status.SIN_MEDIR, "");
        }
    }

    private static void testTituloCuerpoSinPropertiesYCli(Path dir, Path ideClasses) throws Exception {
        // Sin .idefalso/pr.properties: no lanza excepcion; todas las que requieren clave salen SIN_MEDIR
        {
            Path home = dir.resolve("no-props-home");
            Path repo = initGitRepo(dir.resolve("no-props-repo"), "feat/no-props");
            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertEquals(8, rep.checks().size(), "debe haber 8 checks");
            for (String id : List.of("veredicto", "rama", "tests", "cobertura", "puertas", "marcadores", "parent", "titulo")) {
                // La rama siempre se mide: las protegidas de siempre cuentan aunque no haya pr.properties
                assertCheck(rep, id, id.equals("rama") ? PrepushReport.Status.BIEN : PrepushReport.Status.SIN_MEDIR, "");
            }
        }

        // Titulo BIEN (por defecto combina marca + asunto del primer commit), MAL (--titulo "Sin marca"),
        // cuerpo propuesto con ficheros cambiados, Surefire y cobertura, CLI exit codes 0/1/2 y --json
        Path home = dir.resolve("cli-home");
        Path repo = initGitRepo(dir.resolve("cli-repo"), "main");
        Files.writeString(repo.resolve("pom.xml"), """
                <project>
                  <parent>
                    <groupId>org.example</groupId>
                    <artifactId>demo-parent</artifactId>
                    <version>4.1.0</version>
                  </parent>
                </project>
                """, StandardCharsets.UTF_8);
        git(repo, "add", "pom.xml");
        git(repo, "commit", "-m", "base");

        git(repo, "checkout", "-b", "feat/mi-cambio");
        Files.createDirectories(repo.resolve("src/main/java"));
        Files.writeString(repo.resolve("src/main/java/Svc.java"), "class Svc {}\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("ci"));
        Files.writeString(repo.resolve("ci/build.yml"), "run: test\n", StandardCharsets.UTF_8);
        writePrProperties(repo, """
                rama.base=main
                ramas.protegidas=main,master
                titulo.marca=[scan]
                cobertura.minima.lineas=60
                cobertura.minima.ramas=50
                marcadores.prohibidos=FORBIDDEN_TOKEN
                marcadores.carpetas=ci
                pom.parent.artefacto=demo-parent
                pom.parent.minimo=4.0.0
                """);
        git(repo, "add", ".");
        git(repo, "commit", "-m", "Primer asunto de la rama");

        // Generar informes surefire y jacoco (no trackeados -> los ponemos en .gitignore para arbol limpio)
        Files.writeString(repo.resolve(".gitignore"), "target/\n", StandardCharsets.UTF_8);
        git(repo, "add", ".gitignore");
        git(repo, "commit", "-m", "Segundo commit");

        Path sr = repo.resolve("target/surefire-reports");
        Files.createDirectories(sr);
        Files.writeString(sr.resolve("TEST-SvcTest.xml"),
                "<testsuite name=\"SvcTest\" tests=\"5\" failures=\"0\" errors=\"0\" skipped=\"1\">"
                        + "<testcase classname=\"SvcTest\" name=\"t1\"/>"
                        + "<testcase classname=\"SvcTest\" name=\"t2\"/>"
                        + "<testcase classname=\"SvcTest\" name=\"t3\"/>"
                        + "<testcase classname=\"SvcTest\" name=\"t4\"/>"
                        + "<testcase classname=\"SvcTest\" name=\"t5\"><skipped/></testcase>"
                        + "</testsuite>\n",
                StandardCharsets.UTF_8);
        writeJacocoCsv(repo.resolve("target/site/jacoco/jacoco.csv"), 20, 80, 10, 30);

        RepoConfig rc = registerRepo(home, "demo", repo);
        PrepushReport rep = evaluate(home, rc, "");
        assertCheck(rep, "titulo", PrepushReport.Status.BIEN, "");
        assertContains(rep.tituloPropuesto(), "[scan]", "titulo propuesto debe llevar la marca");
        assertContains(rep.tituloPropuesto(), "Primer asunto de la rama", "titulo propuesto debe llevar asunto del primer commit");
        assertContains(rep.cuerpoPropuesto(), "src/main/java/Svc.java", "cuerpo debe incluir ficheros cambiados");
        assertContains(rep.cuerpoPropuesto(), "5", "cuerpo debe incluir total de tests Surefire");
        assertContains(rep.cuerpoPropuesto(), "80", "cuerpo debe incluir cobertura");

        // CLI exit 0 (sin MAL, aunque veredicto sea SIN_MEDIR)
        CliOut ok = runPrepushCli(home, "demo");
        assertEquals(0, ok.code(), "CLI debe salir con 0 sin ningun MAL");
        assertContains(ok.out(), "titulo", "salida CLI debe listar titulo");

        // CLI --json
        CliOut jsonOut = runPrepushCli(home, "demo", "--json");
        assertEquals(0, jsonOut.code(), "CLI --json debe salir con 0");
        assertContains(jsonOut.out(), "\"checks\"", "JSON debe incluir checks");
        assertContains(jsonOut.out(), "\"tituloPropuesto\"", "JSON debe incluir tituloPropuesto");
        assertContains(jsonOut.out(), "\"cuerpoPropuesto\"", "JSON debe incluir cuerpoPropuesto");

        // CLI --titulo "Sin marca" -> MAL y exit 1
        CliOut badTitle = runPrepushCli(home, "demo", "--titulo", "Sin marca");
        assertEquals(1, badTitle.code(), "CLI debe salir con 1 cuando hay MAL");
        assertContains(badTitle.out(), "MAL", "CLI debe mostrar MAL");

        // CLI exit 2 por uso incorrecto
        assertEquals(2, runPrepushCli(home).code(), "falta <repo> -> exit 2");
        assertEquals(2, runPrepushCli(home, "demo", "--desconocida").code(), "opcion desconocida -> exit 2");
        assertEquals(2, runPrepushCli(home, "demo", "--titulo").code(), "falta valor tras --titulo -> exit 2");
        assertEquals(2, runPrepushCli(home, "no-existe-repo").code(), "repo inexistente -> exit 2");
    }

    /**
     * R6-1: con el HEAD suelto no hay rama: la comprobacion «rama» es MAL y dice lo mismo que el push (sin rama), y
     * `ide prepush` sale con 1. R6-3: el arbol sucio no tapa la rama protegida (ni el HEAD suelto): el detalle dice las dos cosas.
     */
    private static void testR6RamaSueltaYArbolSucio(Path dir) throws Exception {
        // R6-1: HEAD suelto con el arbol limpio
        Path home = dir.resolve("suelta-home");
        Path repo = initGitRepo(dir.resolve("suelta-repo"), "feat/suelta");
        RepoConfig rc = registerRepo(home, "demo", repo);
        git(repo, "checkout", "--detach");
        String hash = GitClient.headSha(repo);
        String frasePush = new PrDeliveryService(AppConfig.load(home)).push(rc, hash, "", true).salida();
        assertContains(frasePush, "HEAD suelto", "de partida, el push dice «sin rama»");
        PrepushReport.Check suelta = assertCheck(evaluate(home, rc, ""), "rama", PrepushReport.Status.MAL, frasePush);
        assertNotContains(suelta.detalle(), "detached@", "no dice que la rama «detached@...» esta bien");
        CliOut cli = runPrepushCli(home, "demo");
        assertEquals(1, cli.code(), "ide prepush con HEAD suelto sale con 1: " + cli.out() + cli.err());
        assertContains(cli.out(), "MAL", "ide prepush dice MAL");
        assertContains(cli.out(), frasePush, "ide prepush dice la frase del push");
        assertNotContains(cli.out(), "BIEN rama", "ide prepush no dice BIEN en la rama");

        // R6-1 + R6-3: HEAD suelto con el arbol sucio: las dos cosas
        Files.writeString(repo.resolve("sucio.txt"), "sin commit\n", StandardCharsets.UTF_8);
        PrepushReport.Check sueltaSucia = assertCheck(evaluate(home, rc, ""), "rama", PrepushReport.Status.MAL, "árbol sucio");
        assertContains(sueltaSucia.detalle(), frasePush, "HEAD suelto y sucio: tambien dice sin rama");
        assertEquals("sucio.txt", sueltaSucia.ubicacion(), "la ubicacion sigue siendo el primer fichero sucio");

        // R6-3: arbol sucio en una rama protegida
        for (String rama : List.of("main", "master", "develop")) {
            Path homeP = dir.resolve("prot-" + rama + "-home");
            Path repoP = initGitRepo(dir.resolve("prot-" + rama + "-repo"), rama);
            Files.writeString(repoP.resolve("sucio.txt"), "sin commit\n", StandardCharsets.UTF_8);
            RepoConfig rcP = registerRepo(homeP, "demo", repoP);
            PrepushReport.Check c = assertCheck(evaluate(homeP, rcP, ""), "rama", PrepushReport.Status.MAL, "árbol sucio");
            assertContains(c.detalle(), "rama protegida: " + rama, rama + ": con el arbol sucio tambien dice que esta protegida");
            assertEquals("sucio.txt", c.ubicacion(), rama + ": la ubicacion es el primer fichero sucio");
            CliOut cliP = runPrepushCli(homeP, "demo");
            assertContains(cliP.out(), "rama protegida: " + rama, rama + ": ide prepush dice las dos cosas");
            assertContains(cliP.out(), "árbol sucio", rama + ": ide prepush dice las dos cosas (sucio)");
        }

        // Sin regresion: sucio en una rama de trabajo solo dice sucio; protegida y limpia solo dice protegida
        Path homeS = dir.resolve("sucio-trabajo-home");
        Path repoS = initGitRepo(dir.resolve("sucio-trabajo-repo"), "feat/trabajo");
        Files.writeString(repoS.resolve("sucio.txt"), "sin commit\n", StandardCharsets.UTF_8);
        PrepushReport.Check soloSucio = assertCheck(
                evaluate(homeS, registerRepo(homeS, "demo", repoS), ""), "rama", PrepushReport.Status.MAL, "árbol sucio");
        assertNotContains(soloSucio.detalle(), "protegida", "sucio en una rama de trabajo: solo dice sucio");
        assertNotContains(soloSucio.detalle(), "HEAD suelto", "sucio en una rama de trabajo: solo dice sucio");
        Path homeL = dir.resolve("limpia-prot-home");
        Path repoL = initGitRepo(dir.resolve("limpia-prot-repo"), "main");
        PrepushReport.Check soloProt = assertCheck(
                evaluate(homeL, registerRepo(homeL, "demo", repoL), ""), "rama", PrepushReport.Status.MAL, "rama protegida: main");
        assertNotContains(soloProt.detalle(), "sucio", "protegida y limpia: solo dice protegida");
    }

    /**
     * D1 (R6-5): la rama base se resuelve con la rama actual leida entera (v1), no abreviada: con la etiqueta v1,
     * {@code git symbolic-ref --short} da «heads/v1», no se halla {@code branch.heads/v1.remote} y la base cae a origin/main.
     * Dos remotos; la rama v1 sigue a upstream: la base es upstream/main, el titulo propuesto es el de su commit y el
     * envio cuenta solo ese commit, con y sin la etiqueta.
     */
    private static void testR7BaseConRamaIgualQueUnaEtiqueta(Path dir) throws Exception {
        Path home = dir.resolve("home");
        Path origin = dir.resolve("origin.git");
        Path upstream = dir.resolve("upstream.git");
        Files.createDirectories(origin);
        Files.createDirectories(upstream);
        git(origin, "init", "--bare", "-b", "main");
        git(upstream, "init", "--bare", "-b", "main");
        Path repo = initGitRepo(dir.resolve("repo"), "main");
        git(repo, "remote", "add", "origin", origin.toString());
        git(repo, "remote", "add", "upstream", upstream.toString());
        git(repo, "push", "-q", "origin", "main");
        Files.writeString(repo.resolve("upstream.txt"), "u\n", StandardCharsets.UTF_8);
        git(repo, "add", "upstream.txt");
        git(repo, "commit", "-m", "upstream: extra");
        git(repo, "push", "-q", "upstream", "main");
        git(repo, "fetch", "-q", "--all");
        git(repo, "switch", "-c", "v1");
        git(repo, "config", "branch.v1.remote", "upstream");
        git(repo, "config", "branch.v1.merge", "refs/heads/v1");
        Files.writeString(repo.resolve("mio.txt"), "m\n", StandardCharsets.UTF_8);
        git(repo, "add", "mio.txt");
        git(repo, "commit", "-m", "feat: mi cambio");
        writePrProperties(repo, "rama.base=main\n");
        Files.writeString(repo.resolve(".git/info/exclude"), ".idefalso/\n", StandardCharsets.UTF_8);
        RepoConfig rc = registerRepo(home, "demo", repo);
        PrDeliveryService svc = new PrDeliveryService(AppConfig.load(home));

        for (boolean conEtiqueta : new boolean[] {false, true}) {
            if (conEtiqueta) {
                git(repo, "tag", "v1", "main~1");
            }
            String caso = conEtiqueta ? "con la etiqueta v1" : "sin la etiqueta v1";
            assertEquals("upstream/main", GitClient.resolveBaseRef(repo, "main"),
                    "la base sigue al remoto de la rama v1 " + caso);
            PrDeliveryService.EnvPreview envio = svc.preview(rc);
            assertEquals("v1", envio.branch(), "la rama se lee como v1 " + caso);
            assertEquals("upstream/main", envio.commitsFrente(), "el envio se cuenta frente a upstream/main " + caso);
            assertEquals(1, envio.commits().size(), "el envio solo cuenta el commit de la rama " + caso + ": " + envio.commits());
            assertContains(envio.tituloPropuesto(), "feat: mi cambio", "el titulo propuesto es el de su commit " + caso);
            assertNotContains(envio.tituloPropuesto(), "upstream: extra", "el titulo no es el commit del remoto " + caso);
        }
    }

    private record CliOut(int code, String out, String err) {}

    private static CliOut runPrepushCli(Path home, String... args) throws Exception {
        AppConfig cfg = AppConfig.load(home);
        RepoStore rs = new RepoStore(cfg);
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        List<String> full = new ArrayList<>();
        full.add("prepush");
        full.addAll(List.of(args));
        int code = PrepushCommand.handle(
                full.toArray(String[]::new),
                cfg,
                rs,
                new PrintStream(outBuf, true, StandardCharsets.UTF_8),
                new PrintStream(errBuf, true, StandardCharsets.UTF_8));
        return new CliOut(code, outBuf.toString(StandardCharsets.UTF_8), errBuf.toString(StandardCharsets.UTF_8));
    }

    private static PrepushReport evaluate(Path home, RepoConfig rc, String tituloOverride)
            throws IOException, InterruptedException {
        AppConfig cfg = AppConfig.load(home);
        return new PrepushService(cfg).evaluate(rc, tituloOverride);
    }

    private static PrepushReport.Check assertCheck(
            PrepushReport rep, String id, PrepushReport.Status expectedStatus, String detailNeedle) {
        PrepushReport.Check found = rep.checks().stream()
                .filter(c -> id.equals(c.id()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Falta check '" + id + "'"));
        assertEquals(expectedStatus, found.estado(), "estado de check '" + id + "' (" + found.detalle() + ")");
        if (detailNeedle != null && !detailNeedle.isEmpty()) {
            assertContains(found.detalle(), detailNeedle, "detalle de check '" + id + "'");
        }
        return found;
    }

    private static RepoConfig registerRepo(Path home, String id, Path repoPath) throws IOException {
        AppConfig cfg = AppConfig.load(home);
        cfg.ensureInitialized();
        RepoStore rs = new RepoStore(cfg);
        return rs.addWithDetection(id, repoPath, "").repo();
    }

    private static Path initGitRepo(Path repoDir, String branch) throws Exception {
        Files.createDirectories(repoDir);
        git(repoDir, "init", "-b", branch);
        git(repoDir, "config", "user.name", "Test");
        git(repoDir, "config", "user.email", "test@local");
        git(repoDir, "config", "commit.gpgsign", "false");
        Files.writeString(repoDir.resolve("README.md"), "init\n", StandardCharsets.UTF_8);
        git(repoDir, "add", "README.md");
        git(repoDir, "commit", "-m", "initial commit");
        return repoDir;
    }

    private static void writePrProperties(Path repo, String content) throws IOException {
        Path p = repo.resolve(".idefalso/pr.properties");
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    private static void writeJacocoCsv(Path csv, int lineMissed, int lineCovered, int branchMissed, int branchCovered)
            throws IOException {
        Files.createDirectories(csv.getParent());
        String content = "GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,"
                + "LINE_MISSED,LINE_COVERED,COMPLEXITY_MISSED,COMPLEXITY_COVERED,METHOD_MISSED,METHOD_COVERED\n"
                + "g,p,C,0,10," + branchMissed + "," + branchCovered + "," + lineMissed + "," + lineCovered + ",0,1,0,1\n";
        Files.writeString(csv, content, StandardCharsets.UTF_8);
    }

    private static String computeDeltaHash(AppConfig cfg, FotoStore fs, RepoConfig rc)
            throws IOException, InterruptedException {
        ide.VeredictoService vs = new ide.VeredictoService(cfg, fs, new ide.TaskRunner(cfg, new ide.TaskRegistry(cfg)));
        return vs.summarize(rc).deltaHash();
    }

    private static void writeVeredictoProperties(
            Path fotoDir,
            String status,
            boolean passed,
            String summary,
            int executed,
            int skipped,
            int failed,
            String deltaHash,
            List<String[]> failures) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("status=").append(status).append('\n');
        sb.append("passed=").append(passed).append('\n');
        sb.append("summary=").append(summary).append('\n');
        sb.append("executedTests=").append(executed).append('\n');
        sb.append("skippedTests=").append(skipped).append('\n');
        sb.append("failedTests=").append(failed).append('\n');
        sb.append("affectedTests=\n");
        sb.append("firstCompileError=\n");
        sb.append("deltaHash=").append(deltaHash).append('\n');
        sb.append("updatedAt=").append(Instant.now()).append('\n');
        sb.append("failures.count=").append(failures.size()).append('\n');
        for (int i = 0; i < failures.size(); i++) {
            String[] f = failures.get(i);
            sb.append("failure.").append(i).append(".className=").append(f[0]).append('\n');
            sb.append("failure.").append(i).append(".testName=").append(f[1]).append('\n');
            sb.append("failure.").append(i).append(".message=").append(f[2]).append('\n');
            sb.append("failure.").append(i).append(".file=").append(f[3]).append('\n');
            sb.append("failure.").append(i).append(".line=").append(f[4]).append('\n');
        }
        sb.append("warnings.count=0\n");
        Files.writeString(fotoDir.resolve("veredicto.properties"), sb.toString(), StandardCharsets.UTF_8);
    }

    private static void testN1Renames(Path dir) throws Exception {
        // N1a: test con @Disabled y assertTrue preexistentes movido a otro paquete SIN cambiar nombre de clase -> BIEN
        {
            Path home = dir.resolve("same-class-home");
            Path repo = initGitRepo(dir.resolve("same-class-repo"), "main");
            Path oldFile = repo.resolve("src/test/java/pkg1/KeepNameTest.java");
            Files.createDirectories(oldFile.getParent());
            String content = "package pkg1;\nclass KeepNameTest {\n  @Disabled\n  void oldSkip() {\n    assertTrue(true);\n  }\n  void active() {\n    assertEquals(1, 1);\n  }\n}\n";
            Files.writeString(oldFile, content, StandardCharsets.UTF_8);
            git(repo, "add", "src/test/java/pkg1/KeepNameTest.java");
            git(repo, "commit", "-m", "base");

            git(repo, "checkout", "-b", "feat/move-same");
            writePrProperties(repo, "rama.base=main\n");
            Path newFile = repo.resolve("src/test/java/pkg2/KeepNameTest.java");
            Files.createDirectories(newFile.getParent());
            Files.writeString(newFile, content.replace("package pkg1;", "package pkg2;"), StandardCharsets.UTF_8);
            Files.delete(oldFile);
            git(repo, "add", "src/test/java/pkg1/KeepNameTest.java", "src/test/java/pkg2/KeepNameTest.java", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "move test same class");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.BIEN, "");
        }

        // N1b: test movido/renombrado CON cambio de nombre de clase y paquete -> BIEN
        {
            Path home = dir.resolve("renamed-class-home");
            Path repo = initGitRepo(dir.resolve("renamed-class-repo"), "main");
            Path oldFile = repo.resolve("src/test/java/pkg1/OldAlphaTest.java");
            Files.createDirectories(oldFile.getParent());
            String oldContent = "package pkg1;\nclass OldAlphaTest {\n  @Disabled\n  void skip1() {\n    assertTrue(true);\n  }\n  void t2() {\n    assertEquals(2, 2);\n  }\n  void t3() {\n    assertNotNull(\"ok\");\n  }\n}\n";
            Files.writeString(oldFile, oldContent, StandardCharsets.UTF_8);
            git(repo, "add", "src/test/java/pkg1/OldAlphaTest.java");
            git(repo, "commit", "-m", "base");

            git(repo, "checkout", "-b", "feat/move-renamed");
            writePrProperties(repo, "rama.base=main\n");
            Path newFile = repo.resolve("src/test/java/pkg2/MovedBetaTest.java");
            Files.createDirectories(newFile.getParent());
            String newContent = oldContent.replace("package pkg1;", "package pkg2;").replace("OldAlphaTest", "MovedBetaTest");
            Files.writeString(newFile, newContent, StandardCharsets.UTF_8);
            Files.delete(oldFile);
            git(repo, "add", "src/test/java/pkg1/OldAlphaTest.java", "src/test/java/pkg2/MovedBetaTest.java", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "move and rename test");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.BIEN, "");
        }

        // N1c: test renombrado que ademas añade un @Disabled nuevo -> MAL
        {
            Path home = dir.resolve("renamed-plus-disabled-home");
            Path repo = initGitRepo(dir.resolve("renamed-plus-disabled-repo"), "main");
            Path oldFile = repo.resolve("src/test/java/pkg1/OneTest.java");
            Files.createDirectories(oldFile.getParent());
            String oldContent = "package pkg1;\nclass OneTest {\n  void a() {\n    assertTrue(true);\n  }\n  void b() {\n    assertEquals(1, 1);\n  }\n  void c() {\n    assertNotNull(\"x\");\n  }\n}\n";
            Files.writeString(oldFile, oldContent, StandardCharsets.UTF_8);
            git(repo, "add", "src/test/java/pkg1/OneTest.java");
            git(repo, "commit", "-m", "base");

            git(repo, "checkout", "-b", "feat/rename-disable");
            writePrProperties(repo, "rama.base=main\n");
            Path newFile = repo.resolve("src/test/java/pkg2/TwoTest.java");
            Files.createDirectories(newFile.getParent());
            String newContent = "package pkg2;\nclass TwoTest {\n  @Disabled\n  void a() {\n    assertTrue(true);\n  }\n  void b() {\n    assertEquals(1, 1);\n  }\n  void c() {\n    assertNotNull(\"x\");\n  }\n}\n";
            Files.writeString(newFile, newContent, StandardCharsets.UTF_8);
            Files.delete(oldFile);
            git(repo, "add", "src/test/java/pkg1/OneTest.java", "src/test/java/pkg2/TwoTest.java", ".idefalso/pr.properties");
            git(repo, "commit", "-m", "rename and disable");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.MAL, "@Disabled");
        }
    }

    private static void testN2RemoteBase(Path dir) throws Exception {
        // N2a: solo existe origin/development (sin rama local development) -> BIEN y detalle nombra origin/development
        {
            Path home = dir.resolve("only-remote-home");
            Path bare = dir.resolve("only-remote-bare.git");
            Files.createDirectories(bare);
            git(bare, "init", "--bare", "-b", "development");

            Path seed = initGitRepo(dir.resolve("only-remote-seed"), "development");
            Files.createDirectories(seed.resolve("src/test/java"));
            Files.writeString(seed.resolve("src/test/java/BaseTest.java"),
                    "class BaseTest {\n  void ok() { assertTrue(true); }\n}\n", StandardCharsets.UTF_8);
            git(seed, "add", "src/test/java/BaseTest.java");
            git(seed, "commit", "-m", "base");
            git(seed, "remote", "add", "origin", bare.toString());
            git(seed, "push", "-u", "origin", "development");

            Path clone = dir.resolve("only-remote-clone");
            git(dir, "clone", bare.toString(), clone.toString());
            git(clone, "config", "user.name", "Test");
            git(clone, "config", "user.email", "test@local");
            git(clone, "config", "commit.gpgsign", "false");
            git(clone, "checkout", "-b", "feat/n2a");
            git(clone, "branch", "-D", "development");
            writePrProperties(clone, "rama.base=development\n");
            Files.writeString(clone.resolve("src/test/java/BaseTest.java"),
                    "class BaseTest {\n  void ok() { assertTrue(true); assertEquals(1, 1); }\n}\n",
                    StandardCharsets.UTF_8);
            git(clone, "add", ".idefalso/pr.properties", "src/test/java/BaseTest.java");
            git(clone, "commit", "-m", "add assert");

            RepoConfig rc = registerRepo(home, "demo", clone);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.BIEN, "origin/development");
        }

        // N2b: development local atrasada y otro borro un test en origin/development -> BIEN (usa origin/development)
        {
            Path home = dir.resolve("stale-local-home");
            Path bare = dir.resolve("stale-local-bare.git");
            Files.createDirectories(bare);
            git(bare, "init", "--bare", "-b", "development");

            Path seed = initGitRepo(dir.resolve("stale-local-seed"), "development");
            Files.createDirectories(seed.resolve("src/test/java"));
            Files.writeString(seed.resolve("src/test/java/LegacyTest.java"),
                    "class LegacyTest {\n  void t() { assertTrue(true); }\n}\n", StandardCharsets.UTF_8);
            Files.writeString(seed.resolve("src/test/java/MainTest.java"),
                    "class MainTest {\n  void t() { assertTrue(true); }\n}\n", StandardCharsets.UTF_8);
            git(seed, "add", "src/test/java/LegacyTest.java", "src/test/java/MainTest.java");
            git(seed, "commit", "-m", "base");
            git(seed, "remote", "add", "origin", bare.toString());
            git(seed, "push", "-u", "origin", "development");

            // Clon local: queda con development local en este commit inicial
            Path clone = dir.resolve("stale-local-clone");
            git(dir, "clone", bare.toString(), clone.toString());
            git(clone, "config", "user.name", "Test");
            git(clone, "config", "user.email", "test@local");
            git(clone, "config", "commit.gpgsign", "false");

            // Otro desarrollador borra LegacyTest en origin/development
            Files.delete(seed.resolve("src/test/java/LegacyTest.java"));
            git(seed, "rm", "src/test/java/LegacyTest.java");
            git(seed, "commit", "-m", "otro borra legacy");
            git(seed, "push", "origin", "development");

            // El clon hace fetch (actualiza origin/development, pero local development queda atrasada) y crea rama desde origin/development
            git(clone, "fetch", "origin");
            git(clone, "checkout", "-b", "feat/n2b", "origin/development");
            writePrProperties(clone, "rama.base=development\n");
            Files.writeString(clone.resolve("src/test/java/MainTest.java"),
                    "class MainTest {\n  void t() { assertTrue(true); assertEquals(2, 2); }\n}\n",
                    StandardCharsets.UTF_8);
            git(clone, "add", ".idefalso/pr.properties", "src/test/java/MainTest.java");
            git(clone, "commit", "-m", "feat sobre origin");

            RepoConfig rc = registerRepo(home, "demo", clone);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.BIEN, "origin/development");
        }
    }

    private static void testN3StaleSurefire(Path dir) throws Exception {
        Path home = dir.resolve("stale-surefire-home");
        Path repo = initGitRepo(dir.resolve("stale-surefire-repo"), "feat/n3");
        Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
        Path sr = repo.resolve("target/surefire-reports");
        Files.createDirectories(sr);
        Path xml = sr.resolve("TEST-demo.OneTest.xml");
        Files.writeString(xml,
                "<testsuite name=\"demo.OneTest\" tests=\"3\" failures=\"0\" errors=\"0\" skipped=\"0\">"
                        + "<testcase classname=\"demo.OneTest\" name=\"a\"/>"
                        + "<testcase classname=\"demo.OneTest\" name=\"b\"/>"
                        + "<testcase classname=\"demo.OneTest\" name=\"c\"/>"
                        + "</testsuite>\n",
                StandardCharsets.UTF_8);
        Files.setLastModifiedTime(xml, FileTime.from(Instant.now().minusSeconds(2L * 86400L)));

        Path srcFile = repo.resolve("src/main/java/App.java");
        Files.createDirectories(srcFile.getParent());
        Files.writeString(srcFile, "class App { int x = 1; }\n", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(srcFile, FileTime.from(Instant.now()));

        RepoConfig rc = registerRepo(home, "demo", repo);
        PrepushReport rep = evaluate(home, rc, "");
        assertCheck(rep, "tests", PrepushReport.Status.SIN_MEDIR, "informes viejos");
        String body = rep.cuerpoPropuesto();
        String testsSection = body.substring(body.indexOf("## Tests (Surefire)"));
        assertContains(testsSection, "sin medir", "cuerpo debe decir sin medir para tests viejos");
        assertNotContains(testsSection, "Total:", "cuerpo no debe dar cifra vieja de Total");
    }

    private static void testN4Comments(Path dir) throws Exception {
        // Comentario que nombra @Disabled / @Ignore / assert -> BIEN
        {
            Path home = dir.resolve("comments-ok-home");
            Path repo = initGitRepo(dir.resolve("comments-ok-repo"), "main");
            Path testFile = repo.resolve("src/test/java/CommentTest.java");
            Files.createDirectories(testFile.getParent());
            Files.writeString(testFile,
                    "/**\n * Javadoc inicial.\n */\nclass CommentTest {\n  void t() {\n    assertTrue(true);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", "src/test/java/CommentTest.java");
            git(repo, "commit", "-m", "base");

            git(repo, "checkout", "-b", "feat/n4-ok");
            writePrProperties(repo, "rama.base=main\n");
            Files.writeString(testFile,
                    "/**\n * Javadoc inicial.\n * No usar @Disabled ni assertEquals(1, 2) aqui.\n */\n"
                            + "class CommentTest {\n  // TODO quitar @Disabled de ejemplo\n  /* @Ignore temporal en comentario */\n"
                            + "  void t() {\n    assertTrue(true);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", ".idefalso/pr.properties", "src/test/java/CommentTest.java");
            git(repo, "commit", "-m", "comentarios");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            assertCheck(rep, "puertas", PrepushReport.Status.BIEN, "");
        }

        // Anotacion real @Disabled con comentario en la misma linea -> MAL
        {
            Path home = dir.resolve("real-disabled-home");
            Path repo = initGitRepo(dir.resolve("real-disabled-repo"), "main");
            Path testFile = repo.resolve("src/test/java/RealDisabledTest.java");
            Files.createDirectories(testFile.getParent());
            Files.writeString(testFile,
                    "class RealDisabledTest {\n  void t() {\n    assertTrue(true);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", "src/test/java/RealDisabledTest.java");
            git(repo, "commit", "-m", "base");

            git(repo, "checkout", "-b", "feat/n4-mal");
            writePrProperties(repo, "rama.base=main\n");
            Files.writeString(testFile,
                    "class RealDisabledTest {\n  @Disabled // motivo\n  void t() {\n    assertTrue(true);\n  }\n}\n",
                    StandardCharsets.UTF_8);
            git(repo, "add", ".idefalso/pr.properties", "src/test/java/RealDisabledTest.java");
            git(repo, "commit", "-m", "real disabled");

            RepoConfig rc = registerRepo(home, "demo", repo);
            PrepushReport rep = evaluate(home, rc, "");
            PrepushReport.Check c = assertCheck(rep, "puertas", PrepushReport.Status.MAL, "@Disabled");
            assertEquals("src/test/java/RealDisabledTest.java:2", c.ubicacion(), "ubicacion de @Disabled real");
        }
    }

    private static void testV4NoOwnCommits(Path dir) throws Exception {
        Path home = dir.resolve("v4-home");
        Path repo = initGitRepo(dir.resolve("v4-repo"), "main");
        Files.writeString(repo.resolve("README.md"), "base\n", StandardCharsets.UTF_8);
        writePrProperties(repo, "rama.base=main\ntitulo.marca=[scan]\n");
        git(repo, "add", "README.md", ".idefalso/pr.properties");
        git(repo, "commit", "-m", "base");

        // Rama nueva creada desde main sin commits propios
        git(repo, "checkout", "-b", "feat/sin-commits");

        RepoConfig rc = registerRepo(home, "demo", repo);
        PrepushReport rep = evaluate(home, rc, "");
        assertEquals(false, rep.hasOwnCommits(), "hasOwnCommits debe ser false sin commits propios");
        assertEquals("", rep.tituloPropuesto(), "tituloPropuesto debe ser vacio sin commits propios");
        assertCheck(rep, "titulo", PrepushReport.Status.SIN_MEDIR, "la rama no tiene commits propios");

        CliOut jsonOut = runPrepushCli(home, "demo", "--json");
        assertEquals(0, jsonOut.code(), "CLI --json debe salir con 0 cuando titulo es SIN_MEDIR");
        assertContains(jsonOut.out(), "\"hasOwnCommits\":false", "JSON debe incluir hasOwnCommits:false");
        assertContains(jsonOut.out(), "\"tituloPropuesto\":\"\"", "JSON debe incluir tituloPropuesto vacio");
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
