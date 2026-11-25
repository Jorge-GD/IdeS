import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ServerHttpTests {

    private static final Pattern URL_PATTERN = Pattern.compile("http://127\\.0\\.0\\.1:(\\d+)/\\?token=([0-9a-fA-F]+)");

    private ServerHttpTests() {}

    public static void main(String[] args) throws Exception {
        if (args.length >= 1 && "--benchmark".equals(args[0])) {
            Path workspace = Path.of("").toAbsolutePath().normalize();
            String javaExe = ProcessHandle.current().info().command().orElse("java");
            Path ideClasses = (args.length >= 2 ? Path.of(args[1]) : workspace.resolve("build/classes"))
                    .toAbsolutePath().normalize();
            Path fakeAgent = workspace.resolve("tests/FakeAgent.java");
            runBenchmark(workspace, javaExe, ideClasses, fakeAgent);
            return;
        }
        if (args.length < 6) {
            throw new IllegalArgumentException(
                    "Uso: ServerHttpTests <case> <testDir> <javaExe> <ideClasses> <fakeAgent> <workspace>");
        }
        String testCase = args[0];
        Path testDir = Path.of(args[1]);
        String javaExe = args[2];
        Path ideClasses = Path.of(args[3]);
        Path fakeAgent = Path.of(args[4]);
        Path workspace = Path.of(args[5]);

        switch (testCase) {
            case "test51" -> test51_401MissingAndInvalidTokenAndCookieAuth(testDir, javaExe, ideClasses, fakeAgent);
            case "test52" -> test52_403InvalidHostAndForeignOriginPost(testDir, javaExe, ideClasses, fakeAgent);
            case "test53" -> test53_403PathTraversalAbsoluteAndSymlink(testDir, javaExe, ideClasses, fakeAgent);
            case "test54" -> test54_409SaveFileChangedOnDisk(testDir, javaExe, ideClasses, fakeAgent);
            case "test55" -> test55_saveCrlfIso88591SingleLineGitDiff(testDir, javaExe, ideClasses, fakeAgent);
            case "test56" -> test56_bindsOnlyLoopbackNotOtherIp(testDir, javaExe, ideClasses, fakeAgent);
            case "test57" -> test57_askStreamingPendingHandoffApplyAndDiscard(testDir, javaExe, ideClasses, fakeAgent);
            case "test58" -> test58_concurrentAskSameRepoReturns409(testDir, javaExe, ideClasses, fakeAgent);
            case "test59" -> test59_twoBuildsQueueGuardianStopAndPort(testDir, javaExe, ideClasses, fakeAgent);
            case "test60" -> test60_navigationOnNavRepo(testDir, javaExe, ideClasses, fakeAgent, workspace);
            case "test61" -> test61_reposFilesSearchStatusAndApiDoc(testDir, javaExe, ideClasses, fakeAgent);
            case "test62" -> test62_apiDocListsAllServerRoutes(workspace);
            case "test63" -> test63_serveFromGitRepoLeavesGitStatusClean(testDir, javaExe, ideClasses, fakeAgent);
            case "test64" -> test64_cancelRunningAskKillsProcessTree(testDir, javaExe, ideClasses, fakeAgent);
            case "test65" -> test65_handoffUpdateFromChatProducesPendingProposal(testDir, javaExe, ideClasses, fakeAgent);
            case "test66" -> test66_servesWebUiWithCookieAndBlocksUnauthorizedAndTraversal(testDir, javaExe, ideClasses, fakeAgent);
            case "test67" -> test67_httpAskClassifiesCopilotInfraError(testDir, javaExe, ideClasses, fakeAgent);
            case "r1_c1" -> r1_c1(testDir, javaExe, ideClasses, fakeAgent);
            case "r1_b2" -> r1_b2(testDir, javaExe, ideClasses, fakeAgent);
            case "r1_b3" -> r1_b3(testDir);
            case "r1_c6" -> r1_c6(testDir, javaExe, ideClasses, fakeAgent);
            default -> throw new IllegalArgumentException("Caso desconocido en ServerHttpTests: " + testCase);
        }
    }

    public static void test51_401MissingAndInvalidTokenAndCookieAuth(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            HttpClient noRedirect = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(3))
                    .build();

            // Sin token -> 401
            HttpResponse<String> noTok = noRedirect.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + srv.port + "/api/repos")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, noTok.statusCode(), "GET /api/repos sin token debe dar 401");

            // Token falso en query -> 401
            HttpResponse<String> badTok = noRedirect.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + srv.port + "/api/repos?token=0000falso"))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, badTok.statusCode(), "GET con token falso debe dar 401");

            // Cookie falsa -> 401
            HttpResponse<String> badCookie = noRedirect.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + srv.port + "/api/repos"))
                            .header("Cookie", "idefalso_token=falso123")
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, badCookie.statusCode(), "GET con cookie falsa debe dar 401");

            // Token valido en query -> 302 o 200 con Set-Cookie HttpOnly y SameSite=Strict
            HttpResponse<String> authResp = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/?token=" + srv.token)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(authResp.statusCode() == 200 || authResp.statusCode() == 302,
                    "GET /?token=... debe autenticar, fue " + authResp.statusCode());
            String setCookie = authResp.headers().firstValue("Set-Cookie").orElse("");
            assertContains(setCookie, "idefalso_token=" + srv.token, "Set-Cookie debe incluir el token");
            assertContains(setCookie, "HttpOnly", "Set-Cookie debe ser HttpOnly");
            assertContains(setCookie, "SameSite=Strict", "Set-Cookie debe ser SameSite=Strict");

            String cookieHeader = setCookie.split(";", 2)[0].trim();

            // Siguiente peticion solo con cookie -> 200
            HttpResponse<String> withCookie = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/"))
                            .header("Cookie", cookieHeader)
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, withCookie.statusCode(), "GET / con cookie valida debe dar 200");

            // Cookie valida + ?token=falso -> 401 (no se ignora un token malo en query)
            HttpResponse<String> cookiePlusBadQuery = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/?token=invalido"))
                            .header("Cookie", cookieHeader)
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, cookiePlusBadQuery.statusCode(),
                    "Cookie valida con ?token=falso debe dar 401");
        }
    }

    public static void test52_403InvalidHostAndForeignOriginPost(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);

            // Host falso (incluso con token valido) -> 403
            RawHttpResponse badHost = sendRawHttp(srv.port,
                    "GET /?token=" + srv.token + " HTTP/1.1\r\n"
                            + "Host: evil.example:" + srv.port + "\r\n"
                            + "Connection: close\r\n\r\n");
            assertEquals(403, badHost.statusCode, "Host falso debe responder 403: " + badHost.raw);

            // POST con Origin ajeno -> 403
            RawHttpResponse badOrigin = sendRawHttp(srv.port,
                    "POST /api/agent/chat/new?repo=demo HTTP/1.1\r\n"
                            + "Host: 127.0.0.1:" + srv.port + "\r\n"
                            + "Cookie: " + cookie + "\r\n"
                            + "Origin: http://evil.example\r\n"
                            + "Content-Length: 0\r\n"
                            + "Connection: close\r\n\r\n");
            assertEquals(403, badOrigin.statusCode, "POST con Origin ajeno debe responder 403: " + badOrigin.raw);

            // POST con Origin: null -> 403
            RawHttpResponse nullOrigin = sendRawHttp(srv.port,
                    "POST /api/agent/chat/new?repo=demo HTTP/1.1\r\n"
                            + "Host: localhost:" + srv.port + "\r\n"
                            + "Cookie: " + cookie + "\r\n"
                            + "Origin: null\r\n"
                            + "Content-Length: 0\r\n"
                            + "Connection: close\r\n\r\n");
            assertEquals(403, nullOrigin.statusCode, "POST con Origin null debe responder 403: " + nullOrigin.raw);

            // POST con Origin propio -> no 403
            RawHttpResponse okOrigin = sendRawHttp(srv.port,
                    "POST /api/agent/chat/new?repo=demo HTTP/1.1\r\n"
                            + "Host: 127.0.0.1:" + srv.port + "\r\n"
                            + "Cookie: " + cookie + "\r\n"
                            + "Origin: http://127.0.0.1:" + srv.port + "\r\n"
                            + "Content-Length: 0\r\n"
                            + "Connection: close\r\n\r\n");
            assertTrue(okOrigin.statusCode != 403 && okOrigin.statusCode != 401,
                    "POST con Origin propio no debe ser 401/403, fue " + okOrigin.statusCode);
        }
    }

    public static void test53_403PathTraversalAbsoluteAndSymlink(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Path outside = testDir.resolve("secreto-externo.txt");
        Files.writeString(outside, "SECRETO_FUERA_DEL_REPO\n", StandardCharsets.UTF_8);

        boolean symlinkCreated = false;
        Path linkInside = repo.resolve("enlace-fuera.txt");
        try {
            Files.createSymbolicLink(linkInside, outside);
            symlinkCreated = true;
        } catch (UnsupportedOperationException | IOException ignored) {
        }

        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            List<String> forbiddenPaths = new ArrayList<>(List.of(
                    "../secreto-externo.txt",
                    "src/../../secreto-externo.txt",
                    outside.toAbsolutePath().toString(),
                    "/etc/passwd"
            ));
            if (symlinkCreated) {
                forbiddenPaths.add("enlace-fuera.txt");
            }

            for (String p : forbiddenPaths) {
                String q = "repo=demo&path=" + encode(p);
                HttpResponse<String> getRes = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/read?" + q))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(403, getRes.statusCode(), "GET /api/files/read con ruta prohibida '" + p + "' debe dar 403");

                HttpResponse<String> putRes = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?" + q))
                                .header("Cookie", cookie)
                                .PUT(HttpRequest.BodyPublishers.ofString("hacked")).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(403, putRes.statusCode(), "PUT /api/files/write con ruta prohibida '" + p + "' debe dar 403");
            }

            // Prueba especifica con %2e%2e codificado tal cual en la URL
            HttpResponse<String> encodedDotDot = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/read?repo=demo&path=%2e%2e/secreto-externo.txt"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(403, encodedDotDot.statusCode(), "path=%2e%2e/... debe dar 403");

            assertTrue(symlinkCreated, "El entorno Linux debe permitir probar symlink que sale del repo");
            assertEquals("SECRETO_FUERA_DEL_REPO\n", Files.readString(outside, StandardCharsets.UTF_8),
                    "El fichero externo no debe haber sido tocado");
        }
    }

    public static void test56_bindsOnlyLoopbackNotOtherIp(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        InetAddress nonLoopback = findNonLoopbackIpv4();
        assertTrue(nonLoopback != null, "Se esperaba al menos una IPv4 no-loopback en la maquina");

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            // 127.0.0.1 si responde
            try (Socket ok = new Socket()) {
                ok.connect(new InetSocketAddress("127.0.0.1", srv.port), 1500);
                assertTrue(ok.isConnected(), "Debe aceptar conexion en 127.0.0.1");
            }
            // Otra IP de la maquina NO debe aceptar conexion
            boolean rejected = false;
            try (Socket denied = new Socket()) {
                denied.connect(new InetSocketAddress(nonLoopback, srv.port), 1500);
            } catch (IOException expected) {
                rejected = true;
            }
            assertTrue(rejected, "El servidor no debe escuchar en " + nonLoopback.getHostAddress() + ":" + srv.port);
        }
    }

    public static void test54_409SaveFileChangedOnDisk(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Path notes = repo.resolve("notas.txt");
        Files.writeString(notes, "linea 1\nlinea 2\n", StandardCharsets.UTF_8);

        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> read1 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/read?repo=demo&path=notas.txt"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, read1.statusCode(), "GET /api/files/read debe dar 200: " + read1.body());
            long oldMtime = jsonLong(read1.body(), "mtime");

            // Cambio externo en disco
            Files.writeString(notes, "cambio externo en disco\n", StandardCharsets.UTF_8);
            Files.setLastModifiedTime(notes, java.nio.file.attribute.FileTime.fromMillis(oldMtime + 2000L));

            HttpResponse<String> conflict = client.send(
                    HttpRequest.newBuilder(URI.create(
                                    srv.baseUrl + "/api/files/write?repo=demo&path=notas.txt&expectedMtime=" + oldMtime))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("mi edicion\n")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(409, conflict.statusCode(), "PUT con mtime obsoleto debe devolver 409: " + conflict.body());
            assertEquals("cambio externo en disco\n", Files.readString(notes, StandardCharsets.UTF_8),
                    "El 409 no debe pisar el fichero en disco");

            // Releer y guardar con el mtime actual
            HttpResponse<String> read2 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/read?repo=demo&path=notas.txt"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, read2.statusCode(), "relectura debe dar 200");
            long freshMtime = jsonLong(read2.body(), "mtime");

            HttpResponse<String> saved = client.send(
                    HttpRequest.newBuilder(URI.create(
                                    srv.baseUrl + "/api/files/write?repo=demo&path=notas.txt&expectedMtime=" + freshMtime))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("mi edicion\n")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, saved.statusCode(), "PUT con mtime actual debe dar 200: " + saved.body());
            assertEquals("mi edicion\n", Files.readString(notes, StandardCharsets.UTF_8),
                    "El fichero debe quedar guardado con la edicion");
        }
    }

    public static void test55_saveCrlfIso88591SingleLineGitDiff(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        runSimple(repo, "git", "config", "core.autocrlf", "false");

        Path dataFile = repo.resolve("datos.txt");
        String original = "café\r\nniño\r\ncanción\r\nespaña\r\nárbol\r\n";
        Files.write(dataFile, original.getBytes(StandardCharsets.ISO_8859_1));
        runSimple(repo, "git", "add", "datos.txt");
        runSimple(repo, "git", "commit", "-q", "-m", "add iso8859-1 crlf");

        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> readRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/read?repo=demo&path=datos.txt"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, readRes.statusCode(), "read ISO-8859-1 CRLF debe dar 200: " + readRes.body());
            assertEquals("ISO-8859-1", jsonString(readRes.body(), "encoding"), "encoding detectado");
            assertEquals("CRLF", jsonString(readRes.body(), "eol"), "eol detectado");
            long mtime = jsonLong(readRes.body(), "mtime");

            // Enviar contenido con LF editando solo la linea 3; el servidor debe preservar ISO-8859-1 y CRLF
            String edited = "café\nniño\ncanción-editada\nespaña\nárbol\n";
            HttpResponse<String> writeRes = client.send(
                    HttpRequest.newBuilder(URI.create(
                                    srv.baseUrl + "/api/files/write?repo=demo&path=datos.txt&expectedMtime=" + mtime))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString(edited, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, writeRes.statusCode(), "write ISO-8859-1 CRLF debe dar 200: " + writeRes.body());
            assertEquals("ISO-8859-1", jsonString(writeRes.body(), "encoding"), "encoding preservado");
            assertEquals("CRLF", jsonString(writeRes.body(), "eol"), "eol preservado");

            byte[] savedBytes = Files.readAllBytes(dataFile);
            String expectedDisk = "café\r\nniño\r\ncanción-editada\r\nespaña\r\nárbol\r\n";
            assertTrue(java.util.Arrays.equals(expectedDisk.getBytes(StandardCharsets.ISO_8859_1), savedBytes),
                    "Los bytes en disco deben conservar exactamente ISO-8859-1 y CRLF");

            String diffStat = runSimple(repo, "git", "diff", "--stat");
            assertContains(diffStat, "1 file changed, 1 insertion(+), 1 deletion(-)",
                    "git diff --stat debe mostrar exactamente 1 linea cambiada: " + diffStat);
        }
    }

    public static void test61_reposFilesSearchStatusAndApiDoc(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Files.createDirectories(repo.resolve("src/demo"));
        Files.writeString(repo.resolve("src/demo/Hello.java"),
                "package demo;\npublic class Hello {\n    String greet() { return \"hola-unica\"; }\n}\n",
                StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("target/classes"));
        Files.writeString(repo.resolve("target/classes/Ignored.java"), "hola-unica", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("build/out"));
        Files.writeString(repo.resolve("build/out/Ignored2.java"), "hola-unica", StandardCharsets.UTF_8);

        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            Path apiDoc = testDir.resolve("docs/api.md");
            assertTrue(!Files.exists(apiDoc), "ide serve no debe escribir docs/api.md en cwd");

            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> reposRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/repos"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, reposRes.statusCode(), "GET /api/repos");
            assertContains(reposRes.body(), "\"id\":\"demo\"", "repos debe listar demo");

            HttpResponse<String> treeRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/tree?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, treeRes.statusCode(), "GET /api/files/tree");
            assertContains(treeRes.body(), "\"name\":\"src\"", "tree debe incluir src");
            assertNotContains(treeRes.body(), "\"target\"", "tree debe omitir target/");
            assertNotContains(treeRes.body(), "\"build\"", "tree debe omitir build/");
            assertNotContains(treeRes.body(), "\".git\"", "tree debe omitir .git/");

            HttpResponse<String> searchName = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/search?repo=demo&mode=name&q=Hello"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, searchName.statusCode(), "search mode=name");
            assertContains(searchName.body(), "src/demo/Hello.java", "search name debe encontrar Hello.java");

            HttpResponse<String> searchText = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/search?repo=demo&mode=text&q=hola-unica"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, searchText.statusCode(), "search mode=text");
            assertContains(searchText.body(), "src/demo/Hello.java", "search text debe encontrar Hello.java");
            assertNotContains(searchText.body(), "Ignored", "search text no debe buscar en target/ ni build/");

            HttpResponse<String> statusRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/status"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, statusRes.statusCode(), "GET /api/status");
            assertTrue(jsonLong(statusRes.body(), "ramFreeBytes") > 0, "ramFreeBytes > 0");
            assertTrue(jsonLong(statusRes.body(), "activeJvms") >= 1, "activeJvms >= 1");
        }

        r1_c1(testDir.resolve("r1-c1"), javaExe, ideClasses, fakeAgent);
        r1_c6(testDir.resolve("r1-c6"), javaExe, ideClasses, fakeAgent);
    }

    public static void test60_navigationOnNavRepo(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent, Path workspace) throws Exception {
        Path home = testDir.resolve("home");
        Path navRepo = workspace.resolve("tests/fixtures/nav-repo");
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "nav", navRepo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 1. sobrecarga addItem 1 arg -> Order.java:35
            HttpResponse<String> def1 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl
                                    + "/api/nav/definition?repo=nav&file=src/com/acme/service/OrderService.java&line=45&column=15"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, def1.statusCode(), "definition 1 debe dar 200: " + def1.body());
            assertContains(def1.body(), "\"file\":\"src/com/acme/model/Order.java\",\"line\":35",
                    "addItem 1 arg debe ir a Order.java:35");

            // 2. sobrecarga addItem 3 args -> Order.java:40
            HttpResponse<String> def2 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl
                                    + "/api/nav/definition?repo=nav&file=src/com/acme/service/OrderService.java&line=46&column=15"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, def2.statusCode(), "definition 2 debe dar 200: " + def2.body());
            assertContains(def2.body(), "\"file\":\"src/com/acme/model/Order.java\",\"line\":40",
                    "addItem 3 args debe ir a Order.java:40");

            // 3. tipo importado Order -> Order.java:6
            HttpResponse<String> def3 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl
                                    + "/api/nav/definition?repo=nav&file=src/com/acme/service/OrderService.java&line=18&column=30"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, def3.statusCode(), "definition 3 debe dar 200: " + def3.body());
            assertContains(def3.body(), "\"file\":\"src/com/acme/model/Order.java\",\"line\":6",
                    "tipo Order debe ir a Order.java:6");

            // Usos exactos de Order
            HttpResponse<String> usages = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/nav/usages?repo=nav&name=Order"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, usages.statusCode(), "usages debe dar 200: " + usages.body());
            assertContains(usages.body(), "OrderService.java", "usages de Order debe incluir OrderService.java");
            assertNotContains(usages.body(), "\"file\":\"src/com/acme/service/OrderHelper.java\",\"line\":5",
                    "usages de Order no debe coincidir con 'public class OrderHelper'");

            // Outline y symbols
            HttpResponse<String> outline = client.send(
                    HttpRequest.newBuilder(URI.create(
                                    srv.baseUrl + "/api/nav/outline?repo=nav&file=src/com/acme/model/Order.java"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, outline.statusCode(), "outline debe dar 200");
            assertContains(outline.body(), "\"simpleName\":\"Order\"", "outline debe incluir Order");
            assertContains(outline.body(), "\"name\":\"addItem\"", "outline debe incluir addItem");

            HttpResponse<String> symbols = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/nav/symbols?repo=nav&q=Order"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, symbols.statusCode(), "symbols debe dar 200");
            assertContains(symbols.body(), "com.acme.model.Order", "symbols debe encontrar com.acme.model.Order");

            // Confinamiento de ruta en nav -> 403
            HttpResponse<String> traversal = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/nav/outline?repo=nav&file=../secreto.java"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(403, traversal.statusCode(), "nav outline con traversal debe dar 403");
        }
    }

    public static void test57_askStreamingPendingHandoffApplyAndDiscard(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of("handoff.update", "siempre"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        Files.writeString(home.resolve("global.md"), "REGLA-GLOBAL-HTTP\n", StandardCharsets.UTF_8);
        Files.writeString(home.resolve("repos/demo/instrucciones.md"), "REGLA-REPO-HTTP\n", StandardCharsets.UTF_8);

        Path ready1 = testDir.resolve("chunk1.ready");
        Path go2 = testDir.resolve("chunk2.go");
        Path counter1 = testDir.resolve("counter1.txt");
        Map<String, String> env1 = Map.of(
                "FAKE_AGENT_MODES", "stream_chunks,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", counter1.toString(),
                "FAKE_AGENT_CHUNK1_READY_FILE", ready1.toString(),
                "FAKE_AGENT_CHUNK2_GO_FILE", go2.toString(),
                "FAKE_AGENT_MARKER", "HTTP-APPLY-OK"
        );

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env1)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> launch = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&write=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Analizar y actualizar")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, launch.statusCode(), "POST /api/agent/ask debe devolver 202: " + launch.body());
            String runId = jsonString(launch.body(), "runId");

            waitForFileExists(ready1, 5000);
            String chunk1Body = pollUntilContains(client, srv.baseUrl + "/api/agent/runs/" + runId + "/output?offset=0",
                    cookie, "PART_1_LINE", 4000);
            assertNotContains(chunk1Body, "PART_2_LINE", "Antes de chunk2.go no debe estar PART_2_LINE");
            long nextOffset = jsonLong(chunk1Body, "nextOffset");
            assertTrue(nextOffset > 0, "nextOffset debe avanzar tras PART_1_LINE");

            Files.writeString(go2, "GO\n", StandardCharsets.UTF_8);

            String chunk2Acc = "";
            long cursor = nextOffset;
            long deadline = System.currentTimeMillis() + 8000L;
            String lastResp = "";
            while (System.currentTimeMillis() < deadline) {
                HttpResponse<String> r = client.send(
                        HttpRequest.newBuilder(URI.create(
                                        srv.baseUrl + "/api/agent/runs/" + runId + "/output?offset=" + cursor))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, r.statusCode(), "output poll debe dar 200");
                lastResp = r.body();
                chunk2Acc += jsonString(lastResp, "text");
                cursor = jsonLong(lastResp, "nextOffset");
                if (jsonBool(lastResp, "done")) {
                    break;
                }
                Thread.sleep(40);
            }
            assertTrue(jsonBool(lastResp, "done"), "El run debe terminar: " + lastResp);
            assertContains(chunk2Acc, "PART_2_LINE", "El segundo tramo debe contener PART_2_LINE");
            assertNotContains(chunk2Acc, "PART_1_LINE", "El segundo tramo no debe repetir PART_1_LINE");
            assertTrue(jsonBool(lastResp, "handoffPending"), "Debe quedar handoff pendiente: " + lastResp);

            HttpResponse<String> pendingRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/handoff/pending?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, pendingRes.statusCode(), "GET /api/handoff/pending");
            assertTrue(jsonBool(pendingRes.body(), "pending"), "pending=true");
            assertContains(pendingRes.body(), "HTTP-APPLY-OK", "diff pendiente debe incluir marcador");

            HttpResponse<String> applyRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/handoff/pending/apply?repo=demo"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, applyRes.statusCode(), "POST /api/handoff/pending/apply: " + applyRes.body());
            String appliedHandoff = Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8);
            assertContains(appliedHandoff, "HTTP-APPLY-OK", "handoff.md debe haberse aplicado");
            try (var histStream = Files.list(home.resolve("repos/demo/history"))) {
                assertTrue(histStream.count() >= 1, "history/ debe conservar la version anterior");
            }

            HttpResponse<String> ctxRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/context?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ctxRes.statusCode(), "GET /api/agent/context");
            assertContains(ctxRes.body(), "REGLA-GLOBAL-HTTP", "contexto incluye global.md");
            assertContains(ctxRes.body(), "REGLA-REPO-HTTP", "contexto incluye instrucciones.md");
            assertContains(ctxRes.body(), "HTTP-APPLY-OK", "contexto incluye handoff actualizado");
            assertContains(ctxRes.body(), "Analizar y actualizar", "contexto incluye chat");
        }

        // Segundo servidor con marcador distinto al ya aplicado para probar sustitucion y discard
        Map<String, String> env2 = Map.of(
                "FAKE_AGENT_MODES", "reply,valid_handoff,reply,valid_handoff",
                "FAKE_AGENT_COUNTER_FILE", testDir.resolve("counter2.txt").toString(),
                "FAKE_AGENT_MARKER", "HTTP-DISCARD-CANDIDATE"
        );
        try (ServerHandle srv2 = startServer(javaExe, ideClasses, home, testDir, env2)) {
            String cookie2 = authenticateCookie(srv2);
            HttpClient client = HttpClient.newHttpClient();
            String appliedHandoff = Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8);

            // Segundo ask que genera propuesta pendiente nueva
            HttpResponse<String> launch2 = client.send(
                    HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/agent/ask?repo=demo"))
                            .header("Cookie", cookie2)
                            .POST(HttpRequest.BodyPublishers.ofString("Segunda consulta")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, launch2.statusCode(), "ask 2 debe dar 202");
            waitAskDone(client, srv2.baseUrl, cookie2, jsonString(launch2.body(), "runId"), 8000);

            // Tercer ask sin haber descartado la segunda -> sustituye a la propuesta anterior
            HttpResponse<String> launch3 = client.send(
                    HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/agent/ask?repo=demo"))
                            .header("Cookie", cookie2)
                            .POST(HttpRequest.BodyPublishers.ofString("Tercera consulta")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, launch3.statusCode(), "ask 3 debe dar 202");
            waitAskDone(client, srv2.baseUrl, cookie2, jsonString(launch3.body(), "runId"), 8000);

            HttpResponse<String> pending3 = client.send(
                    HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/handoff/pending?repo=demo"))
                            .header("Cookie", cookie2).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(jsonBool(pending3.body(), "replacedPrevious"),
                    "Una nueva propuesta debe indicar replacedPrevious=true: " + pending3.body());

            HttpResponse<String> discardRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/handoff/pending/discard?repo=demo"))
                            .header("Cookie", cookie2)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, discardRes.statusCode(), "discard debe dar 200");
            assertEquals(appliedHandoff, Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8),
                    "tras descartar, handoff.md no debe cambiar");

            HttpResponse<String> chatNew = client.send(
                    HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/agent/chat/new?repo=demo"))
                            .header("Cookie", cookie2)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, chatNew.statusCode(), "chat/new debe dar 200");
            HttpResponse<String> ctxAfterNew = client.send(
                    HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/agent/context?repo=demo"))
                            .header("Cookie", cookie2).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertNotContains(ctxAfterNew.body(), "Analizar y actualizar", "tras chat/new el chat debe estar vacio");
        }
    }

    public static void test58_concurrentAskSameRepoReturns409(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        Path ready1 = testDir.resolve("busy.ready");
        Path go2 = testDir.resolve("busy.go");
        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "stream_chunks",
                "FAKE_AGENT_CHUNK1_READY_FILE", ready1.toString(),
                "FAKE_AGENT_CHUNK2_GO_FILE", go2.toString()
        );

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> first = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Primera tarea lenta")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, first.statusCode(), "Primer ask debe dar 202");
            String runId = jsonString(first.body(), "runId");
            waitForFileExists(ready1, 5000);

            HttpResponse<String> second = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Segunda tarea concurrente")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(409, second.statusCode(), "Segundo ask simultaneo en mismo repo debe dar 409: " + second.body());

            Files.writeString(go2, "GO\n", StandardCharsets.UTF_8);
            waitAskDone(client, srv.baseUrl, cookie, runId, 8000);
        }
    }

    public static void test59_twoBuildsQueueGuardianStopAndPort(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path testClasses = Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        Path ready1 = testDir.resolve("b1.ready");
        Path readyLong = testDir.resolve("long.ready");
        Path seqLog = testDir.resolve("seq.log");
        int svcPort = findFreePort();

        String fakeTaskPrefix = "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";
        String tareas = """
                build1.cmd=%s sleep 1200 --ready-file "%s" --log-file "%s" --id b1
                build1.kind=build
                build2.cmd=%s sleep 200 --log-file "%s" --id b2
                build2.kind=build
                long.cmd=%s sleep 20000 --ready-file "%s" --id long
                long.kind=plain
                svc.cmd=%s listen {port} --ms 5000
                svc.kind=service
                svc.port=%d
                """.formatted(
                fakeTaskPrefix, ready1.toString().replace("\\", "/"), seqLog.toString().replace("\\", "/"),
                fakeTaskPrefix, seqLog.toString().replace("\\", "/"),
                fakeTaskPrefix, readyLong.toString().replace("\\", "/"),
                fakeTaskPrefix, svcPort
        );
        Files.writeString(home.resolve("repos/demo/tareas.properties"), tareas, StandardCharsets.UTF_8);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 1. Lista de tareas
            HttpResponse<String> tasksRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, tasksRes.statusCode(), "GET /api/tasks debe dar 200: " + tasksRes.body());
            assertContains(tasksRes.body(), "\"name\":\"build1\"", "tasks debe incluir build1");
            assertContains(tasksRes.body(), "\"name\":\"build2\"", "tasks debe incluir build2");

            // 2. Lanzar build1 y esperar a que coja el candado y arranque FakeTask
            HttpResponse<String> run1 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks/run?repo=demo&task=build1"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, run1.statusCode(), "POST build1 debe dar 202: " + run1.body());
            String runId1 = jsonString(run1.body(), "runId");
            waitForFileExists(ready1, 5000);

            // 3. Lanzar build2 mientras build1 corre -> debe quedar en cola y decir quien tiene el candado
            HttpResponse<String> run2 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks/run?repo=demo&task=build2"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, run2.statusCode(), "POST build2 debe dar 202: " + run2.body());
            assertTrue(jsonBool(run2.body(), "queued"), "build2 debe arrancar queued=true: " + run2.body());
            assertEquals("queued", jsonString(run2.body(), "status"), "status=queued");
            assertContains(run2.body(), "build1", "el mensaje o lockHolder debe mencionar build1: " + run2.body());
            String runId2 = jsonString(run2.body(), "runId");

            // 4. Guardian status muestra lock en build1 y queue con build2
            HttpResponse<String> guardRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/guardian/status"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, guardRes.statusCode(), "GET /api/guardian/status");
            assertContains(guardRes.body(), "\"task\":\"build1\"", "lock debe mostrar build1: " + guardRes.body());
            assertContains(guardRes.body(), "\"task\":\"build2\"", "queue debe mostrar build2: " + guardRes.body());

            // 5. Esperar por polling incremental a que terminen build1 y build2
            String out1 = waitTaskDoneWithTail(client, srv.baseUrl, cookie, runId1, 10000);
            String out2 = waitTaskDoneWithTail(client, srv.baseUrl, cookie, runId2, 10000);
            assertContains(out1, "SLEEP_END b1", "output build1 debe incluir SLEEP_END b1");
            assertContains(out2, "SLEEP_END b2", "output build2 debe incluir SLEEP_END b2");

            List<String> lines = Files.readAllLines(seqLog, StandardCharsets.UTF_8);
            long endB1 = extractSeqTs(lines, "END b1 ");
            long startB2 = extractSeqTs(lines, "START b2 ");
            assertTrue(startB2 >= endB1, "build2 debe empezar tras terminar build1: startB2=" + startB2 + " endB1=" + endB1);

            // 6. Stop de tarea larga mata el proceso
            HttpResponse<String> runLong = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks/run?repo=demo&task=long"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, runLong.statusCode(), "POST long debe dar 202");
            String runIdLong = jsonString(runLong.body(), "runId");
            waitForFileExists(readyLong, 5000);
            long longPid = Long.parseLong(Files.readString(readyLong, StandardCharsets.UTF_8).trim());
            assertTrue(ProcessHandle.of(longPid).map(ProcessHandle::isAlive).orElse(false), "longPid debe estar vivo");

            HttpResponse<String> stopRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks/stop?runId=" + encode(runIdLong)))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stopRes.statusCode(), "POST /api/tasks/stop debe dar 200: " + stopRes.body());
            long deadDeadline = System.currentTimeMillis() + 3000L;
            while (System.currentTimeMillis() < deadDeadline
                    && ProcessHandle.of(longPid).map(ProcessHandle::isAlive).orElse(false)) {
                Thread.sleep(30);
            }
            assertTrue(!ProcessHandle.of(longPid).map(ProcessHandle::isAlive).orElse(false),
                    "longPid debe morir tras /api/tasks/stop");

            // 7. Comprobacion de puerto ocupado y libre
            int busyPort = findFreePort();
            try (java.net.ServerSocket holder = new java.net.ServerSocket()) {
                holder.setReuseAddress(false);
                holder.bind(new InetSocketAddress(busyPort));

                HttpResponse<String> portBusy = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/guardian/port?port=" + busyPort))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, portBusy.statusCode(), "GET /api/guardian/port ocupado");
                assertTrue(jsonBool(portBusy.body(), "occupied"), "puerto ocupado debe dar occupied=true");
                long proposed = jsonLong(portBusy.body(), "proposedPort");
                assertTrue(proposed > busyPort, "proposedPort debe ser > busyPort: " + proposed);
            }
            HttpResponse<String> portFree = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/guardian/port?port=" + busyPort))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, portFree.statusCode(), "GET /api/guardian/port libre");
            assertTrue(!jsonBool(portFree.body(), "occupied"), "puerto liberado debe dar occupied=false");
        }
    }

    public static void test62_apiDocListsAllServerRoutes(Path workspace) throws Exception {
        Path apiDoc = workspace.resolve("docs/api.md");
        assertTrue(Files.isRegularFile(apiDoc), "Debe existir docs/api.md en el proyecto");
        String apiDocText = Files.readString(apiDoc, StandardCharsets.UTF_8);
        assertNotContains(apiDocText, "Generado automáticamente al arrancar",
                "docs/api.md es un fichero del proyecto, no generado al arrancar");

        List<String> routes = ide.server.IdeServer.registeredRoutes();
        assertTrue(!routes.isEmpty(), "IdeServer.registeredRoutes() no debe estar vacío");
        for (String route : routes) {
            String[] parts = route.split("\\s+", 2);
            assertEquals(2, parts.length, "Formato esperado METHOD /path en registeredRoutes(): " + route);
            String expectedRow = "| `" + parts[0] + "` | `" + parts[1] + "` |";
            assertContains(apiDocText, expectedRow, "docs/api.md debe listar la ruta " + route);
        }

        String serverSource = Files.readString(workspace.resolve("src/ide/server/IdeServer.java"), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("\"(/api/[a-zA-Z0-9_/<>*-]+)\"").matcher(serverSource);
        while (m.find()) {
            String literal = m.group(1);
            String normalized = literal.endsWith("/") ? literal.substring(0, literal.length() - 1) : literal;
            assertContains(apiDocText, normalized, "docs/api.md debe documentar el literal de ruta " + literal);
        }
    }

    public static void test63_serveFromGitRepoLeavesGitStatusClean(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repoCopy = createGitRepo(testDir.resolve("repo-copy"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repoCopy.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, repoCopy, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            for (String p : List.of("/", "/api/repos", "/api/status")) {
                HttpResponse<String> resp = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + p))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, resp.statusCode(), "GET " + p + " debe responder 200");
            }
        }

        String gitStatus = runSimple(repoCopy, "git", "status", "--porcelain");
        assertEquals("", gitStatus.trim(), "Arrancar serve desde un repo git no debe ensuciar git status");
        assertTrue(!Files.exists(repoCopy.resolve("docs/api.md")),
                "Arrancar serve no debe crear docs/api.md en el directorio de trabajo");
    }

    public static void test64_cancelRunningAskKillsProcessTree(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of("agent.timeoutSec", "30", "agent.retries", "1"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        Path childPidFile = testDir.resolve("ask-child.pid");
        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "spawn_sleep",
                "FAKE_AGENT_SLEEP_MS", "30000",
                "FAKE_AGENT_SELF", fakeAgent.toString(),
                "FAKE_AGENT_CHILD_PID_FILE", childPidFile.toString()
        );

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> launch = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Tarea colgada")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, launch.statusCode(), "POST /api/agent/ask debe devolver 202: " + launch.body());
            String runId = jsonString(launch.body(), "runId");

            pollUntilContains(client, srv.baseUrl + "/api/agent/runs/" + runId + "/output?offset=0",
                    cookie, "SPAWNED_CHILD=", 5000);
            waitForFileExists(childPidFile, 5000);
            long childPid = Long.parseLong(Files.readString(childPidFile, StandardCharsets.UTF_8).trim());
            assertTrue(ProcessHandle.of(childPid).map(ProcessHandle::isAlive).orElse(false),
                    "El proceso hijo del agente debe estar vivo antes de cancelar");

            HttpResponse<String> cancelRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/" + runId + "/cancel"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, cancelRes.statusCode(), "POST /cancel debe dar 200: " + cancelRes.body());
            assertTrue(jsonBool(cancelRes.body(), "cancelled"), "cancelled debe ser true: " + cancelRes.body());

            long deadline = System.currentTimeMillis() + 5000L;
            String finalSnap = "";
            while (System.currentTimeMillis() < deadline) {
                HttpResponse<String> outRes = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/" + runId + "/output?offset=0"))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, outRes.statusCode(), "output tras cancelar");
                finalSnap = outRes.body();
                if (jsonBool(finalSnap, "done")) {
                    break;
                }
                Thread.sleep(30);
            }
            assertTrue(jsonBool(finalSnap, "done"), "El run cancelado debe marcar done=true: " + finalSnap);
            assertEquals("cancelled", jsonString(finalSnap, "status"), "El status debe ser cancelled: " + finalSnap);

            long deadDeadline = System.currentTimeMillis() + 3000L;
            while (System.currentTimeMillis() < deadDeadline
                    && ProcessHandle.of(childPid).map(ProcessHandle::isAlive).orElse(false)) {
                Thread.sleep(30);
            }
            assertTrue(!ProcessHandle.of(childPid).map(ProcessHandle::isAlive).orElse(false),
                    "El proceso hijo " + childPid + " debe morir tras cancelar");

            // El repo queda libre para otro ask
            HttpResponse<String> nextAsk = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Nuevo ask tras cancelar")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, nextAsk.statusCode(), "Tras cancelar, el repo debe quedar libre: " + nextAsk.body());
            String nextRunId = jsonString(nextAsk.body(), "runId");
            client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/" + nextRunId + "/cancel"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());

            // Cancelar runId inexistente -> 404
            HttpResponse<String> missingCancel = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/no-existe/cancel"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(404, missingCancel.statusCode(), "Cancelar run inexistente debe dar 404");
        }

        r1_b2(testDir.resolve("r1-b2"), javaExe, ideClasses, fakeAgent);
        r1_b3(testDir.resolve("r1-b3"));
    }

    public static void test65_handoffUpdateFromChatProducesPendingProposal(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of("handoff.update", "auto"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        Path counter = testDir.resolve("counter.txt");
        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODES", "reply,valid_handoff,no_changes",
                "FAKE_AGENT_COUNTER_FILE", counter.toString(),
                "FAKE_AGENT_MARKER", "CERRAR-TAREA-OK"
        );

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 1. ask de solo lectura con handoff.update=auto -> no actualiza memoria
            HttpResponse<String> askRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Pregunta de solo lectura")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, askRes.statusCode(), "POST /api/agent/ask debe dar 202");
            String askOut = waitAskDone(client, srv.baseUrl, cookie, jsonString(askRes.body(), "runId"), 5000);
            assertEquals("SKIPPED", jsonString(askOut, "handoffStatus"), "ask solo lectura debe omitir handoff");
            assertTrue(!jsonBool(askOut, "handoffPending"), "handoffPending debe ser false tras ask solo lectura");

            HttpResponse<String> pendBefore = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/handoff/pending?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(!jsonBool(pendBefore.body(), "pending"), "No debe haber propuesta pendiente antes de cerrar tarea");

            // 2. Cerrar tarea desde la ventana -> POST /api/handoff/update
            HttpResponse<String> updateRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/handoff/update?repo=demo"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, updateRes.statusCode(), "POST /api/handoff/update debe dar 202: " + updateRes.body());
            String updateRunId = jsonString(updateRes.body(), "runId");
            String updateOut = waitAskDone(client, srv.baseUrl, cookie, updateRunId, 5000);
            assertEquals("completed", jsonString(updateOut, "status"), "handoff/update debe completar");
            assertEquals("PENDING", jsonString(updateOut, "handoffStatus"), "debe generar propuesta PENDING");
            assertTrue(jsonBool(updateOut, "handoffPending"), "handoffPending debe ser true");

            // 3. El prompt del run de handoff-update usa la conversacion
            List<Path> runDirs = Files.list(home.resolve("repos/demo/runs"))
                    .filter(Files::isDirectory)
                    .sorted()
                    .toList();
            Path lastRunPrompt = runDirs.get(runDirs.size() - 1).resolve("prompt.md");
            String promptText = Files.readString(lastRunPrompt, StandardCharsets.UTF_8);
            assertContains(promptText, "Pregunta de solo lectura", "prompt debe incluir la pregunta de chat.md");
            assertContains(promptText, "FAKE_REPLY_1", "prompt debe incluir la respuesta de chat.md");

            // 4. La propuesta llega a /api/handoff/pending y se puede aplicar
            HttpResponse<String> pendAfter = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/handoff/pending?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(jsonBool(pendAfter.body(), "pending"), "pending=true tras handoff/update");
            assertContains(pendAfter.body(), "CERRAR-TAREA-OK", "diff debe contener CERRAR-TAREA-OK");

            HttpResponse<String> applyRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/handoff/pending/apply?repo=demo"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, applyRes.statusCode(), "apply tras cerrar tarea debe dar 200");
            assertContains(Files.readString(home.resolve("repos/demo/handoff.md"), StandardCharsets.UTF_8),
                    "CERRAR-TAREA-OK", "handoff.md debe actualizarse");

            // 5. Segundo cerrar tarea con SIN_CAMBIOS
            HttpResponse<String> noChangesRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/handoff/update?repo=demo"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, noChangesRes.statusCode(), "segundo handoff/update debe dar 202");
            String noChangesOut = waitAskDone(client, srv.baseUrl, cookie, jsonString(noChangesRes.body(), "runId"), 5000);
            assertEquals("NO_CHANGES", jsonString(noChangesOut, "handoffStatus"), "SIN_CAMBIOS debe dar NO_CHANGES");
            assertTrue(!jsonBool(noChangesOut, "handoffPending"), "SIN_CAMBIOS no deja propuesta pendiente");
        }
    }

    public static void test66_servesWebUiWithCookieAndBlocksUnauthorizedAndTraversal(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of("agent.model", "claude-sonnet-4"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        Files.writeString(home.resolve("global.md"), "REGLA-GLOBAL\n", StandardCharsets.UTF_8);
        Files.writeString(home.resolve("repos/demo/instrucciones.md"), "REGLA-REPO\n", StandardCharsets.UTF_8);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            HttpClient noRedirect = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

            // Sin cookie -> 401
            HttpResponse<String> noAuthRoot = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, noAuthRoot.statusCode(), "GET / sin cookie debe dar 401");

            HttpResponse<String> noAuthJs = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/web/app.js")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, noAuthJs.statusCode(), "GET /web/app.js sin cookie debe dar 401");

            // Con token -> 302 con cookie HttpOnly + SameSite=Strict y Location: /
            HttpResponse<String> tokenResp = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/?token=" + srv.token)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(302, tokenResp.statusCode(), "GET /?token=... debe redirigir con 302");
            assertEquals("/", tokenResp.headers().firstValue("Location").orElse(""), "Location debe ser /");
            String setCookie = tokenResp.headers().firstValue("Set-Cookie").orElse("");
            assertContains(setCookie, "HttpOnly", "cookie debe ser HttpOnly");
            assertContains(setCookie, "SameSite=Strict", "cookie debe ser SameSite=Strict");
            String cookie = setCookie.split(";", 2)[0].trim();

            // GET / con cookie -> HTML real sin CDN ni URLs externas
            HttpResponse<String> htmlResp = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/")).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, htmlResp.statusCode(), "GET / con cookie debe dar 200");
            assertContains(htmlResp.headers().firstValue("Content-Type").orElse(""), "text/html",
                    "GET / debe devolver text/html");
            assertContains(htmlResp.body(), "<!DOCTYPE html>", "GET / debe devolver HTML");
            assertContains(htmlResp.body(), "/web/app.js", "HTML debe cargar /web/app.js");
            assertNotContains(htmlResp.body(), "https://", "HTML no debe referenciar CDNs https://");
            assertNotContains(htmlResp.body(), "http://", "HTML no debe referenciar URLs http://");

            // /web/styles.css, /web/core.js, /web/app.js
            HttpResponse<String> cssResp = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/web/styles.css")).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, cssResp.statusCode(), "GET /web/styles.css debe dar 200");
            assertContains(cssResp.headers().firstValue("Content-Type").orElse(""), "text/css", "Content-Type CSS");

            for (String jsAsset : List.of("/web/core.js", "/web/app.js")) {
                HttpResponse<String> jsResp = noRedirect.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + jsAsset)).header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, jsResp.statusCode(), "GET " + jsAsset + " debe dar 200");
                assertContains(jsResp.headers().firstValue("Content-Type").orElse(""), "javascript",
                        "Content-Type JS para " + jsAsset);
            }

            // Bloqueo traversal en /web/
            for (String badPath : List.of("/web/../Ide.class", "/web/%2e%2e/Ide.class")) {
                HttpResponse<String> badResp = noRedirect.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + badPath)).header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertTrue(badResp.statusCode() == 403 || badResp.statusCode() == 404,
                        "GET " + badPath + " debe bloquearse con 403 o 404, fue " + badResp.statusCode());
            }

            // Campos extra de modelo y fechas en /api/repos y /api/agent/context
            HttpResponse<String> reposResp = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/repos")).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, reposResp.statusCode(), "GET /api/repos");
            assertContains(reposResp.body(), "\"model\":\"claude-sonnet-4\"", "/api/repos debe incluir model");

            HttpResponse<String> ctxResp = noRedirect.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/context?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ctxResp.statusCode(), "GET /api/agent/context");
            assertContains(ctxResp.body(), "\"model\":\"claude-sonnet-4\"", "context debe incluir model");
            assertContains(ctxResp.body(), "\"globalUpdatedAt\":", "context debe incluir globalUpdatedAt");
            assertContains(ctxResp.body(), "\"repoInstructionsUpdatedAt\":", "context debe incluir repoInstructionsUpdatedAt");
            assertContains(ctxResp.body(), "\"handoffUpdatedAt\":", "context debe incluir handoffUpdatedAt");
        }
    }

    public static void test67_httpAskClassifiesCopilotInfraError(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path root = testDir.resolve("http-test67");
        Path home = root.resolve("home");
        Path repo = createGitRepo(root.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, root, "repo", "add", "demo", repo.toString());

        Map<String, String> envQuota = Map.of(
                "FAKE_AGENT_MODE", "fail",
                "FAKE_AGENT_EXIT_CODE", "1",
                "FAKE_AGENT_STDERR", "You have exceeded your monthly quota (Request ID: 8AB8:351295)"
        );
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, root.resolve("srv-quota"), envQuota)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> askResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "text/plain; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("Comprobar cuota"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, askResp.statusCode(), "POST /api/agent/ask debe devolver 202");
            String runId = jsonString(askResp.body(), "runId");

            String outJson = waitAskDone(client, srv.baseUrl, cookie, runId, 10_000L);
            assertEquals("failed", jsonString(outJson, "status"), "status debe ser failed");
            String errMsg = jsonString(outJson, "handoffError");
            assertContains(errMsg, "Copilot: cuota agotada", "handoffError debe clasificar cuota agotada");
            assertContains(errMsg, "You have exceeded your monthly quota (Request ID: 8AB8:351295)",
                    "handoffError debe incluir la linea que caso");
        }

        Map<String, String> envGeneric = Map.of(
                "FAKE_AGENT_MODE", "fail",
                "FAKE_AGENT_EXIT_CODE", "2",
                "FAKE_AGENT_STDERR", "Fallo generico sin patron"
        );
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, root.resolve("srv-generic"), envGeneric)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> askResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "text/plain; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("Fallo normal"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, askResp.statusCode(), "POST /api/agent/ask debe devolver 202");
            String runId = jsonString(askResp.body(), "runId");

            String outJson = waitAskDone(client, srv.baseUrl, cookie, runId, 10_000L);
            assertEquals("failed", jsonString(outJson, "status"), "status debe ser failed");
            String errMsg = jsonString(outJson, "handoffError");
            assertContains(errMsg, "Fallo generico sin patron", "handoffError debe conservar error tal cual");
            assertNotContains(errMsg, "Copilot:", "handoffError generico no debe llevar prefijo Copilot:");
        }
    }

    public static void r1_c1(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 1. 6 MB a PUT /api/files/write -> 413
            String body6m = "a".repeat(6 * 1024 * 1024);
            HttpResponse<String> put6m = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=big6.txt&force=true"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString(body6m))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(413, put6m.statusCode(), "PUT /api/files/write de 6 MB debe devolver 413");

            // 2. Socket raw con Content-Length: 6291456 sin enviar cuerpo -> 413 inmediato sin bloquear
            RawHttpResponse raw413 = sendRawHttpReadHeadersAndBody(srv.port,
                    "PUT /api/files/write?repo=demo&path=raw6.txt&force=true HTTP/1.1\r\n"
                            + "Host: 127.0.0.1:" + srv.port + "\r\n"
                            + "Cookie: " + cookie + "\r\n"
                            + "Content-Length: 6291456\r\n\r\n");
            assertEquals(413, raw413.statusCode, "PUT raw con Content-Length 6 MB sin cuerpo debe devolver 413: " + raw413.raw);
            assertContains(raw413.raw.toLowerCase(Locale.ROOT), "connection: close",
                    "Respuesta 413 debe incluir Connection: close: " + raw413.raw);

            // 3. 2.5 MB a POST /api/agent/ask -> 413
            String body25m = "b".repeat((5 * 1024 * 1024) / 2);
            HttpResponse<String> ask25m = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString(body25m))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(413, ask25m.statusCode(), "POST /api/agent/ask de 2.5 MB debe devolver 413");

            // 4. 4.5 MB a PUT /api/files/write (creacion + sobrescritura) bajo -Xmx48m -> ambos 200 sin OOM
            int size45 = (9 * 1024 * 1024) / 2;
            String body45a = "x".repeat(size45);
            HttpResponse<String> write1 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=big45.txt&force=true"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString(body45a))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, write1.statusCode(), "PUT /api/files/write de 4.5 MB (creacion) debe devolver 200: " + write1.body());
            assertEquals((long) size45, Files.size(repo.resolve("big45.txt")), "Tamano en disco tras creacion 4.5 MB");
            long mtime1 = jsonLong(write1.body(), "mtime");

            String body45b = "y".repeat(size45);
            HttpResponse<String> write2 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=big45.txt&expectedMtime=" + mtime1))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString(body45b))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, write2.statusCode(), "PUT /api/files/write de 4.5 MB (sobrescritura) debe devolver 200: " + write2.body());
            assertEquals((long) size45, Files.size(repo.resolve("big45.txt")), "Tamano en disco tras sobrescritura 4.5 MB");

            // 5. Fichero existente de 6 MB en disco -> PUT ?force=true rechazado con 400 antes de readAllBytes
            Path existing6 = repo.resolve("existing6.txt");
            byte[] sixMb = new byte[6 * 1024 * 1024];
            java.util.Arrays.fill(sixMb, (byte) 'z');
            Files.write(existing6, sixMb);
            HttpResponse<String> overwrite6 = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=existing6.txt&force=true"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("small"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, overwrite6.statusCode(), "Sobrescribir fichero existente de 6 MB debe devolver 400: " + overwrite6.body());
        }
    }

    public static void r1_b2(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path testClasses = Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of("agent.timeoutSec", "30", "agent.retries", "0"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        Path svcReady = testDir.resolve("svc.ready");
        Path childPidFile = testDir.resolve("agent-child.pid");
        String fakeTaskPrefix = "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";
        String tareas = """
                svc.cmd=%s sleep 30000 --ready-file "%s" --id svc
                svc.kind=service
                """.formatted(fakeTaskPrefix, svcReady.toString().replace("\\", "/"));
        Files.writeString(home.resolve("repos/demo/tareas.properties"), tareas, StandardCharsets.UTF_8);

        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "spawn_sleep",
                "FAKE_AGENT_SLEEP_MS", "30000",
                "FAKE_AGENT_SELF", fakeAgent.toString(),
                "FAKE_AGENT_CHILD_PID_FILE", childPidFile.toString()
        );

        long servicePid = -1L;
        long agentChildPid = -1L;
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> svcRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks/run?repo=demo&task=svc"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, svcRes.statusCode(), "POST /api/tasks/run svc debe dar 202: " + svcRes.body());
            waitForFileExists(svcReady, 5000);
            servicePid = Long.parseLong(Files.readString(svcReady, StandardCharsets.UTF_8).trim());

            HttpResponse<String> askRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&noUpdate=true"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.ofString("sleep")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, askRes.statusCode(), "POST /api/agent/ask debe dar 202: " + askRes.body());
            String runId = jsonString(askRes.body(), "runId");

            pollUntilContains(client, srv.baseUrl + "/api/agent/runs/" + runId + "/output?offset=0",
                    cookie, "SPAWNED_CHILD=", 5000);
            waitForFileExists(childPidFile, 5000);
            agentChildPid = Long.parseLong(Files.readString(childPidFile, StandardCharsets.UTF_8).trim());

            assertTrue(ProcessHandle.of(servicePid).map(ProcessHandle::isAlive).orElse(false),
                    "servicePid debe estar vivo antes de cerrar servidor");
            assertTrue(ProcessHandle.of(agentChildPid).map(ProcessHandle::isAlive).orElse(false),
                    "agentChildPid debe estar vivo antes de cerrar servidor");

            // Cierre limpio SIN destroyForcibly ni matar descendientes desde el test
            srv.process.destroy();
            boolean exited = srv.process.waitFor(5, TimeUnit.SECONDS);
            assertTrue(exited, "El servidor debe terminar limpiamente tras process.destroy()");

            long deadDeadline = System.currentTimeMillis() + 2000L;
            while (System.currentTimeMillis() < deadDeadline
                    && (ProcessHandle.of(servicePid).map(ProcessHandle::isAlive).orElse(false)
                    || ProcessHandle.of(agentChildPid).map(ProcessHandle::isAlive).orElse(false))) {
                Thread.sleep(30);
            }
            assertTrue(!ProcessHandle.of(servicePid).map(ProcessHandle::isAlive).orElse(false),
                    "servicePid " + servicePid + " debe morir al cerrar el servidor limpiamente");
            assertTrue(!ProcessHandle.of(agentChildPid).map(ProcessHandle::isAlive).orElse(false),
                    "agentChildPid " + agentChildPid + " debe morir al cerrar el servidor limpiamente");
        } finally {
            if (servicePid > 0) {
                ProcessHandle.of(servicePid).ifPresent(ProcessHandle::destroyForcibly);
            }
            if (agentChildPid > 0) {
                ProcessHandle.of(agentChildPid).ifPresent(ProcessHandle::destroyForcibly);
            }
        }

        // Unit test sobre TaskRegistry shutdownHook
        Path unitHome = testDir.resolve("unit-home");
        ide.AppConfig cfg = ide.AppConfig.load(unitHome);
        ide.TaskRegistry registry = new ide.TaskRegistry(cfg);
        Path unitReady = testDir.resolve("unit-task.ready");
        Process proc = new ProcessBuilder(
                javaExe, "-cp", testClasses.toString(),
                "FakeTask", "sleep", "30000", "--ready-file", unitReady.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            waitForFileExists(unitReady, 5000);
            ide.TaskRegistry.RunningTask entry = registry.register(
                    "demo", "svc", "service", proc.pid(), ProcessHandle.current().pid(),
                    0, Instant.now(), "FakeTask sleep 30000");
            assertTrue(Files.exists(entry.file()), "Debe existir fichero en running/");

            entry.shutdownHook().run();
            assertTrue(Files.exists(entry.file()),
                    "shutdownHook NO debe borrar el fichero mientras el hijo este vivo");

            proc.destroyForcibly();
            proc.waitFor(2, TimeUnit.SECONDS);

            entry.shutdownHook().run();
            assertTrue(!Files.exists(entry.file()),
                    "shutdownHook SI debe borrar el fichero tras morir el hijo");
            registry.unregister(entry);
        } finally {
            if (proc.isAlive()) {
                proc.destroyForcibly();
            }
        }
    }

    public static void r1_b3(Path testDir) {
        var run = new ide.server.AgentSessionManager.AskRun("run-1", "demo");
        assertTrue(run.requestCancel(), "requestCancel() inicial debe devolver true");
        assertEquals("cancelled", run.status(), "status tras requestCancel");
        assertEquals("SKIPPED", run.handoffStatus(), "handoffStatus tras requestCancel");
        assertTrue(!run.handoffPending(), "handoffPending tras requestCancel debe ser false");
        assertTrue(run.isCancelRequested(), "isCancelRequested debe ser true");

        assertTrue(!run.transition("completed", "PENDING", "", true),
                "transition(completed) tras requestCancel debe devolver false");
        assertTrue(!run.transition("failed", "UPDATE_FAILED", "err", false),
                "transition(failed) tras requestCancel debe devolver false");

        assertEquals("cancelled", run.status(), "status debe permanecer cancelled");
        assertEquals("SKIPPED", run.handoffStatus(), "handoffStatus debe permanecer SKIPPED");
        assertTrue(!run.handoffPending(), "handoffPending debe permanecer false");

        var doneRun = new ide.server.AgentSessionManager.AskRun("run-2", "demo");
        doneRun.markDone();
        assertTrue(!doneRun.requestCancel(), "Tras markDone(), requestCancel() debe devolver false");
    }

    public static void r1_c6(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        // 1. Unit test sobre SystemStatusService + TaskSessionManager
        Path unitHome = testDir.resolve("unit-home");
        ide.AppConfig cfg = ide.AppConfig.load(unitHome);
        ide.TaskRegistry registry = new ide.TaskRegistry(cfg);
        AtomicInteger inspectorCalls = new AtomicInteger(0);
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        ide.server.SystemStatusService statusService = new ide.server.SystemStatusService(
                registry,
                excluded -> {
                    inspectorCalls.incrementAndGet();
                    return List.of();
                },
                clock::get
        );
        ide.server.TaskSessionManager taskManager = new ide.server.TaskSessionManager(
                cfg, registry, new ide.TaskRunner(cfg, registry), statusService);

        statusService.snapshot();
        taskManager.guardianStatus();
        assertEquals(1, inspectorCalls.get(),
                "snapshot() + guardianStatus() dentro de 2s debe hacer exactamente 1 llamada al inspector");

        clock.addAndGet(2_000_000_000L);
        statusService.snapshot();
        taskManager.guardianStatus();
        assertEquals(2, inspectorCalls.get(),
                "Tras avanzar >= 2s debe hacer la 2a llamada al inspector");

        // 2. Test HTTP GET /api/repos con repo borrado en disco
        Path home = testDir.resolve("home");
        Path repoOk = createGitRepo(testDir.resolve("repo-ok"));
        Path repoDeleted = createGitRepo(testDir.resolve("repo-borrado"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "ok", repoOk.toString());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "borrado", repoDeleted.toString());
        deleteTree(repoDeleted);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> reposRes = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/repos"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, reposRes.statusCode(), "GET /api/repos con repo borrado debe dar 200: " + reposRes.body());
            assertContains(reposRes.body(), "\"id\":\"ok\"", "Debe listar repo ok");
            assertContains(reposRes.body(), "\"id\":\"borrado\"", "Debe listar repo borrado");
            assertTrue(Pattern.compile("\"id\":\"borrado\"[^}]*\"branch\":\"\"").matcher(reposRes.body()).find(),
                    "Repo borrado debe tener branch vacio (\"branch\":\"\"): " + reposRes.body());
        }
    }

    // --- Helpers comunes ---

    static final class ServerHandle implements AutoCloseable {
        final Process process;
        final int port;
        final String token;
        final String baseUrl;
        final Path workDir;
        private final StringBuilder outputLog = new StringBuilder();
        private final Thread readerThread;

        ServerHandle(Process process, int port, String token, Path workDir, List<String> initialLines) {
            this.process = process;
            this.port = port;
            this.token = token;
            this.baseUrl = "http://127.0.0.1:" + port;
            this.workDir = workDir;
            for (String l : initialLines) {
                outputLog.append(l).append('\n');
            }
            this.readerThread = Thread.startVirtualThread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        synchronized (outputLog) {
                            outputLog.append(line).append('\n');
                        }
                    }
                } catch (IOException ignored) {
                }
            });
        }

        @Override
        public void close() throws Exception {
            process.destroy();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
            }
            readerThread.join(1000);
        }
    }

    static ServerHandle startServer(
            String javaExe, Path ideClasses, Path home, Path workDir, Map<String, String> extraEnv) throws Exception {
        Files.createDirectories(workDir);
        List<String> cmd = List.of(
                javaExe,
                "-XX:+UseSerialGC",
                "-Xmx48m",
                "-XX:TieredStopAtLevel=1",
                "-XX:ReservedCodeCacheSize=16m",
                "-cp", ideClasses.toString(),
                "ide.Ide",
                "serve"
        );
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        pb.environment().put("IDEFALSO_HOME", home.toAbsolutePath().normalize().toString());
        pb.environment().putAll(extraEnv);
        Process proc = pb.start();

        BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8));
        List<String> lines = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 8_000L;
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive() && !br.ready()) {
                throw new AssertionError("ide serve termino prematuramente (exit=" + proc.exitValue()
                        + "). Salida:\n" + String.join("\n", lines));
            }
            if (br.ready()) {
                String line = br.readLine();
                if (line == null) {
                    break;
                }
                lines.add(line);
                Matcher m = URL_PATTERN.matcher(line);
                if (m.find()) {
                    int port = Integer.parseInt(m.group(1));
                    String token = m.group(2);
                    return new ServerHandle(proc, port, token, workDir, lines);
                }
            } else {
                Thread.sleep(20);
            }
        }
        proc.destroyForcibly();
        throw new AssertionError("Timeout esperando URL de ide serve. Salida:\n" + String.join("\n", lines));
    }

    static String authenticateCookie(ServerHandle srv) throws Exception {
        HttpClient noRedirect = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> resp = noRedirect.send(
                HttpRequest.newBuilder(URI.create(srv.baseUrl + "/?token=" + srv.token)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        String setCookie = resp.headers().firstValue("Set-Cookie")
                .orElseThrow(() -> new AssertionError("Falta Set-Cookie tras autenticar; status=" + resp.statusCode()));
        return setCookie.split(";", 2)[0].trim();
    }

    record RawHttpResponse(int statusCode, String raw) {}

    static RawHttpResponse sendRawHttp(int port, String rawRequest) throws IOException {
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress("127.0.0.1", port), 2000);
            sock.setSoTimeout(3000);
            OutputStream out = sock.getOutputStream();
            out.write(rawRequest.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            byte[] bytes = sock.getInputStream().readAllBytes();
            String raw = new String(bytes, StandardCharsets.UTF_8);
            String firstLine = raw.split("\\R", 2)[0];
            String[] parts = firstLine.split("\\s+");
            int code = parts.length >= 2 ? Integer.parseInt(parts[1]) : -1;
            return new RawHttpResponse(code, raw);
        }
    }

    static RawHttpResponse sendRawHttpReadHeadersAndBody(int port, String rawRequest) throws IOException {
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress("127.0.0.1", port), 2000);
            sock.setSoTimeout(3000);
            OutputStream out = sock.getOutputStream();
            out.write(rawRequest.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = sock.getInputStream();
            ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
            int state = 0;
            while (state < 4) {
                int b = in.read();
                if (b < 0) {
                    break;
                }
                headerBuf.write(b);
                if ((state == 0 || state == 2) && b == '\r') {
                    state++;
                } else if ((state == 1 || state == 3) && b == '\n') {
                    state++;
                } else {
                    state = (b == '\r') ? 1 : 0;
                }
            }
            String headerText = headerBuf.toString(StandardCharsets.ISO_8859_1);
            int contentLength = 0;
            Matcher m = Pattern.compile("(?im)^Content-Length:\\s*(\\d+)\\s*$").matcher(headerText);
            if (m.find()) {
                contentLength = Integer.parseInt(m.group(1));
            }
            byte[] bodyBytes = contentLength > 0 ? in.readNBytes(contentLength) : new byte[0];
            String raw = headerText + new String(bodyBytes, StandardCharsets.UTF_8);
            String firstLine = raw.split("\\R", 2)[0];
            String[] parts = firstLine.split("\\s+");
            int code = parts.length >= 2 ? Integer.parseInt(parts[1]) : -1;
            return new RawHttpResponse(code, raw);
        }
    }

    static InetAddress findNonLoopbackIpv4() throws Exception {
        Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
        while (ifaces.hasMoreElements()) {
            NetworkInterface iface = ifaces.nextElement();
            if (!iface.isUp() || iface.isLoopback()) {
                continue;
            }
            Enumeration<InetAddress> addrs = iface.getInetAddresses();
            while (addrs.hasMoreElements()) {
                InetAddress addr = addrs.nextElement();
                if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                    return addr;
                }
            }
        }
        return null;
    }

    static void setupFakeAgentHome(Path home, String javaExe, Path fakeAgent, Map<String, String> overrides)
            throws IOException {
        Files.createDirectories(home);
        Properties p = new Properties();
        p.setProperty("agent.command", fakeAgentCommand(javaExe, fakeAgent));
        p.setProperty("agent.model", "");
        p.setProperty("agent.effort", "");
        p.setProperty("agent.timeoutSec", "10");
        p.setProperty("agent.retries", "0");
        p.setProperty("handoff.model", "");
        p.setProperty("handoff.maxBytes", "12000");
        overrides.forEach(p::setProperty);
        try (var w = Files.newBufferedWriter(home.resolve("config.properties"), StandardCharsets.UTF_8)) {
            p.store(w, null);
        }
    }

    private static String fakeAgentCommand(String javaExe, Path fakeAgent) {
        String exe = javaExe.replace("\\", "/");
        try {
            var cs = ServerHttpTests.class.getProtectionDomain().getCodeSource();
            if (cs != null && cs.getLocation() != null) {
                Path codeLoc = Path.of(cs.getLocation().toURI());
                if (Files.isDirectory(codeLoc) && Files.isRegularFile(codeLoc.resolve("FakeAgent.class"))) {
                    return "\"" + exe + "\" -cp \"" + codeLoc.toString().replace("\\", "/") + "\" FakeAgent";
                }
            }
        } catch (Exception ignored) {
        }
        return "\"" + exe + "\" \"" + fakeAgent.toString().replace("\\", "/") + "\"";
    }

    static Path createGitRepo(Path repoDir) throws Exception {
        Files.createDirectories(repoDir);
        runSimple(repoDir, "git", "init", "-q");
        runSimple(repoDir, "git", "config", "user.email", "test@example.com");
        runSimple(repoDir, "git", "config", "user.name", "Test User");
        Files.writeString(repoDir.resolve("README.md"), "# Demo\n", StandardCharsets.UTF_8);
        runSimple(repoDir, "git", "add", "README.md");
        runSimple(repoDir, "git", "commit", "-q", "-m", "init");
        return repoDir;
    }

    static String runCli(String javaExe, Path ideClasses, Path home, Path workDir, String... args)
            throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        cmd.add("-XX:+UseSerialGC");
        cmd.add("-Xmx96m");
        cmd.add("-cp");
        cmd.add(ideClasses.toString());
        cmd.add("ide.Ide");
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        pb.environment().put("IDEFALSO_HOME", home.toAbsolutePath().normalize().toString());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc = p.waitFor();
        if (rc != 0) {
            throw new AssertionError("CLI fallo (" + String.join(" ", args) + "): exit=" + rc + "\n" + out);
        }
        return out;
    }

    static String runSimple(Path cwd, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc = p.waitFor();
        if (rc != 0) {
            throw new AssertionError("Comando fallo (" + String.join(" ", cmd) + "): " + out);
        }
        return out;
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    static long jsonLong(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\":(-?\\d+)").matcher(json);
        assertTrue(m.find(), "Falta campo numerico '" + field + "' en JSON: " + json);
        return Long.parseLong(m.group(1));
    }

    static String jsonString(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        assertTrue(m.find(), "Falta campo string '" + field + "' en JSON: " + json);
        return m.group(1)
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\");
    }

    static boolean jsonBool(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\":(true|false)").matcher(json);
        assertTrue(m.find(), "Falta campo booleano '" + field + "' en JSON: " + json);
        return Boolean.parseBoolean(m.group(1));
    }

    static void waitForFileExists(Path file, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (Files.exists(file)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timeout esperando fichero: " + file);
    }

    static String pollUntilContains(
            HttpClient client, String url, String cookie, String needle, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = client.send(
                    HttpRequest.newBuilder(URI.create(url)).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, resp.statusCode(), "poll GET " + url);
            last = resp.body();
            if (last.contains(needle)) {
                return last;
            }
            Thread.sleep(30);
        }
        throw new AssertionError("Timeout esperando '" + needle + "' en " + url + ". Ultima resp:\n" + last);
    }

    static String waitAskDone(HttpClient client, String baseUrl, String cookie, String runId, long timeoutMs)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/agent/runs/" + runId + "/output?offset=0"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, resp.statusCode(), "waitAskDone GET");
            last = resp.body();
            if (jsonBool(last, "done")) {
                return last;
            }
            Thread.sleep(40);
        }
        throw new AssertionError("Timeout esperando fin de ask " + runId + ". Ultima resp:\n" + last);
    }

    static String waitTaskDoneWithTail(
            HttpClient client, String baseUrl, String cookie, String runId, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        long cursor = 0L;
        StringBuilder acc = new StringBuilder();
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = client.send(
                    HttpRequest.newBuilder(URI.create(
                                    baseUrl + "/api/tasks/runs/" + runId + "/output?offset=" + cursor))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, resp.statusCode(), "GET task output");
            last = resp.body();
            acc.append(jsonString(last, "text"));
            cursor = jsonLong(last, "nextOffset");
            if (jsonBool(last, "done") && !jsonBool(last, "hasMore")) {
                assertEquals(0L, jsonLong(last, "exitCode"), "exitCode de tarea " + runId + " debe ser 0: " + last);
                return acc.toString();
            }
            Thread.sleep(40);
        }
        throw new AssertionError("Timeout esperando fin de tarea " + runId + ". Ultima resp:\n" + last);
    }

    static long extractSeqTs(List<String> lines, String prefix) {
        for (String line : lines) {
            if (line.startsWith(prefix)) {
                return Long.parseLong(line.substring(prefix.length()).trim());
            }
        }
        throw new AssertionError("Falta '" + prefix + "' en log: " + lines);
    }

    static int findFreePort() throws IOException {
        try (java.net.ServerSocket ss = new java.net.ServerSocket()) {
            ss.setReuseAddress(false);
            ss.bind(new InetSocketAddress(0));
            return ss.getLocalPort();
        }
    }

    private static void runBenchmark(
            Path workspace, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path benchRoot = workspace.resolve(".test-home/server-bench");
        deleteTree(benchRoot);
        Files.createDirectories(benchRoot);

        Path home = benchRoot.resolve("home");
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());

        Path demoRepo = benchRoot.resolve("demo-repo");
        copyTree(workspace.resolve("tests/fixtures/demo-repo"), demoRepo);
        createGitRepo(demoRepo);

        Path navRepo = benchRoot.resolve("nav-repo");
        copyTree(workspace.resolve("tests/fixtures/nav-repo"), navRepo);
        createGitRepo(navRepo);

        Path synthRepo = benchRoot.resolve("synth3000");
        Files.createDirectories(synthRepo);
        for (int p = 0; p < 30; p++) {
            Path pkgDir = synthRepo.resolve("src/com/bench/p" + p);
            Files.createDirectories(pkgDir);
            for (int c = 0; c < 100; c++) {
                String cls = "Class_" + p + "_" + c;
                String code = "package com.bench.p" + p + ";\n"
                        + "import java.util.List;\n"
                        + "public class " + cls + " {\n"
                        + "    private String name;\n"
                        + "    public String getName() { return name; }\n"
                        + "    public int compute(int a, int b) { return a + b; }\n"
                        + "    public List<String> tags() { return List.of(name); }\n"
                        + "}\n";
                Files.writeString(pkgDir.resolve(cls + ".java"), code, StandardCharsets.UTF_8);
            }
        }
        createGitRepo(synthRepo);

        runCli(javaExe, ideClasses, home, benchRoot, "repo", "add", "demo", demoRepo.toString());
        runCli(javaExe, ideClasses, home, benchRoot, "repo", "add", "nav", navRepo.toString());
        runCli(javaExe, ideClasses, home, benchRoot, "repo", "add", "synth3000", synthRepo.toString());

        Path serverWork = benchRoot.resolve("server-cwd");
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, serverWork, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            long tIndex0 = System.nanoTime();
            HttpResponse<String> indexResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/nav/symbols?repo=synth3000&q=Class_15_50"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            long indexMs = (System.nanoTime() - tIndex0) / 1_000_000L;
            assertEquals(200, indexResp.statusCode(), "Indexado synth3000 debe dar 200");
            assertContains(indexResp.body(), "com.bench.p15.Class_15_50", "Debe encontrar Class_15_50");

            List<String> paths = List.of(
                    "/api/repos",
                    "/api/files/tree?repo=synth3000",
                    "/api/files/read?repo=synth3000&path=src/com/bench/p15/Class_15_50.java",
                    "/api/files/search?repo=nav&mode=name&q=Order",
                    "/api/files/search?repo=demo&mode=text&q=Order",
                    "/api/nav/outline?repo=nav&file=src/com/acme/model/Order.java",
                    "/api/nav/definition?repo=nav&file=src/com/acme/service/OrderService.java&line=45&column=15",
                    "/api/nav/symbols?repo=synth3000&q=compute",
                    "/api/nav/usages?repo=nav&name=Order",
                    "/api/agent/context?repo=demo",
                    "/api/tasks?repo=demo",
                    "/api/guardian/status",
                    "/api/guardian/port?port=39876",
                    "/api/status"
            );

            long tReq0 = System.nanoTime();
            for (int i = 0; i < 200; i++) {
                String path = paths.get(i % paths.size());
                HttpResponse<String> r = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + path))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, r.statusCode(), "Peticion #" + i + " (" + path + ") debe dar 200");
            }
            long reqMs = (System.nanoTime() - tReq0) / 1_000_000L;

            long pid = srv.process.pid();
            long vmRssKb = readProcStatusKb(pid, "VmRSS:");
            long vmHwmKb = readProcStatusKb(pid, "VmHWM:");
            double rssMb = vmRssKb / 1024.0;
            double hwmMb = vmHwmKb / 1024.0;

            System.out.printf(Locale.ROOT,
                    "BENCHMARK_SERVER: pid=%d indexMs=%d req200Ms=%d VmRSS=%d kB (%.2f MB) VmHWM=%d kB (%.2f MB)%n",
                    pid, indexMs, reqMs, vmRssKb, rssMb, vmHwmKb, hwmMb);
            assertTrue(rssMb < 150.0, "VmRSS debe ser < 150 MB, fue " + rssMb);
            assertTrue(hwmMb < 150.0, "VmHWM debe ser < 150 MB, fue " + hwmMb);
        } finally {
            deleteTree(benchRoot);
        }
    }

    private static long readProcStatusKb(long pid, String fieldPrefix) throws IOException {
        Path status = Path.of("/proc", Long.toString(pid), "status");
        for (String line : Files.readAllLines(status, StandardCharsets.UTF_8)) {
            if (line.startsWith(fieldPrefix)) {
                String num = line.substring(fieldPrefix.length()).replace("kB", "").trim();
                return Long.parseLong(num);
            }
        }
        throw new AssertionError("No se encontro " + fieldPrefix + " en " + status);
    }

    private static void copyTree(Path src, Path dst) throws IOException {
        try (var walk = Files.walk(src)) {
            for (Path p : walk.toList()) {
                Path target = dst.resolve(src.relativize(p));
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | esperado=" + expected + " actual=" + actual);
        }
    }

    static void assertContains(String haystack, String needle, String msg) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError(msg + " | falta '" + needle + "' en:\n" + haystack);
        }
    }

    static void assertNotContains(String haystack, String needle, String msg) {
        if (haystack != null && haystack.contains(needle)) {
            throw new AssertionError(msg + " | no debia contener '" + needle + "' en:\n" + haystack);
        }
    }
}
