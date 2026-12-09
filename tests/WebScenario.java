import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

/**
 * Escenario de la vista Entrega (D2): repos reales con remoto bare, un gh falso con escenas y un Excel de Sonar
 * de 1.615 filas, todo en un directorio de trabajo. Sirve para dos cosas:
 * <pre>
 *   fixtures: java -cp TEST_CLASSES:IDE_CLASSES WebScenario WORK IDE_CLASSES --fixtures tests/web/fixtures
 *             llama a los puntos HTTP reales y guarda el JSON que dan los nucleos (los tests de la web lo leen).
 *   vivo:     java -cp TEST_CLASSES:IDE_CLASSES WebScenario WORK IDE_CLASSES
 *             arranca ide serve, escribe WORK/scenario.txt (url, token) y espera a que exista WORK/STOP.
 *             Para cambiar la escena de gh: cp WORK/specs/NOMBRE.spec WORK/gh.spec
 * </pre>
 */
public final class WebScenario {

    private static final String JAVA = ProcessHandle.current().info().command().orElse("java");
    private static final String ANALISIS = "2026-11-20";
    private static final int FILES = 150;
    private static final int ROWS = 1615;

    private record Remote(String id, String body) {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Uso: WebScenario <work> <ideClasses> [--fixtures <dir>]");
        }
        Path work = Path.of(args[0]).toAbsolutePath();
        Path ideClasses = Path.of(args[1]).toAbsolutePath();
        Path fixtures = args.length >= 4 && "--fixtures".equals(args[2]) ? Path.of(args[3]).toAbsolutePath() : null;
        deleteTree(work);
        Files.createDirectories(work);

        Path home = work.resolve("home");
        Path testClasses = Path.of(WebScenario.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        ServerHttpTests.setupFakeAgentHome(home, JAVA, Path.of("FakeAgent.java"), Map.of(
                "gh.command", "\"" + JAVA + "\" -cp \"" + testClasses + "\" FakeGh"));
        writeSpecs(work);
        Path spec = work.resolve("gh.spec");
        Files.copy(work.resolve("specs/sin-pr.spec"), spec, StandardCopyOption.REPLACE_EXISTING);

        Path demo = buildDemo(work);
        Path xlsx = buildSonarXlsx(work);
        Path sinConfig = buildSmall(work, "sinconfig", false, true);
        Path sinCommits = buildSmall(work, "sincommits", true, false);
        Path protegida = buildProtegida(work);
        Path dosRemotos = buildDosRemotos(work);
        Path rechazos = buildRechazos(work);
        for (Object[] r : new Object[][] {
                {"demo", demo}, {"sinconfig", sinConfig}, {"sincommits", sinCommits},
                {"protegida", protegida}, {"dosremotos", dosRemotos}, {"rechazos", rechazos}}) {
            ServerHttpTests.runCli(JAVA, ideClasses, home, work, "repo", "add", (String) r[0], r[1].toString());
        }

        try (ServerHttpTests.ServerHandle srv = ServerHttpTests.startServer(JAVA, ideClasses, home, work,
                Map.of("FAKE_GH_SPEC", spec.toString(), "FAKE_GH_LOG", work.resolve("gh.log").toString()))) {
            if (fixtures != null) {
                Files.createDirectories(fixtures);
                new Collector(srv, work, spec, fixtures, demo, xlsx).run();
                System.out.println("Fixtures escritos en " + fixtures);
                return;
            }
            Files.writeString(work.resolve("scenario.txt"),
                    srv.baseUrl + "\n" + srv.token + "\n" + xlsx + "\n", StandardCharsets.UTF_8);
            System.out.println("LISTO " + srv.baseUrl + "/?token=" + srv.token);
            System.out.flush();
            while (!Files.exists(work.resolve("STOP"))) {
                Thread.sleep(500);
            }
        }
    }

    // ---------------------------------------------------------------- repos

    private static Path buildDemo(Path work) throws Exception {
        Path repo = initRepo(work.resolve("repos/demo"), "main");
        Path bare = initBare(work.resolve("remotes/demo-origin.git"));
        write(repo, ".gitignore", "target/\n");
        write(repo, "README.md", "# demo\n");
        write(repo, "pom.xml", pom("3.5.2"));
        write(repo, ".idefalso/pr.properties", String.join("\n",
                "rama.base=main",
                "ramas.protegidas=main,master,development",
                "titulo.marca=[sec]",
                "cobertura.minima.lineas=65",
                "cobertura.minima.ramas=65",
                "marcadores.prohibidos=FIXME_DEPLOY",
                "marcadores.carpetas=ci",
                "pom.parent.artefacto=spring-boot-starter-parent",
                "pom.parent.minimo=3.5.0", ""));
        write(repo, "ci/deploy.yml", "name: deploy\non: push\n# FIXME_DEPLOY quitar antes de subir\njobs: {}\n");
        write(repo, "ci/old.sh", "#!/bin/sh\necho viejo\n");
        write(repo, "src/test/java/demo/RetryTest.java",
                "package demo;\npublic class RetryTest {\n  @Test void reintenta() {\n    assertEquals(1, 1);\n  }\n}\n");
        for (int i = 0; i < FILES; i++) {
            write(repo, javaPath(i), javaBody(i, "value", 60));
        }
        commit(repo, "2026-11-01T10:00:00", "chore: base del repositorio");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-q", "-u", "origin", "main");

        git(repo, "checkout", "-q", "-b", "feat/retry-invoice");
        for (int i = 0; i < 40; i++) {                       // ya arreglados: el token del mensaje ya no esta
            write(repo, javaPath(i * 3 + 1), javaBody(i * 3 + 1, "renamed", 60));
        }
        for (int i : new int[] {5, 8}) {                     // borrados: "el fichero no esta"
            Files.delete(repo.resolve(javaPath(i)));
        }
        for (int i : new int[] {2, 4, 7}) {                  // acortados: "la linea N no existe"
            write(repo, javaPath(i), javaBody(i, "value", 16));
        }
        write(repo, "src/test/java/demo/RetryTest.java",
                "package demo;\npublic class RetryTest {\n  @Disabled @Test void reintenta() {\n    assertEquals(1, 1);\n  }\n}\n");
        commit(repo, null, "feat: reintento de facturas");

        // arbol sucio: dos modificados, uno borrado y uno sin seguimiento
        write(repo, "README.md", "# demo\nNotas del reintento.\n");
        write(repo, javaPath(0), javaBody(0, "value", 60) + "// toque local\n");
        Files.delete(repo.resolve("ci/old.sh"));
        write(repo, "NOTAS.md", "pendiente\n");

        // informes de tests y cobertura (despues de tocar src, para que no salgan viejos)
        write(repo, "target/surefire-reports/TEST-demo.RetryTest.xml",
                "<testsuite name=\"demo.RetryTest\" tests=\"3\" failures=\"0\" errors=\"0\" skipped=\"0\">\n"
                        + "<testcase classname=\"demo.RetryTest\" name=\"a\" time=\"0.01\"/>\n"
                        + "<testcase classname=\"demo.RetryTest\" name=\"b\" time=\"0.01\"/>\n"
                        + "<testcase classname=\"demo.RetryTest\" name=\"c\" time=\"0.01\"/>\n</testsuite>\n");
        write(repo, "target/site/jacoco/jacoco.csv",
                "GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,LINE_MISSED,LINE_COVERED\n"
                        + "demo,demo,Svc,10,90,30,70,26,74\n");
        return repo;
    }

    private static Path buildSmall(Path work, String name, boolean withConfig, boolean ownCommit) throws Exception {
        Path repo = initRepo(work.resolve("repos/" + name), "main");
        write(repo, "README.md", "# " + name + "\n");
        if (withConfig) {
            write(repo, ".idefalso/pr.properties", "rama.base=main\nramas.protegidas=main\ntitulo.marca=[sec]\n");
        }
        commit(repo, "2026-11-01T10:00:00", "base");
        git(repo, "checkout", "-q", "-b", "feat/" + name);
        if (ownCommit) {
            write(repo, "src/A.java", "class A {}\n");
            commit(repo, null, "feat: algo propio");
        }
        return repo;
    }

    private static Path buildProtegida(Path work) throws Exception {
        Path repo = initRepo(work.resolve("repos/protegida"), "main");
        write(repo, ".idefalso/pr.properties", "rama.base=development\nramas.protegidas=main,master\n");
        write(repo, "README.md", "# protegida\n");
        commit(repo, "2026-11-01T10:00:00", "base");
        git(repo, "remote", "add", "origin", initBare(work.resolve("remotes/protegida.git")).toString());
        git(repo, "push", "-q", "-u", "origin", "main");
        write(repo, "cambio.txt", "x\n");
        commit(repo, null, "cambio en main");
        return repo;
    }

    private static Path buildDosRemotos(Path work) throws Exception {
        Path repo = initRepo(work.resolve("repos/dosremotos"), "main");
        write(repo, ".idefalso/pr.properties", "rama.base=main\nramas.protegidas=main\n");
        write(repo, "README.md", "# dos remotos\n");
        commit(repo, "2026-11-01T10:00:00", "base");
        git(repo, "remote", "add", "origin", initBare(work.resolve("remotes/dos-origin.git")).toString());
        git(repo, "remote", "add", "upstream", initBare(work.resolve("remotes/dos-upstream.git")).toString());
        git(repo, "checkout", "-q", "-b", "feat/dos");
        write(repo, "dos.txt", "x\n");
        commit(repo, null, "feat: dos remotos");
        return repo;
    }

    private static Path buildRechazos(Path work) throws Exception {
        Path repo = initRepo(work.resolve("repos/rechazos"), "main");
        write(repo, ".idefalso/pr.properties", "rama.base=main\nramas.protegidas=main\n");
        write(repo, "README.md", "# rechazos\n");
        commit(repo, "2026-11-01T10:00:00", "base");
        for (Remote r : List.of(
                new Remote("cred", "echo \"remote: Authentication failed for repo\" >&2"),
                new Remote("rechazo", "echo \"remote: rechazado por el servidor de prueba\" >&2"))) {
            Path bare = initBare(work.resolve("remotes/" + r.id() + ".git"));
            Path hook = bare.resolve("hooks/pre-receive");
            Files.createDirectories(hook.getParent());
            Files.writeString(hook, "#!/bin/sh\n" + r.body() + "\nexit 1\n", StandardCharsets.UTF_8);
            hook.toFile().setExecutable(true);
            git(bare, "config", "core.hooksPath", hook.getParent().toString());   // el hooksPath global tapa el hook
            git(repo, "remote", "add", r.id(), bare.toString());
        }
        git(repo, "checkout", "-q", "-b", "feat/rechazos");
        write(repo, "r.txt", "x\n");
        commit(repo, null, "feat: rechazos");
        return repo;
    }

    // ---------------------------------------------------------------- sonar

    private static Path buildSonarXlsx(Path work) throws Exception {
        String[] templates = {
                "Remove this unused private field 'value%d'.", "Rename this field 'value%d' to match the regular expression.",
                "Remove this unused import 'value%d'.", "Make 'value%d' final.", "Replace this use of 'value%d' with a logger.",
                "Refactor 'value%d' to reduce its Cognitive Complexity from %d to the 15 allowed.",
                "Define a constant instead of duplicating 'value%d' 3 times.", "Make 'value%d' private.",
                "Use try-with-resources for 'value%d'.", "Remove the unused local variable 'value%d'.",
                "Fix the SQL injection risk on 'value%d'.", "Do not hard-code the credential in 'value%d'.",
                "Close this 'value%d' stream.", "Handle the exception thrown by 'value%d'.",
                "Add a private constructor to hide 'value%d'.", "Rename the method 'value%d'.",
                "Replace this generic 'value%d' with a diamond.", "Use isEmpty() on 'value%d'.",
                "Merge this 'value%d' if statement with the enclosing one.", "Remove this redundant 'value%d' cast.",
                "Return an empty collection instead of 'value%d'.", "Use a StringBuilder for 'value%d'.",
                "Reduce the number of 'value%d' parameters from %d to 7.", "Extract 'value%d' into a method.",
                "Make sure 'value%d' is not exposed.", "Move 'value%d' to the top of the class.",
                "Use the primitive type for 'value%d'.", "Remove this 'value%d' from the loop.",
                "Add a nested comment explaining why this method is empty.", "Complete the TODO comment.",
                "Remove this commented out code.", "Add at least one assertion to this test case.",
                "Document this public class.", "Document this method.", "Use a more specific exception.",
                "Remove this useless assignment.", "Replace the synchronized class with a modern one.",
                "Merge this catch block.", "Fix the indentation of this block.", "Remove the extra semicolon."};
        String[] gravedades = {"BLOCKER", "CRITICAL", "MAJOR", "MAJOR", "MAJOR", "MAJOR"};   // todas pasan el filtro por defecto
        String[] tipos = {"BUG", "VULNERABILITY", "CODE_SMELL", "CODE_SMELL", "CODE_SMELL", "CODE_SMELL"};
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"));
        Random rnd = new Random(42);
        for (int r = 0; r < ROWS; r++) {
            int fam = r % templates.length;
            int file = (int) (FILES * Math.pow(rnd.nextDouble(), 2));
            int line = 1 + rnd.nextInt(60);
            String msg = templates[fam].formatted(line, 15 + line % 9);
            String lineCell = r == 777 ? "entre 3 y 5" : line + "L";
            rows.add(List.of(gravedades[fam % gravedades.length], msg, "Java", tipos[fam % tipos.length],
                    "Svc" + file + ".java", javaPath(file), lineCell, ""));
        }
        List<List<String>> byRule = new ArrayList<>();
        byRule.add(List.of("Rule name", "Count"));
        for (int i = 0; i < 12; i++) {
            byRule.add(List.of("java:S" + (1100 + i * 7), String.valueOf(ROWS / 12)));
        }
        Path out = work.resolve("sonar-1615.xlsx");
        Pr3SonarTests.writeRealShapeXlsx(out, ANALISIS, byRule, rows, false);
        return out;
    }

    private static String javaPath(int i) {
        return "src/main/java/demo/p" + (i % 12) + "/Svc" + i + ".java";
    }

    private static String javaBody(int i, String prefix, int lines) {
        StringBuilder sb = new StringBuilder("package demo.p" + (i % 12) + ";\n");
        for (int l = 2; l <= lines; l++) {
            sb.append("    private int ").append(prefix).append(l).append(" = ").append(l).append(";\n");
        }
        return sb.toString();
    }

    private static String pom(String parentVersion) {
        return "<project>\n  <parent>\n    <groupId>org.springframework.boot</groupId>\n"
                + "    <artifactId>spring-boot-starter-parent</artifactId>\n"
                + "    <version>" + parentVersion + "</version>\n  </parent>\n</project>\n";
    }

    // ---------------------------------------------------------------- gh falso

    private static void writeSpecs(Path work) throws IOException {
        Path dir = work.resolve("specs");
        Files.createDirectories(dir);
        String pr44 = "pr.view.exit=0\npr.view.stdout={\"number\":44,\"title\":\"[sec] feat: reintento de facturas\","
                + "\"url\":\"https://example.invalid/pr/44\",\"isDraft\":true,\"baseRefName\":\"main\",\"state\":\"OPEN\"}\n";
        Files.writeString(dir.resolve("sin-pr.spec"),
                "pr.view.exit=1\npr.view.stderr=no pull requests found for branch\n"
                        + "pr.create.exit=0\npr.create.stdout=https://example.invalid/pr/88\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("crear-falla.spec"),
                "pr.view.exit=1\npr.view.stderr=no pull requests found for branch\n"
                        + "pr.create.exit=1\npr.create.stderr=GraphQL: no tienes permiso para crear PRs aqui\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("verde.spec"), pr44 + "pr.checks.exit=0\npr.checks.stdout=["
                + check("ci-build", "pass") + "," + check("quality-gate", "pass") + "," + check("lint", "pass") + "]\n",
                StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("sin-checks.spec"), pr44 + "pr.checks.exit=1\npr.checks.stderr=no checks reported on the 'feat/x' branch\n",
                StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("pendientes.spec"), pr44 + "pr.checks.exit=8\npr.checks.stdout=["
                + check("ci-build", "pass") + "," + check("sec-scan", "pending") + "," + check("deploy-preview", "pending") + ","
                + check("lint", "pass") + "," + check("e2e", "skipping") + "]\n", StandardCharsets.UTF_8);
        StringBuilder many = new StringBuilder("[");
        for (int i = 1; i <= 19; i++) {
            many.append(check("pass-" + i, "pass")).append(',');
        }
        for (int i = 1; i <= 6; i++) {
            many.append(check("skip-" + i, "skipping")).append(',');
        }
        many.append("{\"name\":\"ci-build-fail\",\"state\":\"COMPLETED\",\"bucket\":\"fail\",\"workflow\":\"CI\","
                + "\"link\":\"https://example.invalid/runs/777\"}]");
        Path log = dir.resolve("run-777.log");
        StringBuilder lg = new StringBuilder();
        String[] fallo = {
                "[ERROR] Tests run: 185, Failures: 2, Errors: 0, Skipped: 0",
                "[ERROR] Failures: ",
                "[ERROR]   InvoiceRetryTest.reintenta:28 expected: <3> but was: <2>",
                "[ERROR]   InvoiceRetryTest.backoff:51 expected: <200> but was: <0>",
                "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:3.2.5:test (default-test) on project billing-api: There are test failures."};
        for (int i = 1; i <= 2000; i++) {
            if (i >= 1200 && i < 1200 + fallo.length) {
                lg.append(fallo[i - 1200]).append('\n');
            } else {
                lg.append("[INFO] paso ").append(i).append(" sin novedad\n");
            }
        }
        Files.writeString(log, lg.toString(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("checks26.spec"), pr44 + "pr.checks.exit=0\npr.checks.stdout=" + many + "\n"
                + "run.view.exit=0\nrun.view.file=" + log + "\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("gh-sin-sesion.spec"), "pr.view.exit=1\npr.view.stderr=To get started with GitHub CLI, please run: gh auth login\n",
                StandardCharsets.UTF_8);
    }

    private static String check(String name, String bucket) {
        String state = "pending".equals(bucket) ? "IN_PROGRESS" : "skipping".equals(bucket) ? "SKIPPED" : "COMPLETED";
        return "{\"name\":\"" + name + "\",\"state\":\"" + state + "\",\"bucket\":\"" + bucket
                + "\",\"workflow\":\"CI\",\"link\":\"\"}";
    }

    // ---------------------------------------------------------------- fixtures

    private static final class Collector {
        private final ServerHttpTests.ServerHandle srv;
        private final Path work;
        private final Path spec;
        private final Path out;
        private final Path demo;
        private final Path xlsx;
        private final HttpClient client = HttpClient.newHttpClient();
        private String cookie;

        Collector(ServerHttpTests.ServerHandle srv, Path work, Path spec, Path out, Path demo, Path xlsx) {
            this.srv = srv;
            this.work = work;
            this.spec = spec;
            this.out = out;
            this.demo = demo;
            this.xlsx = xlsx;
        }

        void run() throws Exception {
            cookie = ServerHttpTests.authenticateCookie(srv);
            // Antes del push, en tres estados
            save("prepush-mal", get("/api/pr/prepush?repo=demo"));
            save("prepush-sin-config", get("/api/pr/prepush?repo=sinconfig"));
            save("prepush-sin-commits", get("/api/pr/prepush?repo=sincommits"));

            // Enviar con el arbol sucio
            save("envio-sucio", get("/api/pr/envio?repo=demo"));
            save("envio-protegida", get("/api/pr/envio?repo=protegida"));
            save("envio-dos-remotos", get("/api/pr/envio?repo=dosremotos"));
            save("envio-sin-remoto", get("/api/pr/envio?repo=sinconfig"));

            // Motivos de commit
            String head = head(demo);
            save("commit-fichero", post("/api/pr/commit?repo=demo", "{\"message\":\"x\",\"files\":[\".\"]}"));
            save("commit-vacia", post("/api/pr/commit?repo=demo", "{\"message\":\"x\",\"files\":[]}"));
            save("push-hash", post("/api/pr/push?repo=demo", "{\"visto\":\"0000000\"}"));
            save("push-confirmar", post("/api/pr/push?repo=demo", "{\"visto\":\"" + head + "\",\"confirmarMal\":false}"));
            save("push-remoto", post("/api/pr/push?repo=demo", "{\"visto\":\"" + head + "\",\"remoto\":\"--force\",\"confirmarMal\":true}"));
            save("crear-sin-subir", post("/api/pr/crear?repo=demo", "{\"visto\":\"" + head + "\"}"));

            // Commit bueno, con la lista que marca el usuario
            save("commit-ok", post("/api/pr/commit?repo=demo", "{\"message\":\"feat: ajustes del reintento\","
                    + "\"files\":[\"README.md\",\"NOTAS.md\",\"ci/old.sh\",\"" + javaPath(0) + "\"]}"));
            String head2 = head(demo);
            save("envio-tras-commit", get("/api/pr/envio?repo=demo"));
            save("prepush-tras-commit", get("/api/pr/prepush?repo=demo"));
            save("push-ok", post("/api/pr/push?repo=demo", "{\"visto\":\"" + head2 + "\",\"confirmarMal\":true}"));
            save("push-repetido", post("/api/pr/push?repo=demo", "{\"visto\":\"" + head2 + "\",\"confirmarMal\":true}"));
            save("envio-tras-push", get("/api/pr/envio?repo=demo"));

            // Crear PR en borrador: bien, ya existe y falla gh
            save("crear-ok", post("/api/pr/crear?repo=demo", "{\"visto\":\"" + head2 + "\",\"titulo\":\"[sec] feat: reintento\",\"cuerpo\":\"Cuerpo\"}"));
            useSpec("checks26");
            save("crear-pr-existe", post("/api/pr/crear?repo=demo", "{\"visto\":\"" + head2 + "\"}"));
            useSpec("crear-falla");
            save("crear-fallo-gh", post("/api/pr/crear?repo=demo", "{\"visto\":\"" + head2 + "\"}"));

            // Checks de la PR en cada escena
            for (String scene : List.of("checks26", "pendientes", "verde", "sin-pr", "sin-checks", "gh-sin-sesion")) {
                useSpec(scene);
                save(scene.startsWith("checks") ? "checks-" + scene.substring("checks".length()) + "-rojo" : "checks-" + scene,
                        get("/api/pr/checks?repo=demo"));
            }

            // Push: protegida, varios remotos, rechazos
            String hp = head(work.resolve("repos/protegida"));
            save("push-protegida", post("/api/pr/push?repo=protegida", "{\"visto\":\"" + hp + "\"}"));
            String hd = head(work.resolve("repos/dosremotos"));
            save("push-varios-remotos", post("/api/pr/push?repo=dosremotos", "{\"visto\":\"" + hd + "\"}"));
            String hr = head(work.resolve("repos/rechazos"));
            save("push-credenciales", post("/api/pr/push?repo=rechazos", "{\"visto\":\"" + hr + "\",\"remoto\":\"cred\"}"));
            save("push-fallo-git", post("/api/pr/push?repo=rechazos", "{\"visto\":\"" + hr + "\",\"remoto\":\"rechazo\"}"));

            // Sonar
            save("sonar-no-cargado", get("/api/sonar?repo=demo"));
            save("sonar-error-carga", postBytes("/api/sonar/cargar?repo=demo&filename=basura.xlsx", "esto no es un excel".getBytes(StandardCharsets.UTF_8)));
            String sonar = postBytes("/api/sonar/cargar?repo=demo&filename=sonar-1615.xlsx", Files.readAllBytes(xlsx));
            saveGz("sonar-1615", sonar);
        }

        private void useSpec(String name) throws IOException {
            Files.copy(work.resolve("specs/" + name + ".spec"), spec, StandardCopyOption.REPLACE_EXISTING);
        }

        private String get(String path) throws Exception {
            HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(srv.baseUrl + path))
                    .header("Cookie", cookie).GET().build(), HttpResponse.BodyHandlers.ofString());
            return r.body();
        }

        private String post(String path, String json) throws Exception {
            HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(srv.baseUrl + path))
                    .header("Cookie", cookie).header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
            return r.body();
        }

        private String postBytes(String path, byte[] body) throws Exception {
            HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(srv.baseUrl + path))
                    .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
            return r.body();
        }

        private void save(String name, String json) throws IOException {
            Files.writeString(out.resolve(name + ".json"), json.strip() + "\n", StandardCharsets.UTF_8);
        }

        private void saveGz(String name, String json) throws IOException {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
                gz.write(json.getBytes(StandardCharsets.UTF_8));
            }
            Files.write(out.resolve(name + ".json.gz"), bos.toByteArray());
        }
    }

    // ---------------------------------------------------------------- git

    private static Path initRepo(Path dir, String branch) throws Exception {
        Files.createDirectories(dir);
        git(dir, "init", "-q", "-b", branch);
        git(dir, "config", "user.email", "test@example.com");
        git(dir, "config", "user.name", "Test User");
        return dir;
    }

    private static Path initBare(Path dir) throws Exception {
        Files.createDirectories(dir);
        git(dir, "init", "-q", "--bare", "-b", "main");
        return dir;
    }

    private static void write(Path repo, String rel, String content) throws IOException {
        Path f = repo.resolve(rel);
        Files.createDirectories(f.getParent());
        Files.writeString(f, content, StandardCharsets.UTF_8);
    }

    private static void commit(Path repo, String isoDate, String message) throws Exception {
        git(repo, "add", "-A");
        ProcessBuilder pb = new ProcessBuilder("git", "commit", "-q", "-m", message).directory(repo.toFile())
                .redirectErrorStream(true);
        if (isoDate != null) {
            pb.environment().put("GIT_AUTHOR_DATE", isoDate);
            pb.environment().put("GIT_COMMITTER_DATE", isoDate);
        }
        run(pb);
    }

    private static String head(Path repo) throws Exception {
        return git(repo, "rev-parse", "HEAD").strip();
    }

    private static String git(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        return run(new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true));
    }

    private static String run(ProcessBuilder pb) throws Exception {
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0) {
            throw new IllegalStateException("fallo " + pb.command() + ": " + out);
        }
        return out;
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
