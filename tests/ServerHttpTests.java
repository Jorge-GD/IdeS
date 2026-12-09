import ide.pr.XlsxReader;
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
            case "fase1_http" -> fase1_http(testDir, javaExe, ideClasses, fakeAgent);
            case "fase2_http" -> fase2_http(testDir, javaExe, ideClasses, fakeAgent);
            case "foto_51_http" -> foto_51_http(testDir, javaExe, ideClasses, fakeAgent);
            case "veredicto_52_http" -> veredicto_52_http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "veredicto_persistencia_52" -> veredicto_persistencia_52(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "ventana_v2_failure_paths" -> ventana_v2_failure_paths(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "ventana_w1_w3_w5_http" -> ventana_w1_w3_w5_http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent, workspace);
            case "ventana_w2_external_maven_wait" -> ventana_w2_external_maven_wait(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "pr1_prepush_http" -> pr1_prepush_http(testDir, javaExe, ideClasses, fakeAgent);
            case "pr2_checks_http" -> testPr2ChecksHttp(testDir, javaExe, ideClasses, fakeAgent);
            case "pr1b_envio_http" -> testPr1bEnvioHttp(testDir, javaExe, ideClasses, fakeAgent);
            case "pr3_sonar_http" -> testPr3SonarHttp(testDir, javaExe, ideClasses, fakeAgent);
            case "pr3_sonar_memoria_http" -> testPr3SonarMemoriaHttp(testDir, javaExe, ideClasses, fakeAgent);
            case "c4_medir_ventana" -> c4MedirVentana(testDir, javaExe, ideClasses, fakeAgent);
            case "a1c_http" -> a1cHttp(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent, workspace);
            case "a1c_exclusion_http" -> a1cExclusionHttp(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "a1c_noejecutado_http" -> a1cNoEjecutadoHttp(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "c2_http" -> c2Http(testDir, javaExe, ideClasses, fakeAgent);
            case "x1_x2_http" -> x1x2Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "q6_http" -> q6Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "c7_http" -> c7Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "r51_http" -> r51Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "r57_http" -> r57Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "r58_http" -> r58Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "r56_http" -> r56Http(testDir, javaExe, ideClasses, fakeAgent);
            case "r53_http" -> r53Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
            case "o1_http" -> o1Http(testDir, javaExe, ideClasses,
                    Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI()), fakeAgent);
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
        Process p = startCli(javaExe, ideClasses, home, workDir, Map.of(), args);
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc = p.waitFor();
        if (rc != 0) {
            throw new AssertionError("CLI fallo (" + String.join(" ", args) + "): exit=" + rc + "\n" + out);
        }
        return out;
    }

    /** Lanza la CLI con la memoria del lanzador y su salida (stdout y stderr juntos) por getInputStream. */
    static Process startCli(String javaExe, Path ideClasses, Path home, Path workDir, Map<String, String> env,
            String... args) throws Exception {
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
        pb.environment().putAll(env);
        pb.redirectErrorStream(true);
        return pb.start();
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

    public static void fase1_http(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        Files.createDirectories(home.resolve("skills"));
        Files.writeString(home.resolve("skills/propia.md"), "# Skill Propia\nInstruccion de prueba\n", StandardCharsets.UTF_8);
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 1. Cabeceras defensivas C4 en GET /
            HttpResponse<String> htmlResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, htmlResp.statusCode(), "GET / debe devolver 200");
            assertEquals("DENY", htmlResp.headers().firstValue("X-Frame-Options").orElse(""), "X-Frame-Options DENY");
            assertEquals("no-referrer", htmlResp.headers().firstValue("Referrer-Policy").orElse(""), "Referrer-Policy");
            assertContains(htmlResp.headers().firstValue("Content-Security-Policy").orElse(""),
                    "frame-ancestors 'none'", "CSP frame-ancestors");

            // Query > 64 params -> 400
            StringBuilder manyParams = new StringBuilder();
            for (int i = 0; i < 66; i++) {
                if (i > 0) manyParams.append('&');
                manyParams.append("k").append(i).append("=1");
            }
            HttpResponse<String> tooManyResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/repos?" + manyParams))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, tooManyResp.statusCode(), ">64 params query debe devolver 400");

            // runId con %2F codificado -> 400
            HttpResponse<String> badRunIdResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/a%2Fb/output"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badRunIdResp.statusCode(), "runId con %2F debe devolver 400");

            // 2. Web assets divididos (401 sin cookie, 200 con cookie)
            for (String jsAsset : List.of("/web/editor.js", "/web/agent.js", "/web/palette.js")) {
                HttpResponse<String> noAuth = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + jsAsset)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(401, noAuth.statusCode(), jsAsset + " sin cookie debe devolver 401");
                HttpResponse<String> okAsset = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + jsAsset))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, okAsset.statusCode(), jsAsset + " con cookie debe devolver 200");
            }

            // 3. C8: writeFile sobre fichero borrado en disco con expectedMtime > 0 -> 409; force=true -> 200
            HttpResponse<String> createResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=TempNote.txt"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("hola\n", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, createResp.statusCode(), "creacion inicial de TempNote.txt");
            HttpResponse<String> readResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/read?repo=demo&path=TempNote.txt"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, readResp.statusCode(), "lectura TempNote.txt");
            Matcher mtimeMatch = Pattern.compile("\"mtime\":(\\d+)").matcher(readResp.body());
            assertTrue(mtimeMatch.find(), "debe traer mtime");
            String mtime = mtimeMatch.group(1);

            Files.deleteIfExists(repo.resolve("TempNote.txt"));
            HttpResponse<String> deletedConflict = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=TempNote.txt&expectedMtime=" + mtime))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("nuevo\n", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(409, deletedConflict.statusCode(), "fichero borrado con expectedMtime debe dar 409");
            assertContains(deletedConflict.body(), "\"actualMtime\":0", "409 por borrado debe traer actualMtime=0");

            HttpResponse<String> forcedResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=TempNote.txt&expectedMtime=" + mtime + "&force=true"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("nuevo\n", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, forcedResp.statusCode(), "force=true debe recrear el fichero");

            // 4. GET /api/skills y GET /api/agent/context
            HttpResponse<String> skillsResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/skills"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, skillsResp.statusCode(), "GET /api/skills");
            assertContains(skillsResp.body(), "\"id\":\"java-arreglar-v2\"", "debe listar skill builtin");
            assertContains(skillsResp.body(), "\"id\":\"propia\"", "debe listar skill de usuario");

            HttpResponse<String> ctxResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/context?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ctxResp.statusCode(), "GET /api/agent/context");
            assertContains(ctxResp.body(), "\"availableEfforts\":[", "context debe incluir availableEfforts");
            assertContains(ctxResp.body(), "\"defaultSkill\":", "context debe incluir defaultSkill");
            assertContains(ctxResp.body(), "\"availableModels\":[]", "sin modelo configurado availableModels debe ser []");

            // 5. POST /api/agent/ask con skill, model y effort
            HttpResponse<String> askResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl
                                    + "/api/agent/ask?repo=demo&skill=java-arreglar-v2&model=mi-modelo&effort=high&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Revisar metodo foo", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, askResp.statusCode(), "POST /api/agent/ask debe devolver 202");
            Matcher runIdMatch = Pattern.compile("\"runId\":\"([^\"]+)\"").matcher(askResp.body());
            assertTrue(runIdMatch.find(), "debe devolver runId");
            String runId = runIdMatch.group(1);

            String outputBody = "";
            for (int i = 0; i < 60; i++) {
                HttpResponse<String> outResp = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/" + runId + "/output?offset=0"))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, outResp.statusCode(), "GET output");
                outputBody = outResp.body();
                if (outputBody.contains("\"done\":true")) {
                    break;
                }
                Thread.sleep(50);
            }
            assertContains(outputBody, "\"done\":true", "ask debe terminar");
            assertContains(outputBody, "\"model\":\"mi-modelo\"", "output debe reflejar model");
            assertContains(outputBody, "\"effort\":\"high\"", "output debe reflejar effort");
            assertContains(outputBody, "\"skill\":\"java-arreglar-v2\"", "output debe reflejar skill");
            assertContains(outputBody, "\"durationMs\":", "output debe incluir durationMs");
            assertContains(outputBody, "Skill activa", "FakeAgent echo debe recibir la skill en el prompt");
            assertContains(outputBody, "--model|mi-modelo", "FakeAgent debe recibir --model");
            assertContains(outputBody, "--reasoning-effort|high", "FakeAgent debe recibir --reasoning-effort");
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

    public static void fase2_http(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Files.createDirectories(repo.resolve("src/main/java/demo"));
        Files.createDirectories(repo.resolve("src/test/java/demo"));
        Files.writeString(repo.resolve("src/main/java/demo/Calc.java"), """
                package demo;
                public class Calc {
                    public int add(int a, int b) {
                        return helper(a + b);
                    }
                    private int helper(int x) {
                        return x * 2;
                    }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("src/test/java/demo/CalcTest.java"), """
                package demo;
                public class CalcTest {
                    void testAdd() {
                        new Calc().add(1, 2);
                    }
                }
                """, StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "git add");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "add java files"), repo, 10_000).exitCode(), "git commit");
        String initialReadme = Files.readString(repo.resolve("README.md"), StandardCharsets.UTF_8);

        Map<String, String> fakeEnv = Map.of(
                "FAKE_AGENT_MODE", "touch_repo_file",
                "FAKE_AGENT_CREATE_FILE", "sub/nuevo.txt"
        );
        setupFakeAgentHome(home, javaExe, fakeAgent, fakeEnv);
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, fakeEnv)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 1. PUT /api/agent/doc + GET /api/agent/context
            HttpResponse<String> docTasks = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/doc?repo=demo&kind=tasks"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("build.cmd=echo ok\n", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, docTasks.statusCode(), "PUT /api/agent/doc tasks");
            HttpResponse<String> ctxResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/context?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ctxResp.statusCode(), "GET /api/agent/context");
            assertContains(ctxResp.body(), "build.cmd=echo ok", "context debe incluir tasksContent");

            HttpResponse<String> badHandoff = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/doc?repo=demo&kind=handoff"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("## Incompleto\n", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badHandoff.statusCode(), "handoff invalido debe devolver 400");

            // 2. PUT /api/files/write + DELETE /api/files/delete + 403 .git/HEAD
            HttpResponse<String> wr = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/write?repo=demo&path=TempDel.txt"))
                            .header("Cookie", cookie)
                            .PUT(HttpRequest.BodyPublishers.ofString("hola\n", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, wr.statusCode(), "crear TempDel.txt");
            HttpResponse<String> del = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/delete?repo=demo&path=TempDel.txt"))
                            .header("Cookie", cookie).DELETE().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, del.statusCode(), "DELETE /api/files/delete");
            assertTrue(!Files.exists(repo.resolve("TempDel.txt")), "TempDel.txt debe haberse borrado");
            HttpResponse<String> delGit = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/delete?repo=demo&path=.git/HEAD"))
                            .header("Cookie", cookie).DELETE().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(403, delGit.statusCode(), "DELETE .git/HEAD debe devolver 403");

            // 3. GET /api/nav/mapa (neighborhood & path)
            HttpResponse<String> mapaN = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/nav/mapa?repo=demo&file=src/main/java/demo/Calc.java&line=4"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, mapaN.statusCode(), "GET /api/nav/mapa por file+line");
            assertContains(mapaN.body(), "Calc.helper", "vecindario debe incluir Calc.helper");
            assertContains(mapaN.body(), "CalcTest", "vecindario debe incluir CalcTest");

            HttpResponse<String> mapaP = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/nav/mapa?repo=demo&from=Calc.add&to=Calc.helper"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, mapaP.statusCode(), "GET /api/nav/mapa path");
            assertContains(mapaP.body(), "\"found\":true", "camino debe encontrarse");

            // 4. POST /api/agent/ask?write=true -> snapshot automatico -> status/diff/discard
            HttpResponse<String> ask = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&write=true&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("Toca README y crea sub/nuevo.txt", StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, ask.statusCode(), "ask write=true");
            String runId = jsonString(ask.body(), "runId");
            long deadline = System.currentTimeMillis() + 15_000L;
            String outBody = "";
            while (System.currentTimeMillis() < deadline) {
                HttpResponse<String> out = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/" + runId + "/output"))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                outBody = out.body();
                if (outBody.contains("\"done\":true")) {
                    break;
                }
                Thread.sleep(100);
            }
            assertContains(outBody, "\"done\":true", "ask debe terminar");
            assertTrue(Files.exists(repo.resolve("sub/nuevo.txt")), "FakeAgent debe haber creado sub/nuevo.txt");

            HttpResponse<String> gitSt = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/status?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, gitSt.statusCode(), "GET /api/git/status");
            assertContains(gitSt.body(), "\"hasSnapshot\":true", "snapshot automatico activo");
            assertContains(gitSt.body(), "sub/nuevo.txt", "git status debe listar sub/nuevo.txt");

            HttpResponse<String> gitDiff = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/diff?repo=demo&path=README.md&mode=snapshot"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, gitDiff.statusCode(), "GET /api/git/diff");
            assertContains(gitDiff.body(), "Modificado por FakeAgent", "diff debe mostrar cambio del agente");

            HttpResponse<String> gitDisc = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, gitDisc.statusCode(), "POST /api/git/discard");
            assertEquals(initialReadme, Files.readString(repo.resolve("README.md"), StandardCharsets.UTF_8),
                    "discard debe restaurar README.md");
            assertTrue(!Files.exists(repo.resolve("sub/nuevo.txt")), "discard debe borrar sub/nuevo.txt");

            // 5. POST /api/git/snapshot + POST /api/git/accept
            HttpResponse<String> snap = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/snapshot?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, snap.statusCode(), "POST /api/git/snapshot");
            HttpResponse<String> acc = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/accept?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, acc.statusCode(), "POST /api/git/accept");
        }
    }

    public static void foto_51_http(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        // T1: ventana --write + descartar todo -> identico, agente/ no existe
        {
            Path home = testDir.resolve("t1-home");
            Path repo = createContrato51Repo(testDir.resolve("t1-repo"));
            String before = snapshotEstado51(repo);
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "foto_51_mutate");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar repo");
                assertTrue(Files.exists(repo.resolve("agente/nuevo.txt")), "T1 agente debio crear agente/nuevo.txt");

                HttpResponse<String> disc = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, disc.statusCode(), "T1 discard todo -> 200");
                assertTrue(!Files.exists(repo.resolve("agente")), "T1 agente/ no debe existir tras discard");
                assertEquals(before, snapshotEstado51(repo), "T1 repo debe quedar identico a la foto");
            }
        }

        // T3: descartar solo a.txt -> a.txt como en la foto, el resto como lo dejo el agente
        {
            Path home = testDir.resolve("t3-home");
            Path repo = createContrato51Repo(testDir.resolve("t3-repo"));
            String aBefore = Files.readString(repo.resolve("a.txt"), StandardCharsets.UTF_8);
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "foto_51_mutate");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar repo");
                HttpResponse<String> disc = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo&path=a.txt"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, disc.statusCode(), "T3 discard a.txt -> 200");
                assertEquals(aBefore, Files.readString(repo.resolve("a.txt"), StandardCharsets.UTF_8),
                        "T3 a.txt debe restaurarse");
                assertTrue(Files.exists(repo.resolve("agente/nuevo.txt")),
                        "T3 agente/nuevo.txt debe seguir existiendo");
            }
        }

        // T4: foto con un servidor, se para, arranca otro con el mismo IDEFALSO_HOME y se descarta todo
        {
            Path home = testDir.resolve("t4-home");
            Path repo = createContrato51Repo(testDir.resolve("t4-repo"));
            String before = snapshotEstado51(repo);
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "foto_51_mutate");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv1 = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv1);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv1.baseUrl, cookie, "demo", "Mutar repo");
            }
            try (ServerHandle srv2 = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv2);
                HttpClient client = HttpClient.newHttpClient();
                HttpResponse<String> disc = client.send(
                        HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/git/discard?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, disc.statusCode(), "T4 discard tras reinicio -> 200");
                assertEquals(before, snapshotEstado51(repo), "T4 repo debe quedar identico tras reinicio");
            }
        }

        // T5: sin foto -> POST /api/git/discard devuelve 409 y ningun SHA cambia
        {
            Path home = testDir.resolve("t5-home");
            Path repo = createContrato51Repo(testDir.resolve("t5-repo"));
            String before = snapshotEstado51(repo);
            setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                HttpResponse<String> discFile = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo&path=a.txt"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(409, discFile.statusCode(), "T5 sin foto discard fichero debe devolver 409");
                HttpResponse<String> discAll = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(409, discAll.statusCode(), "T5 sin foto discard todo debe devolver 409");
                assertEquals(before, snapshotEstado51(repo), "T5 ningun SHA debe cambiar");
            }
        }

        // T9: aceptar a.txt y descartar todo -> a.txt como lo dejo el agente, resto identico
        {
            Path home = testDir.resolve("t9-home");
            Path repo = createContrato51Repo(testDir.resolve("t9-repo"));
            String beforeStatus = snapshotEstado51(repo);
            String bBefore = Files.readString(repo.resolve("b.txt"), StandardCharsets.UTF_8);
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "foto_51_mutate");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar repo");

                HttpResponse<String> acc = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/accept?repo=demo&path=a.txt"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, acc.statusCode(), "T9 accept a.txt");
                HttpResponse<String> disc = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, disc.statusCode(), "T9 discard todo");
                assertEquals("agente cambio a\n", Files.readString(repo.resolve("a.txt"), StandardCharsets.UTF_8),
                        "T9 a.txt debe quedar como lo dejo el agente");
                assertEquals(bBefore, Files.readString(repo.resolve("b.txt"), StandardCharsets.UTF_8),
                        "T9 b.txt debe restaurarse");
                assertTrue(!Files.exists(repo.resolve("c.txt")), "T9 c.txt debe seguir borrado");
                assertTrue(!Files.exists(repo.resolve("agente")), "T9 agente/ debe borrarse");
                assertTrue(!beforeStatus.isEmpty(), "T9 sanity");
            }
        }

        // T10: el agente hace un commit y se descarta todo -> error con los dos SHA, no se toca nada
        {
            Path home = testDir.resolve("t10-home");
            Path repo = createContrato51Repo(testDir.resolve("t10-repo"));
            String headBefore = gitOut(repo, "rev-parse", "HEAD").trim();
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "foto_51_commit");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Commit del agente");
                String headAfter = gitOut(repo, "rev-parse", "HEAD").trim();
                assertTrue(!headBefore.equals(headAfter), "T10 HEAD debe haber cambiado");

                HttpResponse<String> disc = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(409, disc.statusCode(), "T10 HEAD distinto debe devolver 409");
                assertContains(disc.body(), headBefore.substring(0, 7), "T10 debe citar SHA previo");
                assertContains(disc.body(), headAfter.substring(0, 7), "T10 debe citar SHA nuevo");
                assertEquals("commit del agente\n", Files.readString(repo.resolve("a.txt"), StandardCharsets.UTF_8),
                        "T10 no se debe tocar nada");
            }
        }

        // T14 HTTP: descartar fuera del repo, ignorado, inexistente o limpio -> 409 y ningun SHA cambia
        {
            Path home = testDir.resolve("t14-home");
            Path repo = createContrato51Repo(testDir.resolve("t14-repo"));
            Files.writeString(repo.resolve(".gitignore"), "build/\n.env\n", StandardCharsets.UTF_8);
            Files.writeString(repo.resolve("limpio.txt"), "limpio base\n", StandardCharsets.UTF_8);
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", ".gitignore", "limpio.txt"), repo, 10_000).exitCode(), "T14 git add");
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "t14 setup"), repo, 10_000).exitCode(), "T14 git commit");
            Files.writeString(repo.resolve(".env"), "SECRET=123\n", StandardCharsets.UTF_8);
            Path fueraRel = repo.getParent().resolve("fuera.txt");
            Files.writeString(fueraRel, "fuera rel\n", StandardCharsets.UTF_8);
            Path fueraAbs = testDir.resolve("abs/fuera-abs.txt").toAbsolutePath();
            Files.createDirectories(fueraAbs.getParent());
            Files.writeString(fueraAbs, "fuera abs\n", StandardCharsets.UTF_8);

            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "foto_51_mutate");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar repo");
                String afterMutate = snapshotEstado51(repo);
                String envBefore = Files.readString(repo.resolve(".env"), StandardCharsets.UTF_8);
                byte[] buildBefore = Files.readAllBytes(repo.resolve("build/x.class"));
                String fueraRelBefore = Files.readString(fueraRel, StandardCharsets.UTF_8);
                String fueraAbsBefore = Files.readString(fueraAbs, StandardCharsets.UTF_8);

                List<String> badPaths = List.of(
                        "../fuera.txt",
                        fueraAbs.toString(),
                        ".env",
                        "build/x.class",
                        "no-existe.txt",
                        "limpio.txt"
                );
                for (String bp : badPaths) {
                    String q = java.net.URLEncoder.encode(bp, StandardCharsets.UTF_8);
                    HttpResponse<String> disc = client.send(
                            HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo&path=" + q))
                                    .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                            HttpResponse.BodyHandlers.ofString());
                    assertEquals(409, disc.statusCode(), "T14 HTTP discard '" + bp + "' debe devolver 409, body=" + disc.body());
                    assertEquals(afterMutate, snapshotEstado51(repo), "T14 HTTP repo intacto tras '" + bp + "'");
                    assertEquals(envBefore, Files.readString(repo.resolve(".env"), StandardCharsets.UTF_8), "T14 .env intacto");
                    assertTrue(java.util.Arrays.equals(buildBefore, Files.readAllBytes(repo.resolve("build/x.class"))), "T14 build/x.class intacto");
                    assertEquals(fueraRelBefore, Files.readString(fueraRel, StandardCharsets.UTF_8), "T14 fuera.txt intacto");
                    assertEquals(fueraAbsBefore, Files.readString(fueraAbs, StandardCharsets.UTF_8), "T14 fuera-abs.txt intacto");
                }
            }
        }

        // T15 HTTP: agente hace git add -A + descartar todo -> identico (sin AM); fallo de git -> 409 con ruta
        {
            Path home = testDir.resolve("t15-home");
            Path repo = createContrato51Repo(testDir.resolve("t15-repo"));
            String before = snapshotEstado51(repo);
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "foto_51_mutate_and_add");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar y stagear");

                HttpResponse<String> disc = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, disc.statusCode(), "T15 HTTP discard todo -> 200");
                assertEquals(before, snapshotEstado51(repo), "T15 HTTP repo identico tras add -A y discard");
                String st = gitOut(repo, "status", "--porcelain=v1", "-z");
                assertTrue(!st.contains("AM "), "T15 HTTP no debe quedar AM en git status: " + st);

                // Simular fallo de git con .git/index.lock
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar para lock");
                Path indexLock = repo.resolve(".git/index.lock");
                Files.writeString(indexLock, "lock\n", StandardCharsets.UTF_8);
                try {
                    HttpResponse<String> failDisc = client.send(
                            HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/discard?repo=demo"))
                                    .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                            HttpResponse.BodyHandlers.ofString());
                    assertEquals(409, failDisc.statusCode(), "T15 HTTP fallo git debe devolver 409");
                    assertNotContains(failDisc.body(), "Descarte completado", "T15 HTTP no debe decir Descarte completado");
                } finally {
                    Files.deleteIfExists(indexLock);
                }
            }
        }

        // T16 HTTP: dos --write seguidos sin decidir -> segundo devuelve fotoWarning con id de la primera
        {
            Path home = testDir.resolve("t16-home");
            Path repo = createContrato51Repo(testDir.resolve("t16-repo"));
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "no_changes");
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                String ask1Body = runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Primero");
                String id1 = jsonString(ask1Body, "fotoId");
                assertTrue(id1 != null && !id1.isBlank(), "T16 HTTP debe devolver fotoId en ask1: " + ask1Body);

                String ask2Body = runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Segundo");
                String warning2 = jsonString(ask2Body, "fotoWarning");
                assertContains(warning2, "Había cambios sin decidir de la foto " + id1 + ". Descartar ya solo deshace esta ejecución",
                        "T16 HTTP fotoWarning debe avisar con id1=" + id1 + " en: " + ask2Body);
            }
        }
    }

    private static String runAskWriteAndWait(
            HttpClient client, String baseUrl, String cookie, String repoId, String prompt) throws Exception {
        HttpResponse<String> ask = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/agent/ask?repo=" + repoId + "&write=true&noUpdate=true"))
                        .header("Cookie", cookie)
                        .POST(HttpRequest.BodyPublishers.ofString(prompt, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(202, ask.statusCode(), "ask write=true");
        String runId = jsonString(ask.body(), "runId");
        long deadline = System.currentTimeMillis() + 20_000L;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> out = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/agent/runs/" + runId + "/output"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (out.body().contains("\"done\":true")) {
                return ask.body();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Timeout esperando ask write=true");
    }

    public static void veredicto_52_http(
            Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        String fakeTaskPrefix = "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";

        // V11 HTTP: sin foto activa -> POST /api/git/verificar devuelve 409 con "No hay foto activa"
        {
            Path home = testDir.resolve("v11-home");
            Path repo = createGitRepo(testDir.resolve("v11-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "pom.xml"), repo, 10_000).exitCode(), "add pom");
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "pom"), repo, 10_000).exitCode(), "commit pom");
            setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                HttpResponse<String> ver = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(409, ver.statusCode(), "V11 HTTP sin foto debe devolver 409");
                assertContains(ver.body(), "No hay foto activa", "V11 HTTP debe citar No hay foto activa");
            }
        }

        // V1 + V4 + V12 HTTP:
        // - V1: cambia BarTest.java y pom.xml -> GET /api/git/veredicto incluye TOCA_TESTS y TOCA_BUILD
        // - V4: VERDE tras POST /api/git/verificar
        // - V12: editar fichero del delta -> GET /api/git/veredicto marca desactualizado=true
        {
            Path home = testDir.resolve("v1412-home");
            Path repo = createGitRepo(testDir.resolve("v1412-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.createDirectories(repo.resolve("src/test/java"));
            Files.writeString(repo.resolve("src/main/java/Bar.java"), "class Bar {}\n", StandardCharsets.UTF_8);
            Files.writeString(repo.resolve("src/test/java/BarTest.java"), "class BarTest {}\n", StandardCharsets.UTF_8);
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "add");
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "base"), repo, 10_000).exitCode(), "commit");

            Path mutateSpec = testDir.resolve("v1-mutate.spec");
            Files.writeString(mutateSpec, ""
                    + "TEXT pom.xml <project><v>2</v></project>\\n\n"
                    + "TEXT src/test/java/BarTest.java class BarTest { int x = 1; }\\n\n"
                    + "TEXT src/main/java/Bar.java class Bar { int x = 1; }\\n\n", StandardCharsets.UTF_8);

            Path taskSpec = testDir.resolve("v4-task.properties");
            Files.writeString(taskSpec, ""
                    + "exit=0\n"
                    + "xml.TEST-BarTest.xml=<testsuite name=\"BarTest\" tests=\"2\" failures=\"0\" errors=\"0\" skipped=\"0\"><testcase classname=\"BarTest\" name=\"t1\"/><testcase classname=\"BarTest\" name=\"t2\"/></testsuite>\n",
                    StandardCharsets.UTF_8);

            Map<String, String> env = Map.of(
                    "FAKE_AGENT_MODE", "mutate_spec",
                    "FAKE_AGENT_MUTATE_SPEC", mutateSpec.toString());
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
            Files.writeString(home.resolve("repos/demo/tareas.properties"), ""
                    + "test.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\" --args {0}\n"
                    + "test.kind=build\n"
                    + "build.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\"\n"
                    + "build.kind=build\n", StandardCharsets.UTF_8);

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar Bar, BarTest y pom.xml");

                HttpResponse<String> getV1 = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/veredicto?repo=demo"))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, getV1.statusCode(), "V1 GET /api/git/veredicto -> 200");
                assertContains(getV1.body(), "TOCA_TESTS", "V1 HTTP debe incluir TOCA_TESTS");
                assertContains(getV1.body(), "src/test/java/BarTest.java", "V1 HTTP debe citar BarTest.java");
                assertContains(getV1.body(), "TOCA_BUILD", "V1 HTTP debe incluir TOCA_BUILD");
                assertContains(getV1.body(), "pom.xml", "V1 HTTP debe citar pom.xml");

                HttpResponse<String> postVer = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, postVer.statusCode(), "V4 POST /api/git/verificar -> 200, body=" + postVer.body());
                assertContains(postVer.body(), "VERDE", "V4 HTTP debe incluir VERDE");

                // V12: editar un fichero del delta y volver a consultar GET /api/git/veredicto
                Files.writeString(repo.resolve("src/main/java/Bar.java"), "class Bar { int x = 2; }\n", StandardCharsets.UTF_8);
                HttpResponse<String> getV12 = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/veredicto?repo=demo"))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, getV12.statusCode(), "V12 GET /api/git/veredicto -> 200");
                assertContains(getV12.body(), "\"desactualizado\":true", "V12 HTTP debe marcar desactualizado:true: " + getV12.body());
            }
        }

        // V2 + V10 HTTP:
        // - V2: Foo.java sin FooTest -> POST /api/git/verificar devuelve SIN_TESTS
        // - V10: con otro build sujetando jvm.lock y noWait=true -> 409 citando al titular
        {
            Path home = testDir.resolve("v210-home");
            Path repo = createGitRepo(testDir.resolve("v210-repo"));
            Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
            Files.createDirectories(repo.resolve("src/main/java"));
            Files.writeString(repo.resolve("src/main/java/Foo.java"), "class Foo {}\n", StandardCharsets.UTF_8);
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "add");
            assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "base"), repo, 10_000).exitCode(), "commit");

            Path mutateSpec = testDir.resolve("v2-mutate.spec");
            Files.writeString(mutateSpec, "TEXT src/main/java/Foo.java class Foo { int a = 1; }\\n\n", StandardCharsets.UTF_8);
            Path taskSpec = testDir.resolve("v2-task.properties");
            Files.writeString(taskSpec, "exit=0\n", StandardCharsets.UTF_8);
            Path lockReady = testDir.resolve("v10-lock.ready");

            Map<String, String> env = Map.of(
                    "FAKE_AGENT_MODE", "mutate_spec",
                    "FAKE_AGENT_MUTATE_SPEC", mutateSpec.toString());
            setupFakeAgentHome(home, javaExe, fakeAgent, env);
            runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
            Files.writeString(home.resolve("repos/demo/tareas.properties"), ""
                    + "build.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\"\n"
                    + "build.kind=build\n"
                    + "hold.cmd=" + fakeTaskPrefix + " sleep 8000 --ready-file \"" + lockReady.toString().replace("\\", "/") + "\" --id hold\n"
                    + "hold.kind=build\n", StandardCharsets.UTF_8);

            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar Foo");

                HttpResponse<String> v2 = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, v2.statusCode(), "V2 POST /api/git/verificar -> 200 con estado SIN_TESTS");
                assertContains(v2.body(), "SIN_TESTS", "V2 HTTP debe incluir SIN_TESTS");
                assertContains(v2.body(), "SIN_TEST", "V2 HTTP debe incluir aviso SIN_TEST");

                // V10 HTTP: lanzar hold (sujeta jvm.lock) y luego POST /api/git/verificar?noWait=true
                HttpResponse<String> holdStart = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks/run?repo=demo&task=hold"))
                                .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(202, holdStart.statusCode(), "V10 hold start");
                waitForFileExists(lockReady, 8_000);
                try {
                    HttpResponse<String> v10 = client.send(
                            HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo&noWait=true"))
                                    .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                            HttpResponse.BodyHandlers.ofString());
                    assertEquals(409, v10.statusCode(), "V10 HTTP noWait=true con lock debe devolver 409");
                    assertContains(v10.body(), "hold", "V10 HTTP debe citar al titular hold");
                } finally {
                    client.send(
                            HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/tasks/stop?repo=demo&task=hold"))
                                    .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                            HttpResponse.BodyHandlers.ofString());
                }
            }
        }
    }

    public static void veredicto_persistencia_52(
            Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("persist-home");
        Path repo = createGitRepo(testDir.resolve("persist-repo"));
        Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/java"));
        Files.createDirectories(repo.resolve("src/test/java"));
        Files.writeString(repo.resolve("src/main/java/Bar.java"), "class Bar { int x = 1; }\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("src/test/java/BarTest.java"), "class BarTest {}\n", StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "add");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "base"), repo, 10_000).exitCode(), "commit");

        Path mutateSpec = testDir.resolve("persist.spec");
        Files.writeString(mutateSpec,
                "TEXT src/main/java/Bar.java class Bar { int x = 2; }\\n\n"
                        + "TEXT src/test/java/BarTest.java class BarTest { void fail() {} }\\n\n",
                StandardCharsets.UTF_8);
        Path taskSpec = testDir.resolve("persist-task.spec");
        String surefireXml = "<testsuite name=\"BarTest\" tests=\"2\" failures=\"1\" errors=\"0\" skipped=\"0\">"
                + "<testcase classname=\"BarTest\" name=\"fail\">"
                + "<failure message=\"expected &lt;1&gt; but was &lt;2&gt;\"/>"
                + "</testcase>"
                + "</testsuite>";
        Files.writeString(taskSpec,
                "exit=1\nxml.TEST-BarTest.xml=" + surefireXml + "\n",
                StandardCharsets.UTF_8);

        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "mutate_spec",
                "FAKE_AGENT_MUTATE_SPEC", mutateSpec.toString());
        String fakeTaskPrefix = "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";

        setupFakeAgentHome(home, javaExe, fakeAgent, env);
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        Files.writeString(home.resolve("repos/demo/tareas.properties"), ""
                + "test.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\" --args {0}\n"
                + "test.kind=build\n", StandardCharsets.UTF_8);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar Bar y BarTest");

            HttpResponse<String> postVer = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, postVer.statusCode(), "POST /api/git/verificar -> 200");
            assertContains(postVer.body(), "\"status\":\"ROJO\"", "Debe devolver ROJO");
            assertContains(postVer.body(), "BarTest.fail", "Debe incluir failure BarTest.fail");
            assertContains(postVer.body(), "TOCA_TESTS", "Debe incluir warning TOCA_TESTS");

            HttpResponse<String> getVer = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/veredicto?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, getVer.statusCode(), "GET /api/git/veredicto -> 200");
            assertContains(getVer.body(), "\"status\":\"ROJO\"", "GET tras verificar debe mantener ROJO");
            assertContains(getVer.body(), "BarTest.fail", "GET tras verificar debe devolver failures persistidos");
            assertContains(getVer.body(), "expected <1> but was <2>", "GET debe devolver mensaje de failure");
            assertContains(getVer.body(), "TOCA_TESTS", "GET debe devolver warnings persistidos");
        }
    }

    public static void ventana_v2_failure_paths(
            Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("v2-home");
        Path repo = createGitRepo(testDir.resolve("v2-repo"));
        Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/java/com/acme"));
        Files.createDirectories(repo.resolve("src/test/java/com/acme/alpha"));
        Files.createDirectories(repo.resolve("src/test/java/com/acme/beta"));
        Files.writeString(repo.resolve("src/main/java/com/acme/App.java"),
                "package com.acme;\npublic class App { int x = 1; }\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("src/test/java/com/acme/alpha/DupServiceTest.java"),
                "package com.acme.alpha;\npublic class DupServiceTest { static class Nested {} }\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("src/test/java/com/acme/beta/DupServiceTest.java"),
                "package com.acme.beta;\npublic class DupServiceTest {}\n", StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "add");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "base"), repo, 10_000).exitCode(), "commit");

        Path mutateSpec = testDir.resolve("v2-mutate.spec");
        Files.writeString(mutateSpec,
                "TEXT src/main/java/com/acme/App.java package com.acme;\\npublic class App { int x = 2; }\\n\n",
                StandardCharsets.UTF_8);
        Path taskSpec = testDir.resolve("v2-task.spec");
        String surefireXml = "<testsuite name=\"DupServiceTest\" tests=\"2\" failures=\"1\" errors=\"1\" skipped=\"0\">"
                + "<testcase classname=\"com.acme.beta.DupServiceTest\" name=\"testBeta\">"
                + "<failure message=\"DupServiceTest.java:5 boom\"/>"
                + "</testcase>"
                + "<testcase classname=\"com.acme.alpha.DupServiceTest$Nested\" name=\"testNested\">"
                + "<error message=\"npe\"/>"
                + "</testcase>"
                + "</testsuite>";
        Files.writeString(taskSpec,
                "exit=1\nxml.TEST-DupServiceTest.xml=" + surefireXml + "\n",
                StandardCharsets.UTF_8);

        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "mutate_spec",
                "FAKE_AGENT_MUTATE_SPEC", mutateSpec.toString());
        String fakeTaskPrefix = "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";

        setupFakeAgentHome(home, javaExe, fakeAgent, env);
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        Files.writeString(home.resolve("repos/demo/tareas.properties"), ""
                + "test.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\" --args {0}\n"
                + "test.kind=build\n"
                + "compile.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\" --args {0}\n"
                + "compile.kind=build\n", StandardCharsets.UTF_8);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar App");

            HttpResponse<String> postVer = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, postVer.statusCode(), "POST /api/git/verificar -> 200");
            assertContains(postVer.body(), "\"status\":\"ROJO\"", "V2 ROJO");
            assertContains(postVer.body(), "\"failedTests\":2", "V2 failedTests=2");
            assertContains(postVer.body(), "\"file\":\"src/test/java/com/acme/beta/DupServiceTest.java\"",
                    "V2 beta file en POST");
            assertContains(postVer.body(), "\"file\":\"src/test/java/com/acme/alpha/DupServiceTest.java\"",
                    "V2 alpha file en POST");

            HttpResponse<String> getVer = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/veredicto?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, getVer.statusCode(), "GET /api/git/veredicto -> 200");
            assertContains(getVer.body(), "\"file\":\"src/test/java/com/acme/beta/DupServiceTest.java\"",
                    "V2 beta file en GET");
            assertContains(getVer.body(), "\"file\":\"src/test/java/com/acme/alpha/DupServiceTest.java\"",
                    "V2 alpha file en GET");
        }
    }

    public static void ventana_w1_w3_w5_http(
            Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent, Path workspace) throws Exception {
        Path home = testDir.resolve("w-home");
        Path repo = createGitRepo(testDir.resolve("w-repo"));
        Files.writeString(repo.resolve("pom.xml"), "<project>\n  <broken>\n</project>\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/java/org/jsoup/nodes"));
        Files.createDirectories(repo.resolve("src/test/java/org/jsoup/nodes"));
        Files.writeString(repo.resolve("src/main/java/org/jsoup/nodes/Element.java"),
                "package org.jsoup.nodes;\npublic class Element { int x = 1; }\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("src/test/java/org/jsoup/nodes/ReproFallaTest.java"),
                "package org.jsoup.nodes;\npublic class ReproFallaTest {\n  void falla() {\n    // 4\n    // 5\n  }\n  void sinMarco() {}\n}\n",
                StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "add");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "base"), repo, 10_000).exitCode(), "commit");

        Path mutateSpec = testDir.resolve("w-mutate.spec");
        Files.writeString(mutateSpec,
                "TEXT src/main/java/org/jsoup/nodes/Element.java package org.jsoup.nodes;\\npublic class Element { int x = 2; }\\n\n",
                StandardCharsets.UTF_8);
        Path taskSpec = testDir.resolve("w-task.spec");
        String realXml = Files.readString(workspace.resolve("tests/fixtures/surefire/TEST-org.jsoup.nodes.ReproFallaTest.xml"),
                StandardCharsets.UTF_8);
        String twoCasesXml = realXml.replace("</testsuite>",
                "  <testcase name=\"sinMarco\" classname=\"org.jsoup.nodes.ReproFallaTest\" time=\"0.001\">\n"
                        + "    <failure message=\"sin traza\">solo mensaje</failure>\n"
                        + "  </testcase>\n</testsuite>");
        Properties w1Props = new Properties();
        w1Props.setProperty("exit", "1");
        w1Props.setProperty("xml.TEST-org.jsoup.nodes.ReproFallaTest.xml", twoCasesXml);
        try (var w = Files.newBufferedWriter(taskSpec, StandardCharsets.UTF_8)) {
            w1Props.store(w, null);
        }

        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "mutate_spec",
                "FAKE_AGENT_MUTATE_SPEC", mutateSpec.toString());
        String fakeTaskPrefix = "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";

        setupFakeAgentHome(home, javaExe, fakeAgent, env);
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        Files.writeString(home.resolve("repos/demo/tareas.properties"), ""
                + "test.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\" --args {0}\n"
                + "test.kind=build\n"
                + "compile.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\" --args {0}\n"
                + "compile.kind=build\n", StandardCharsets.UTF_8);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar Element");

            // W1: informe real de jsoup -> linea 5; caso sin marco -> linea 1 (y persistido en GET)
            HttpResponse<String> w1Post = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, w1Post.statusCode(), "W1 POST -> 200");
            assertContains(w1Post.body(), "\"status\":\"ROJO\"", "W1 ROJO");
            assertContains(w1Post.body(), "\"file\":\"src/test/java/org/jsoup/nodes/ReproFallaTest.java\"", "W1 file");
            assertContains(w1Post.body(), "\"test\":\"org.jsoup.nodes.ReproFallaTest.falla\",\"message\":\"mensaje de prueba ==> expected: <1> but was: <2>\",\"file\":\"src/test/java/org/jsoup/nodes/ReproFallaTest.java\",\"line\":5",
                    "W1 falla debe llevar line:5");
            assertContains(w1Post.body(), "\"test\":\"org.jsoup.nodes.ReproFallaTest.sinMarco\",\"message\":\"sin traza\",\"file\":\"src/test/java/org/jsoup/nodes/ReproFallaTest.java\",\"line\":1",
                    "W1 sinMarco debe llevar line:1");

            HttpResponse<String> w1Get = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/veredicto?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, w1Get.statusCode(), "W1 GET -> 200");
            assertContains(w1Get.body(), "\"line\":5", "W1 GET mantiene line:5");

            // W3a: XML ilegible sin tiempo agotado -> HTTP 200 FALLO_BUILD con nombre del informe
            Files.deleteIfExists(repo.resolve("target/surefire-reports/TEST-org.jsoup.nodes.ReproFallaTest.xml"));
            Properties w3aProps = new Properties();
            w3aProps.setProperty("exit", "0");
            w3aProps.setProperty("xml.TEST-CortadoTest.xml", "<testsuite><testcase");
            try (var w = Files.newBufferedWriter(taskSpec, StandardCharsets.UTF_8)) {
                w3aProps.store(w, null);
            }
            HttpResponse<String> w3aPost = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, w3aPost.statusCode(), "W3a XML ilegible nunca debe dar 500");
            assertContains(w3aPost.body(), "\"status\":\"FALLO_BUILD\"", "W3a FALLO_BUILD");
            assertContains(w3aPost.body(), "TEST-CortadoTest.xml", "W3a incluye nombre del informe");

            // W5: Non-parseable POM con ruta absoluta -> relativizada a pom.xml y conserva @ line 3, column 10
            Files.deleteIfExists(repo.resolve("target/surefire-reports/TEST-CortadoTest.xml"));
            String absPom = repo.toAbsolutePath().normalize().resolve("pom.xml").toString().replace("\\", "/");
            Properties w5Props = new Properties();
            w5Props.setProperty("exit", "1");
            w5Props.setProperty("stdout", "[ERROR] Some problems were encountered while processing the POMs:\n"
                    + "[FATAL] Non-parseable POM " + absPom
                    + ": end tag name </project> must match the start tag name <broken> from line 2 (position: TEXT seen ...<broken>...)  @ line 3, column 10\n");
            try (var w = Files.newBufferedWriter(taskSpec, StandardCharsets.UTF_8)) {
                w5Props.store(w, null);
            }
            HttpResponse<String> w5Post = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, w5Post.statusCode(), "W5 POST -> 200");
            assertContains(w5Post.body(), "\"status\":\"FALLO_BUILD\"", "W5 FALLO_BUILD");
            assertContains(w5Post.body(), "Non-parseable POM pom.xml:", "W5 relativiza a pom.xml");
            assertContains(w5Post.body(), "@ line 3, column 10", "W5 conserva line 3, column 10");
            assertNotContains(w5Post.body(), absPom, "W5 no debe exponer ruta absoluta del repo");

            HttpResponse<String> pomRead = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/files/read?repo=demo&path=pom.xml"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, pomRead.statusCode(), "W5 pom.xml debe abrirse con 200");
        }

        // W3b: tiempo agotado con XML a medias -> HTTP 200 TIEMPO (con verificar.timeoutSeg=1)
        Properties cfg = new Properties();
        try (var r = Files.newBufferedReader(home.resolve("config.properties"), StandardCharsets.UTF_8)) {
            cfg.load(r);
        }
        cfg.setProperty("verificar.timeoutSeg", "1");
        try (var w = Files.newBufferedWriter(home.resolve("config.properties"), StandardCharsets.UTF_8)) {
            cfg.store(w, null);
        }
        Properties w3bProps = new Properties();
        w3bProps.setProperty("exit", "0");
        w3bProps.setProperty("sleepAfterMs", "4000");
        w3bProps.setProperty("xml.TEST-MitadTest.xml", "<testsuite><testcase");
        try (var w = Files.newBufferedWriter(taskSpec, StandardCharsets.UTF_8)) {
            w3bProps.store(w, null);
        }
        try (ServerHandle srv2 = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv2);
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> w3bPost = client.send(
                    HttpRequest.newBuilder(URI.create(srv2.baseUrl + "/api/git/verificar?repo=demo"))
                            .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, w3bPost.statusCode(), "W3b tiempo agotado con XML a medias nunca debe dar 500");
            assertContains(w3bPost.body(), "\"status\":\"TIEMPO\"", "W3b debe devolver TIEMPO");
        }
    }

    public static void ventana_w2_external_maven_wait(
            Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("w2-home");
        Path repo = createGitRepo(testDir.resolve("w2-repo"));
        Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/java"));
        Files.writeString(repo.resolve("src/main/java/App.java"), "class App { int x = 1; }\n", StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "add");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "base"), repo, 10_000).exitCode(), "commit");

        Path mutateSpec = testDir.resolve("w2-mutate.spec");
        Files.writeString(mutateSpec, "TEXT src/main/java/App.java class App { int x = 2; }\\n\n", StandardCharsets.UTF_8);
        Path taskSpec = testDir.resolve("w2-task.spec");
        Properties okProps = new Properties();
        okProps.setProperty("exit", "0");
        okProps.setProperty("xml.TEST-AppTest.xml",
                "<testsuite name=\"AppTest\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"0\">"
                        + "<testcase classname=\"AppTest\" name=\"ok\"/></testsuite>");
        try (var w = Files.newBufferedWriter(taskSpec, StandardCharsets.UTF_8)) {
            okProps.store(w, null);
        }

        Map<String, String> env = Map.of(
                "FAKE_AGENT_MODE", "mutate_spec",
                "FAKE_AGENT_MUTATE_SPEC", mutateSpec.toString());
        String fakeTaskPrefix = "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";

        setupFakeAgentHome(home, javaExe, fakeAgent, env);
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        Files.writeString(home.resolve("repos/demo/tareas.properties"), ""
                + "compile.cmd=" + fakeTaskPrefix + " surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\"\n"
                + "compile.kind=build\n", StandardCharsets.UTF_8);

        Path extReady = testDir.resolve("ext-w2.ready");
        Process extMaven = new ProcessBuilder(
                javaExe, "-cp", testClasses.toString(), "FakeTask",
                "sleep", "3000", "--ready-file", extReady.toString(),
                "--tag", "org.codehaus.plexus.classworlds.launcher.Launcher")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            long deadline = System.currentTimeMillis() + 8000;
            while (!Files.exists(extReady) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertTrue(Files.exists(extReady), "Maven externo debe arrancar");
            String extPid = Files.readString(extReady, StandardCharsets.UTF_8).trim();

            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            runAskWriteAndWait(client, srv.baseUrl, cookie, "demo", "Mutar App");

            var verifyFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return client.send(
                            HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/git/verificar?repo=demo"))
                                    .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()).build(),
                            HttpResponse.BodyHandlers.ofString());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            Thread.sleep(500);
            assertTrue(!verifyFuture.isDone(), "W2 verificar debe esperar mientras corre el Maven externo");
            HttpResponse<String> guardResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/guardian/status"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, guardResp.statusCode(), "W2 guardian/status -> 200");
            assertContains(guardResp.body(), "\"externalMavenBuilds\":[{\"pid\":" + extPid,
                    "W2 guardian/status debe listar inmediatamente el Maven externo con su PID");

            HttpResponse<String> verResp = verifyFuture.get(15, TimeUnit.SECONDS);
            assertEquals(200, verResp.statusCode(), "W2 tras terminar Maven externo -> 200");
            assertContains(verResp.body(), "\"passed\":true", "W2 completa en VERDE");
        } finally {
            extMaven.destroyForcibly();
        }
    }

    private static Path createContrato51Repo(Path repo) throws Exception {
        Files.createDirectories(repo.resolve("dir"));
        Files.writeString(repo.resolve(".gitignore"), "build/\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("a.txt"), "a base\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("b.txt"), "b base\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("c.txt"), "c base\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("dir/d.txt"), "d base\n", StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "init"), repo, 10_000).exitCode(), "git init");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "config", "user.email", "u@local"), repo, 10_000).exitCode(), "git email");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "config", "user.name", "User"), repo, 10_000).exitCode(), "git name");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "git add");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "init"), repo, 10_000).exitCode(), "git commit");

        Files.writeString(repo.resolve("a.txt"), "a cambiado usuario\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("b.txt"), "b staged usuario\n", StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "b.txt"), repo, 10_000).exitCode(), "git add b.txt");
        Files.deleteIfExists(repo.resolve("c.txt"));
        byte[] bin = new byte[1024 * 1024];
        new java.util.Random(42L).nextBytes(bin);
        Files.write(repo.resolve("nuevo-usuario.bin"), bin);
        Files.createDirectories(repo.resolve("con espacio"));
        Files.writeString(repo.resolve("con espacio/ñ.txt"), "hola ñ\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("build"));
        Files.write(repo.resolve("build/x.class"), new byte[]{1, 2, 3, 4});
        return repo;
    }

    private static String snapshotEstado51(Path repo) throws Exception {
        StringBuilder sb = new StringBuilder();
        var status = ide.ExternalProcess.run(
                List.of("git", "-c", "core.quotepath=false", "status", "--porcelain=v1", "-z", "-uall"),
                repo, 10_000);
        assertEquals(0, status.exitCode(), "git status");
        sb.append("STATUS=").append(java.util.Base64.getEncoder().encodeToString(
                status.stdout().getBytes(StandardCharsets.UTF_8))).append('\n');

        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        List<Path> files;
        try (var walk = Files.walk(repo)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        }
        for (Path f : files) {
            String rel = repo.relativize(f).toString().replace('\\', '/');
            if (rel.equals(".git") || rel.startsWith(".git/") || rel.startsWith("build/")) {
                continue;
            }
            byte[] bytes = Files.readAllBytes(f);
            String hex = java.util.HexFormat.of().formatHex(md.digest(bytes));
            sb.append(rel).append('=').append(hex).append('\n');
        }
        return sb.toString();
    }

    public static void pr1_prepush_http(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        Files.writeString(repo.resolve("pom.xml"), """
                <project>
                  <parent>
                    <groupId>org.example</groupId>
                    <artifactId>demo-parent</artifactId>
                    <version>3.4.0</version>
                  </parent>
                </project>
                """, StandardCharsets.UTF_8);
        Path prProps = repo.resolve(".idefalso/pr.properties");
        Files.createDirectories(prProps.getParent());
        Files.writeString(prProps, """
                ramas.protegidas=main,master
                titulo.marca=[scan]
                pom.parent.artefacto=demo-parent
                pom.parent.minimo=4.0.0
                """, StandardCharsets.UTF_8);
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "git add");
        assertEquals(0, ide.ExternalProcess.run(List.of("git", "commit", "-m", "feat: prepush"), repo, 10_000).exitCode(), "git commit");

        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            HttpClient noAuth = HttpClient.newHttpClient();
            HttpResponse<String> unauth = noAuth.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/prepush?repo=demo")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, unauth.statusCode(), "GET /api/pr/prepush sin token debe dar 401");

            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 400 sin repo
            HttpResponse<String> badReq = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/prepush"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badReq.statusCode(), "GET /api/pr/prepush sin repo debe dar 400");

            // 404 repo desconocido
            HttpResponse<String> notFound = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/prepush?repo=desconocido"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(404, notFound.statusCode(), "GET /api/pr/prepush con repo desconocido debe dar 404");

            // 200 con JSON valido (8 checks, ubicacion, tituloPropuesto, cuerpoPropuesto)
            HttpResponse<String> ok = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/prepush?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ok.statusCode(), "GET /api/pr/prepush debe dar 200");
            String body = ok.body();
            assertContains(body, "\"checks\"", "JSON HTTP debe incluir checks");
            assertContains(body, "\"tituloPropuesto\"", "JSON HTTP debe incluir tituloPropuesto");
            assertContains(body, "\"cuerpoPropuesto\"", "JSON HTTP debe incluir cuerpoPropuesto");
            assertContains(body, "\"ubicacion\"", "JSON HTTP debe incluir ubicacion");
            assertContains(body, "pom.xml:5", "JSON HTTP debe incluir ubicacion pom.xml:5 del parent");
            for (String id : List.of("veredicto", "rama", "tests", "cobertura", "puertas", "marcadores", "parent", "titulo")) {
                assertContains(body, "\"id\":\"" + id + "\"", "JSON HTTP debe incluir check " + id);
            }

            // 200 con ?titulo=Sin%20marca -> titulo MAL
            HttpResponse<String> badTitle = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/prepush?repo=demo&titulo=Sin%20marca"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, badTitle.statusCode(), "GET /api/pr/prepush con titulo debe dar 200");
            assertContains(badTitle.body(), "\"id\":\"titulo\",\"estado\":\"MAL\"", "titulo sin marca debe salir MAL");
        }
    }

    private static void testPr2ChecksHttp(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo"));
        gitOut(repo, "checkout", "-b", "feat/pr2-http");
        Path spec = testDir.resolve("gh.spec");
        Files.writeString(spec,
                "pr.view.exit=0\n"
                        + "pr.view.stdout={\"number\":99,\"title\":\"feat\",\"url\":\"https://example.invalid/pr/99\",\"isDraft\":false,\"baseRefName\":\"main\",\"state\":\"OPEN\"}\n"
                        + "pr.checks.exit=0\n"
                        + "pr.checks.stdout=[{\"name\":\"ok-check\",\"state\":\"COMPLETED\",\"bucket\":\"pass\",\"workflow\":\"CI\",\"link\":\"\"},{\"name\":\"bad-check\",\"state\":\"COMPLETED\",\"bucket\":\"fail\",\"workflow\":\"CI\",\"link\":\"https://example.invalid/runs/555\"}]\n"
                        + "run.view.exit=0\n"
                        + "run.view.stdout=[ERROR] BUILD FAILURE\n",
                StandardCharsets.UTF_8);

        Path testClasses = Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of(
                "gh.command", "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                        + testClasses.toString().replace("\\", "/") + "\" FakeGh"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir,
                Map.of("FAKE_GH_SPEC", spec.toAbsolutePath().toString()))) {
            HttpResponse<String> unauth = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/checks?repo=demo")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, unauth.statusCode(), "GET /api/pr/checks sin token debe dar 401");

            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            HttpResponse<String> badReq = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/checks"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badReq.statusCode(), "GET /api/pr/checks sin repo debe dar 400");

            HttpResponse<String> notFound = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/checks?repo=desconocido"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(404, notFound.statusCode(), "GET /api/pr/checks repo desconocido debe dar 404");

            HttpResponse<String> ok = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/checks?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ok.statusCode(), "GET /api/pr/checks debe dar 200");
            String body = ok.body();
            assertContains(body, "\"estado\":\"ROJO\"", "estado ROJO");
            int iBad = body.indexOf("\"name\":\"bad-check\"");
            int iOk = body.indexOf("\"name\":\"ok-check\"");
            assertTrue(iBad >= 0 && iOk >= 0 && iBad < iOk, "check rojo primero en JSON HTTP");
            assertContains(body, "BUILD FAILURE", "log filtrado incluido en JSON HTTP");

            // TP6: si gh falla (502), la respuesta es el error legible y no un 500
            Files.writeString(spec, "pr.view.exit=1\npr.view.stderr=HTTP 502: Bad Gateway\n", StandardCharsets.UTF_8);
            HttpResponse<String> caido = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/checks?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, caido.statusCode(), "GET /api/pr/checks con gh caido no debe dar 500: " + caido.body());
            assertContains(caido.body(), "\"ghAvailable\":false", "gh caido: ghAvailable false");
            assertContains(caido.body(), "gh ha fallado:", "gh caido: el error legible");
            assertNotContains(caido.body(), "Error interno", "gh caido: sin Error interno");
        }
    }

    private static void testPr1bEnvioHttp(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path bare = testDir.resolve("bare.git");
        Files.createDirectories(bare);
        gitOut(bare, "init", "--bare", "-b", "main");

        Path repo = createGitRepo(testDir.resolve("repo"));
        gitOut(repo, "branch", "-M", "main");
        gitOut(repo, "remote", "add", "origin", bare.toString());
        gitOut(repo, "push", "-u", "origin", "main");
        gitOut(repo, "checkout", "-b", "feat/pr1b-http");
        Files.writeString(repo.resolve("nuevo.txt"), "hola\n", StandardCharsets.UTF_8);

        Path spec = testDir.resolve("gh.spec");
        Files.writeString(spec,
                "pr.view.exit=1\npr.view.stderr=no pull requests found\n"
                        + "pr.create.exit=0\npr.create.stdout=https://example.invalid/pr/88\n",
                StandardCharsets.UTF_8);
        Path testClasses = Path.of(ServerHttpTests.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of(
                "gh.command", "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                        + testClasses.toString().replace("\\", "/") + "\" FakeGh"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir,
                Map.of("FAKE_GH_SPEC", spec.toAbsolutePath().toString(),
                        "FAKE_AGENT_MODE", "dump_env",
                        "IDEFALSO_TOKEN", "secreto-no-propagar"))) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // 1. GET /api/pr/envio
            HttpResponse<String> envio = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/envio?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, envio.statusCode(), "GET /api/pr/envio debe dar 200");
            assertContains(envio.body(), "nuevo.txt", "envio debe listar fichero pendiente");

            // 2. POST /api/pr/commit
            HttpResponse<String> badCommitResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/commit?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"x\",\"files\":[\".\"]}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, badCommitResp.statusCode(), "POST /api/pr/commit invalido debe dar 200");
            assertContains(badCommitResp.body(), "\"hecho\":false", "commit . debe dar hecho:false");
            assertContains(badCommitResp.body(), "\"motivo\":\"fichero\"", "commit . debe dar motivo:fichero");

            // E2: un borrado que ya esta en el indice (git rm) se commitea por HTTP
            gitOut(repo, "rm", "README.md");
            HttpResponse<String> rmResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/commit?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"borrar readme\",\"files\":[\"README.md\"]}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertContains(rmResp.body(), "\"hecho\":true", "commit de un git rm por HTTP: " + rmResp.body());
            assertContains(gitOut(repo, "log", "-1", "--name-status", "--format=%s"), "D\tREADME.md",
                    "el commit por HTTP lleva el borrado");
            assertContains(gitOut(repo, "status", "--porcelain"), "nuevo.txt", "nuevo.txt sigue pendiente");

            HttpResponse<String> commitResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/commit?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"add nuevo\",\"files\":[\"nuevo.txt\"]}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, commitResp.statusCode(), "POST /api/pr/commit debe dar 200");
            assertContains(commitResp.body(), "\"hecho\":true", "commit hecho");

            String head = gitOut(repo, "rev-parse", "HEAD").trim();

            // 3. POST /api/pr/push
            HttpResponse<String> badPushResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/push?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + head + "\",\"remoto\":\"--force\",\"confirmarMal\":true}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, badPushResp.statusCode(), "POST /api/pr/push remoto invalido debe dar 200");
            assertContains(badPushResp.body(), "\"hecho\":false", "push remoto --force debe dar hecho:false");
            assertContains(badPushResp.body(), "\"motivo\":\"remoto\"", "push remoto --force debe dar motivo:remoto");

            HttpResponse<String> pushResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/push?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + head + "\",\"confirmarMal\":true}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, pushResp.statusCode(), "POST /api/pr/push debe dar 200");
            assertContains(pushResp.body(), "\"hecho\":true", "push hecho");

            // 3b. Tras el primer push, GET /api/pr/envio ya no lista los commits subidos
            HttpResponse<String> envioTrasPush = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/envio?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertContains(envioTrasPush.body(), "\"commitsModo\":\"remoto\"", "tras el push se cuenta frente a la rama del remoto");
            assertContains(envioTrasPush.body(), "\"commits\":[]", "tras el push no sale ningun commit");

            // 4. POST /api/pr/crear
            HttpResponse<String> createResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/crear?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + head + "\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, createResp.statusCode(), "POST /api/pr/crear debe dar 200");
            assertContains(createResp.body(), "\"hecho\":true", "pr crear hecho");

            // 4a. TP6: gh caido (502) -> hecho:false, motivo fallo_gh
            Files.writeString(spec, "pr.view.exit=1\npr.view.stderr=HTTP 502: Bad Gateway\n", StandardCharsets.UTF_8);
            HttpResponse<String> ghCaido = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/crear?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + head + "\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ghCaido.statusCode(), "POST /api/pr/crear con gh caido debe dar 200: " + ghCaido.body());
            assertContains(ghCaido.body(), "\"hecho\":false", "gh caido: hecho:false");
            assertContains(ghCaido.body(), "\"motivo\":\"fallo_gh\"", "gh caido: motivo fallo_gh");
            assertContains(ghCaido.body(), "gh ha fallado:", "gh caido: error legible");

            // 4a2. TP11: la PR de la rama esta fusionada -> se crea la nueva y se dice
            Files.writeString(spec,
                    "pr.view.exit=0\npr.view.stdout={\"number\":87,\"title\":\"vieja\",\"url\":\"https://example.invalid/pr/87\","
                            + "\"isDraft\":false,\"baseRefName\":\"main\",\"state\":\"MERGED\"}\n"
                            + "pr.create.exit=0\npr.create.stdout=https://example.invalid/pr/89\n",
                    StandardCharsets.UTF_8);
            HttpResponse<String> trasFusion = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/crear?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + head + "\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertContains(trasFusion.body(), "\"hecho\":true", "PR fusionada: se crea la nueva: " + trasFusion.body());
            assertContains(trasFusion.body(), "La PR anterior (#87) estaba fusionada", "PR fusionada: lo dice");

            // 4b. POST /api/pr/crear con commit local sin subir -> motivo=sin_subir
            Files.writeString(repo.resolve("sin_subir.txt"), "x\n", StandardCharsets.UTF_8);
            gitOut(repo, "add", "sin_subir.txt");
            gitOut(repo, "commit", "-m", "local sin push");
            String unpushedHead = gitOut(repo, "rev-parse", "HEAD").trim();
            HttpResponse<String> unpushedCreate = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/crear?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + unpushedHead + "\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, unpushedCreate.statusCode(), "POST /api/pr/crear sin subir debe dar 200");
            assertContains(unpushedCreate.body(), "\"hecho\":false", "pr crear sin subir debe dar hecho:false");
            assertContains(unpushedCreate.body(), "\"motivo\":\"sin_subir\"", "motivo sin_subir");
            assertContains(unpushedCreate.body(), "haz push primero", "debe indicar haz push primero");

            // 5. El agente lanzado desde el servidor recibe IDEFALSO_AGENTE=1 y NO recibe el token
            HttpResponse<String> askResp = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ask?repo=demo&write=true&noUpdate=true"))
                            .header("Cookie", cookie)
                            .POST(HttpRequest.BodyPublishers.ofString("dump env"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, askResp.statusCode(), "ask debe dar 202");
            String runId = jsonString(askResp.body(), "runId");
            String outText = waitAskDone(client, srv.baseUrl, cookie, runId, 8000);
            assertContains(outText, "IDEFALSO_AGENTE=1", "agente debe recibir IDEFALSO_AGENTE=1");
            assertNotContains(outText, "secreto-no-propagar", "agente no debe recibir IDEFALSO_TOKEN");
            assertNotContains(outText, srv.token, "agente no debe recibir el token de la ventana");
        }

        // 6. Bajo IDEFALSO_AGENTE=<cualquier valor no vacio> los tres POST de envio se niegan con motivo=agente
        for (String valorAgente : List.of("1", "true")) {
            try (ServerHandle agentSrv = startServer(javaExe, ideClasses, home, testDir,
                    Map.of("IDEFALSO_AGENTE", valorAgente))) {
                String cookie = authenticateCookie(agentSrv);
                HttpClient client = HttpClient.newHttpClient();
                for (String endpoint : List.of(
                        "/api/pr/commit?repo=demo",
                        "/api/pr/push?repo=demo",
                        "/api/pr/crear?repo=demo")) {
                    HttpResponse<String> r = client.send(
                            HttpRequest.newBuilder(URI.create(agentSrv.baseUrl + endpoint))
                                    .header("Cookie", cookie)
                                    .header("Content-Type", "application/json; charset=utf-8")
                                    .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"0000\"}"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
                    assertEquals(200, r.statusCode(), endpoint + " bajo IDEFALSO_AGENTE=" + valorAgente + " debe responder 200 JSON");
                    assertContains(r.body(), "\"hecho\":false", endpoint + " debe dar hecho:false");
                    assertContains(r.body(), "\"motivo\":\"agente\"", endpoint + " debe dar motivo:agente");
                }
            }
        }
    }

    private static void testPr3SonarHttp(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo"));
        Path f = repo.resolve("src/main/java/demo/App.java");
        Files.createDirectories(f.getParent());
        Files.writeString(f, "class App {\n  int x = 1;\n}\n", StandardCharsets.UTF_8);
        gitOut(repo, "add", "src/main/java/demo/App.java");
        gitOut(repo, "commit", "-m", "app");

        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        Path xlsx = testDir.resolve("report.xlsx");
        Pr3SonarTests.writeRealShapeXlsx(xlsx, "2026-12-03",
                List.of(List.of("Rule name", "Count"), List.of("java:S1", "1")),
                List.of(
                        List.of("Severity", "Message", "Language", "Issue Type", "Resource", "Path", "Line Number", "Tags"),
                        List.of("CRITICAL", "Fix bug", "Java", "BUG", "App.java", "src/main/java/demo/App.java", "2L", "")
                ),
                false);
        byte[] bytes = Files.readAllBytes(xlsx);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // Sin cargar aun -> GET /api/sonar da 200 con loaded:false
            HttpResponse<String> beforeGet = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, beforeGet.statusCode(), "GET /api/sonar sin cargar debe dar 200");
            assertContains(beforeGet.body(), "\"loaded\":false", "sin cargar debe devolver loaded:false");

            HttpResponse<String> up = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar/cargar?repo=demo&filename=dir%2Finforme-real.xlsx"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/octet-stream")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, up.statusCode(), "POST /api/sonar/cargar debe dar 200");
            assertContains(up.body(), "\"totalFiltradas\":1", "1 fila filtrada");
            assertContains(up.body(), "\"sourceFile\":\"informe-real.xlsx\"", "sourceFile sanitizado");
            assertTrue(Files.isDirectory(home.resolve("repos/demo/sonar")),
                    "el Excel debe guardarse en IDEFALSO_HOME/repos/demo/sonar");
            assertTrue(!Files.exists(repo.resolve("report.xlsx")), "no debe guardarse dentro del repo");

            // Subir no-zip y DOCTYPE -> 400 y NO pisa el anterior
            HttpResponse<String> badZip = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar/cargar?repo=demo"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/octet-stream")
                            .header("X-Filename", "roto.xlsx")
                            .POST(HttpRequest.BodyPublishers.ofString("esto no es zip"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badZip.statusCode(), "POST /api/sonar/cargar no-zip debe dar 400");
            assertContains(badZip.body(), "roto.xlsx", "error 400 debe nombrar roto.xlsx");
            assertNotContains(badZip.body(), "ultimo.xlsx", "error 400 no debe nombrar ultimo.xlsx");

            Path docXlsx = testDir.resolve("doc.xlsx");
            Pr3SonarTests.writeRealShapeXlsx(docXlsx, "2026-12-03",
                    List.of(List.of("Rule name", "Count")),
                    List.of(List.of("Severity", "Message", "Issue Type", "Path")),
                    true);
            HttpResponse<String> badDoc = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar/cargar?repo=demo&filename=con-doctype.xlsx"))
                            .header("Cookie", cookie)
                            .header("Content-Type", "application/octet-stream")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(Files.readAllBytes(docXlsx)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badDoc.statusCode(), "POST /api/sonar/cargar DOCTYPE debe dar 400");
            assertContains(badDoc.body(), "con-doctype.xlsx: el fichero trae DOCTYPE y no se admite",
                    "error 400 debe dar mensaje literal DOCTYPE");
            assertNotContains(badDoc.body(), "disallow-doctype-decl", "sin texto interno Xerces");

            HttpResponse<String> get = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, get.statusCode(), "GET /api/sonar debe dar 200");
            assertContains(get.body(), "\"totalFiltradas\":1", "informe anterior debe seguir intacto");
            assertContains(get.body(), "\"sourceFile\":\"informe-real.xlsx\"", "nombre del informe anterior intacto");
            assertContains(get.body(), "\"byFile\"", "GET /api/sonar incluye agrupacion por fichero");
            assertContains(get.body(), "\"byFamily\"", "GET /api/sonar incluye agrupacion por familia");

            // R3-2: el nombre elegido es solo texto: con barras o ".." no se usa como ruta
            for (String[] caso : new String[][] {
                    {"..%2F..%2Fx.xlsx", "x.xlsx"},
                    {"..%5C..%5Cy.xlsx", "y.xlsx"},
                    {"informe%20%C3%B1.xlsx", "informe ñ.xlsx"},
            }) {
                HttpResponse<String> raro = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar/cargar?repo=demo&filename=" + caso[0]))
                                .header("Cookie", cookie)
                                .header("Content-Type", "application/octet-stream")
                                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, raro.statusCode(), "POST con nombre " + caso[0]);
                assertContains(raro.body(), "\"sourceFile\":\"" + caso[1] + "\"", "el nombre se enseña tal cual, sin ruta");
                HttpResponse<String> otraVez = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar?repo=demo"))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertContains(otraVez.body(), "\"sourceFile\":\"" + caso[1] + "\"", "el nombre guardado es el mismo");
            }
            try (java.util.stream.Stream<Path> todos = Files.walk(testDir)) {
                List<String> fuera = todos.map(fichero -> fichero.getFileName().toString())
                        .filter(n -> n.equals("x.xlsx") || n.equals("y.xlsx") || n.equals("informe ñ.xlsx")).toList();
                assertEquals(List.of(), fuera, "el nombre elegido nunca se usa como ruta de fichero");
            }
        }
    }

    /** TP5 y C4: con la memoria de la ventana (-Xmx48m, la de startServer) los topes se cumplen y el servidor sigue contestando. */
    private static void testPr3SonarMemoriaHttp(
            Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        // El repo no tiene el fichero del informe: cada fila lleva un motivo largo y la respuesta es lo mas grande posible
        Path repo = createGitRepo(testDir.resolve("repo"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());

        int tope = XlsxReader.MAX_INCIDENTS;
        String topeTexto = String.format(java.util.Locale.GERMANY, "%,d", tope);
        Path justo = testDir.resolve("sonar-" + tope + ".xlsx");
        Pr3SonarTests.writeBigXlsx(justo, tope, "src/main/java/demo/App.java", 10, false, Pr3SonarTests.FILA_REAL_MENSAJE);
        Path pasado = testDir.resolve("sonar-" + (tope + 1) + ".xlsx");
        Pr3SonarTests.writeBigXlsx(pasado, tope + 1, "src/main/java/demo/App.java", 10, false, Pr3SonarTests.FILA_REAL_MENSAJE);
        Path gordo = testDir.resolve("gordo.xlsx");
        Pr3SonarTests.writeXlsxWithHugeString(gordo, 60L * 1024L * 1024L);

        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build();

            HttpResponse<String> ok = sonarPost(client, srv, cookie, justo, "sonar-" + tope + ".xlsx");
            assertEquals(200, ok.statusCode(), topeTexto + " incidencias por la ventana: " + abbreviate(ok.body()));
            assertContains(ok.body(), "\"totalLeidas\":" + tope, "las " + topeTexto + " incidencias leidas por la ventana");

            long t0 = System.nanoTime();
            HttpResponse<String> rows = sonarPost(client, srv, cookie, pasado, "sonar-" + (tope + 1) + ".xlsx");
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertEquals(400, rows.statusCode(), "una incidencia mas que el tope por la ventana: " + abbreviate(rows.body()));
            assertContains(rows.body(), topeTexto + " incidencias", "dice el tope de incidencias");
            assertNotContains(rows.body(), "OutOfMemory", "sin traza en la respuesta");
            assertTrue(ms < 5_000, "una incidencia mas que el tope se rechaza en menos de 5 s: " + ms + " ms");

            // D2: las filas vacias o con solo espacios no cuentan; con ellas el tope sigue siendo de incidencias
            Path justoVacias = testDir.resolve("sonar-" + tope + "-vacias.xlsx");
            Pr3SonarTests.addToSheet(justo, justoVacias, Pr3SonarTests.FILAS_VACIAS + Pr3SonarTests.unMillonDeFilasVacias());
            HttpResponse<String> okVacias = sonarPost(client, srv, cookie, justoVacias, "sonar-" + tope + "-vacias.xlsx");
            assertEquals(200, okVacias.statusCode(), topeTexto + " incidencias y filas vacias por la ventana: " + abbreviate(okVacias.body()));
            assertContains(okVacias.body(), "\"totalLeidas\":" + tope, "las incidencias leidas con filas vacias");
            Path pasadoVacias = testDir.resolve("sonar-" + (tope + 1) + "-vacias.xlsx");
            Pr3SonarTests.addToSheet(pasado, pasadoVacias, Pr3SonarTests.FILAS_VACIAS);
            long t1 = System.nanoTime();
            HttpResponse<String> rowsVacias = sonarPost(client, srv, cookie, pasadoVacias, "sonar-" + (tope + 1) + "-vacias.xlsx");
            long msVacias = (System.nanoTime() - t1) / 1_000_000;
            assertEquals(400, rowsVacias.statusCode(), "una incidencia mas que el tope, con filas vacias: " + abbreviate(rowsVacias.body()));
            assertContains(rowsVacias.body(), topeTexto + " incidencias", "con filas vacias dice el tope de incidencias");
            assertTrue(msVacias < 5_000, "con filas vacias se rechaza en menos de 5 s: " + msVacias + " ms");

            HttpResponse<String> bytes = sonarPost(client, srv, cookie, gordo, "gordo.xlsx");
            assertEquals(400, bytes.statusCode(), "60 MB descomprimidos por la ventana: " + abbreviate(bytes.body()));
            assertContains(bytes.body(), "50 MB", "dice el tope de bytes");

            HttpResponse<String> alive = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar?repo=demo"))
                            .header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, alive.statusCode(), "la ventana sigue contestando: " + abbreviate(alive.body()));
            assertContains(alive.body(), "\"totalLeidas\":" + tope, "el informe bueno no se pisa con los rechazados");
        }
    }

    /**
     * C4, la medida (no es un test, la bateria no la llama): cuantas filas reales (8 columnas, mensaje de 120) caben con la
     * memoria de la ventana (-Xmx48m). Cada prueba arranca una ventana nueva. Escribe una linea por prueba.
     */
    private static void c4MedirVentana(Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        int caben = Pr3SonarTests.maxFilasQueCaben(filas -> {
            Path xlsx = testDir.resolve("medida.xlsx");
            Pr3SonarTests.writeBigXlsx(xlsx, filas - 1, "src/main/java/demo/App.java", 10, false, Pr3SonarTests.FILA_REAL_MENSAJE);
            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build();
                long t0 = System.nanoTime();
                HttpResponse<String> res = sonarPost(client, srv, cookie, xlsx, "medida.xlsx");
                boolean ok = res.statusCode() == 200 && res.body().contains("\"totalFiltradas\":");
                System.out.println("ventana " + filas + " filas (" + Files.size(xlsx) / 1024 + " KB): " + (ok ? "CABE" : "NO CABE")
                        + " http=" + res.statusCode() + " " + (System.nanoTime() - t0) / 1_000_000 + " ms"
                        + (ok ? "" : " " + abbreviate(res.body())));
                return ok;
            }
        });
        System.out.println("ventana CABEN " + caben + " filas");
    }

    private static HttpResponse<String> sonarPost(
            HttpClient client, ServerHandle srv, String cookie, Path xlsx, String name) throws Exception {
        // sendAsync + get(): el timeout de la peticion solo cubre las cabeceras; si el cuerpo se queda a medias, que falle
        return client.sendAsync(
                HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/sonar/cargar?repo=demo&filename=" + name))
                        .header("Cookie", cookie)
                        .header("Content-Type", "application/octet-stream")
                        .POST(HttpRequest.BodyPublishers.ofFile(xlsx))
                        .build(),
                HttpResponse.BodyHandlers.ofString()).get(60, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static String abbreviate(String body) {
        return body.length() > 300 ? body.substring(0, 300) + "..." : body;
    }

    private static final String A1C_RED_XML = "<testsuite name=\"BarTest\" tests=\"1\" failures=\"1\" errors=\"0\" skipped=\"0\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"><failure message=\"expected 3 but was 2\">"
            + "java.lang.AssertionError: expected 3 but was 2\\n\\tat BarTest.suma(BarTest.java:42)</failure></testcase></testsuite>";
    private static final String A1C_GREEN_XML = "<testsuite name=\"BarTest\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"0\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"/></testsuite>";

    /** Repo Maven falso con Bar/BarTest, tarea 'test' falsa (taskLines) y servidor con el agente falso que arregla Bar.java. */
    private static Path a1cHome(Path dir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent,
            Path taskCounter, String taskLines) throws Exception {
        Path home = dir.resolve("home");
        Path repo = createGitRepo(dir.resolve("repo"));
        Files.writeString(repo.resolve("pom.xml"), "<project/>\n", StandardCharsets.UTF_8);
        Files.createDirectories(repo.resolve("src/main/java"));
        Files.createDirectories(repo.resolve("src/test/java"));
        Files.writeString(repo.resolve("src/main/java/Bar.java"), "class Bar {}\n", StandardCharsets.UTF_8);
        Files.writeString(repo.resolve("src/test/java/BarTest.java"), "class BarTest {}\n", StandardCharsets.UTF_8);
        gitOut(repo, "add", ".");
        gitOut(repo, "commit", "-q", "-m", "base");
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, dir, "repo", "add", "demo", repo.toString());
        Path taskSpec = dir.resolve("task.properties");
        Files.writeString(taskSpec, "counterFile=" + taskCounter.toString().replace("\\", "/") + "\n" + taskLines,
                StandardCharsets.UTF_8);
        String fakeTask = "\"" + javaExe.replace("\\", "/") + "\" -cp \"" + testClasses.toString().replace("\\", "/")
                + "\" FakeTask surefire --spec \"" + taskSpec.toString().replace("\\", "/") + "\" {0}";
        Files.writeString(home.resolve("repos/demo/tareas.properties"),
                "test.cmd=" + fakeTask + "\ntest.kind=build\n", StandardCharsets.UTF_8);
        return home;
    }

    private static String a1cLastPrompt(Path home) throws IOException {
        try (var runs = Files.list(home.resolve("repos/demo/runs"))) {
            Path last = runs.filter(d -> Files.isRegularFile(d.resolve("prompt.md"))).sorted().reduce((a, b) -> b).orElseThrow();
            return Files.readString(last.resolve("prompt.md"), StandardCharsets.UTF_8);
        }
    }

    private static String a1cPost(HttpClient client, String baseUrl, String cookie, String query, String body,
            int expectedStatus) throws Exception {
        HttpResponse<String> res = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/agent/ask?" + query))
                        .header("Cookie", cookie).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(expectedStatus, res.statusCode(), "POST /api/agent/ask?" + query + " -> " + res.body());
        return res.body();
    }

    private static void a1cHttp(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent,
            Path workspace) throws Exception {
        Path template = workspace.resolve("docs/revision/a1a/sufijo-visto.txt");
        String suffixTemplate = Files.readString(template, StandardCharsets.UTF_8).strip();

        // Servidor A: el test sigue rojo siempre -> NO_PASA, reintento (intento 2), sin test (SIN_TEST) y errores de uso (400)
        {
            Path dir = testDir.resolve("a");
            Path taskCounter = dir.resolve("task.counter");
            Files.createDirectories(dir);
            Path home = a1cHome(dir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                    "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n");
            Path agentSpec = dir.resolve("agent.spec");
            Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString());
            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();

                String launch1 = a1cPost(client, srv.baseUrl, cookie,
                        "repo=demo&write=true&noUpdate=true&test=" + encode("BarTest#suma"), "Arregla la suma", 202);
                assertContains(launch1, "\"test\":\"BarTest#suma\"", "el 202 repite el test");
                assertContains(launch1, "\"intento\":1", "el 202 dice intento 1");
                String done1 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch1, "runId"), 20_000);
                assertContains(done1, "\"resultado\":\"NO_PASA\"", "A1: resultado NO_PASA");
                assertContains(done1, "\"test\":\"BarTest#suma\"", "A1: el test");
                assertContains(done1, "\"intento\":1", "A1: intento 1");
                assertContains(done1, "\"fichero\":\"src/test/java/BarTest.java\",\"linea\":42", "A1: fichero:linea del fallo");
                assertContains(done1, "\"coste\":", "A1: coste");
                assertEquals("completed", jsonString(done1, "status"), "A1: el run del agente termina bien");

                // Reintento con un clic: sin cuerpo, el intento 2 lleva el fallo anterior y el sufijo
                String launch2 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true&reintentar=true", "", 202);
                assertContains(launch2, "\"intento\":2", "el 202 del reintento dice intento 2");
                String done2 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch2, "runId"), 20_000);
                assertContains(done2, "\"resultado\":\"NO_PASA\"", "A2: resultado NO_PASA");
                assertContains(done2, "\"intento\":2", "A2: intento 2");
                String prompt2 = a1cLastPrompt(home);
                assertContains(prompt2, "Arregla la suma", "A2: la tarea original");
                assertContains(prompt2, "Fallo del intento anterior", "A2: el fallo anterior");
                assertContains(prompt2, "src/test/java/BarTest.java:42", "A2: fichero:linea del fallo anterior");
                String orden = jsonString(done2, "orden");
                assertTrue(prompt2.stripTrailing().endsWith(suffixTemplate.replace("{{oraculo.cmd}}", orden)),
                        "A2: el prompt acaba con el sufijo exacto de la A1a");

                // Sin test en modo escritura: aviso en el 202, SIN_TEST al terminar, y la foto sigue saliendo
                String launch3 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true", "Haz otra cosa", 202);
                assertContains(launch3, "Sin test que decida. Medido: con test, 45 de 45; sin él, 35 de 45", "el 202 trae el aviso");
                assertContains(launch3, "\"fotoId\":", "sin test la foto se saca como siempre");
                String done3 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch3, "runId"), 20_000);
                assertContains(done3, "\"resultado\":\"SIN_TEST\"", "A3: SIN_TEST");

                // Errores de uso -> 400
                String noWrite = a1cPost(client, srv.baseUrl, cookie, "repo=demo&test=BarTest", "x", 400);
                assertContains(noWrite, "--write", "test sin write: el error lo explica");
                String noClass = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&test=NoExisteTest", "x", 400);
                assertContains(noClass, "NoExisteTest", "clase que no existe: el error la nombra");
                String badSpec = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&test=" + encode("Bar Test;rm"), "x", 400);
                assertContains(badSpec, "mal escrito", "test mal escrito: 400");
            }
        }

        // Servidor B: rojo antes y verde despues -> PASA; despues el test ya pasa -> TEST_YA_PASA sin lanzar el agente
        {
            Path dir = testDir.resolve("b");
            Path taskCounter = dir.resolve("task.counter");
            Files.createDirectories(dir);
            Path home = a1cHome(dir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                    "exit=0\nxml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n"
                            + "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n");
            Path agentSpec = dir.resolve("agent.spec");
            Path agentCounter = dir.resolve("agent.counter");
            Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
            Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString(),
                    "FAKE_AGENT_COUNTER_FILE", agentCounter.toString());
            try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
                String cookie = authenticateCookie(srv);
                HttpClient client = HttpClient.newHttpClient();
                String launch1 = a1cPost(client, srv.baseUrl, cookie,
                        "repo=demo&write=true&noUpdate=true&test=" + encode("BarTest#suma"), "Arregla la suma", 202);
                String done1 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch1, "runId"), 20_000);
                assertContains(done1, "\"resultado\":\"PASA\"", "B1: PASA");
                assertContains(done1, "\"intento\":1", "B1: intento 1");
                assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "B1: el agente se lanzo una vez");

                String launch2 = a1cPost(client, srv.baseUrl, cookie,
                        "repo=demo&write=true&noUpdate=true&test=" + encode("BarTest#suma"), "Otra vez", 202);
                String done2 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch2, "runId"), 20_000);
                assertContains(done2, "\"resultado\":\"TEST_YA_PASA\"", "B2: el test ya pasa");
                assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "B2: el agente no se lanza");

                String launch3 = a1cPost(client, srv.baseUrl, cookie,
                        "repo=demo&write=true&noUpdate=true&lanzarIgual=true&test=" + encode("BarTest#suma"), "Otra vez", 202);
                String done3 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch3, "runId"), 20_000);
                assertContains(done3, "\"resultado\":\"PASA\"", "B3: con lanzarIgual se lanza y pasa");
                assertEquals("2", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "B3: el agente se lanza");
            }
        }
    }

    private static final String A1C_ALL_SKIPPED_XML = "<testsuite name=\"BarTest\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"1\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"><skipped/></testcase></testsuite>";

    /** Un campo de texto de la respuesta sin regex: con lineas de miles de caracteres la regex de jsonString desborda la pila. */
    private static String jsonCampoSinRegex(String json, String campo) {
        String clave = "\"" + campo + "\":\"";
        int i = json.indexOf(clave);
        assertTrue(i >= 0, "Falta el campo " + campo + " en: " + json.substring(0, Math.min(300, json.length())));
        StringBuilder sb = new StringBuilder();
        for (int k = i + clave.length(); k < json.length(); k++) {
            char c = json.charAt(k);
            if (c == '"') {
                return sb.toString();
            }
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            char e = json.charAt(++k);
            switch (e) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'u' -> {
                    sb.append((char) Integer.parseInt(json.substring(k + 1, k + 5), 16));
                    k += 4;
                }
                default -> sb.append(e);
            }
        }
        throw new AssertionError("El campo " + campo + " no se cierra");
    }

    /**
     * X1 y X2 por HTTP: el log de un check fallido de la PR y la respuesta guardada del agente se enseñan con cada linea
     * cortada a 2.000 caracteres; lo guardado en disco (chat.md, log de la PR) queda entero.
     */
    private static void x1x2Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        gitOut(repo, "checkout", "-b", "feat/x1x2");
        Path logPr = testDir.resolve("check.log");
        Files.writeString(logPr, ("[ERROR] " + "y".repeat(199_992) + "\n").repeat(30) + "[INFO] BUILD FAILURE\n", StandardCharsets.UTF_8);
        Path spec = testDir.resolve("gh.spec");
        Files.writeString(spec,
                "pr.view.exit=0\n"
                        + "pr.view.stdout={\"number\":7,\"title\":\"feat\",\"url\":\"https://example.invalid/pr/7\",\"isDraft\":false,\"baseRefName\":\"main\",\"state\":\"OPEN\"}\n"
                        + "pr.checks.exit=0\n"
                        + "pr.checks.stdout=[{\"name\":\"bad-check\",\"state\":\"COMPLETED\",\"bucket\":\"fail\",\"workflow\":\"CI\",\"link\":\"https://example.invalid/runs/556\"}]\n"
                        + "run.view.exit=0\n"
                        + "run.view.file=" + logPr.toAbsolutePath() + "\n",
                StandardCharsets.UTF_8);
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of(
                "gh.command", "\"" + javaExe.replace("\\", "/") + "\" -cp \""
                        + testClasses.toString().replace("\\", "/") + "\" FakeGh"));
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir,
                Map.of("FAKE_GH_SPEC", spec.toAbsolutePath().toString(), "FAKE_AGENT_MODE", "long_lines"))) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();

            // X1: GET /api/pr/checks
            HttpResponse<String> checks = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/checks?repo=demo")).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, checks.statusCode(), "GET /api/pr/checks");
            assertContains(checks.body(), "… (198000 caracteres más)", "X1: la linea del log del check se corta y dice cuantos faltan");
            assertTrue(checks.body().length() < 150_000, "X1: la respuesta pesa " + checks.body().length() + " caracteres, no 6 MB");
            Path guardado = home.resolve("repos/demo/pr/run-556-failed.log");
            assertTrue(Files.size(guardado) > 6_000_000L, "X1: el log guardado queda entero: " + Files.size(guardado));

            // X2: la respuesta del agente (30 lineas de 200 KB) guardada en el chat se enseña cortada
            String launch = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true", "Dime algo largo", 202);
            waitAskDone(client, srv.baseUrl, cookie, jsonString(launch, "runId"), 60_000);
            HttpResponse<String> ctx = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/context?repo=demo")).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ctx.statusCode(), "GET /api/agent/context");
            String[] lineas = jsonCampoSinRegex(ctx.body(), "assistant").split("\n");
            String esperada = "x".repeat(2000) + "… (198000 caracteres más)";
            int cortadas = 0;
            for (String l : lineas) {
                assertTrue(l.length() <= esperada.length(), "X2: ninguna linea del chat pasa de 2.000 + el aviso: " + l.length());
                cortadas += l.equals(esperada) ? 1 : 0;
            }
            // El chat guarda la cabeza y la cola de la salida (unos 2 MB): de las 30 lineas de 200 KB caben unas 10
            assertTrue(cortadas >= 5, "X2: las lineas largas guardadas salen cortadas: " + cortadas);
            assertEquals("ANTES", lineas[0], "X2: la primera linea queda igual");
            assertTrue(ctx.body().length() < 150_000, "X2: el contexto pesa " + ctx.body().length() + " caracteres, no 6 MB");
            long maxGuardada = 0;
            for (String l : Files.readString(home.resolve("repos/demo/chat.md"), StandardCharsets.UTF_8).split("\n")) {
                maxGuardada = Math.max(maxGuardada, l.length());
            }
            assertTrue(maxGuardada >= 200_000L, "X2: en chat.md la linea larga sigue entera: " + maxGuardada);
        }
    }

    /** C2 por HTTP: 30 lineas de 200 KB del agente salen cortadas a 2.000 caracteres; el log guardado queda entero. */
    private static void c2Http(Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path repo = createGitRepo(testDir.resolve("repo-src"));
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of("FAKE_AGENT_MODE", "long_lines"))) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            String launch = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true", "Dime algo largo", 202);
            String runId = jsonString(launch, "runId");
            StringBuilder visto = new StringBuilder();
            long cursor = 0L;
            long deadline = System.currentTimeMillis() + 60_000L;
            String last = "";
            while (System.currentTimeMillis() < deadline) {
                HttpResponse<String> r = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/runs/" + runId + "/output?offset=" + cursor))
                                .header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, r.statusCode(), "GET output");
                last = r.body();
                visto.append(jsonCampoSinRegex(last, "text"));
                cursor = jsonLong(last, "nextOffset");
                if (jsonBool(last, "done") && !jsonBool(last, "hasMore")) {
                    break;
                }
                Thread.sleep(20);
            }
            assertTrue(jsonBool(last, "done") && !jsonBool(last, "hasMore"), "el run termina y se lee entero: " + last);
            String[] lineas = visto.toString().split("\n");
            assertEquals("ANTES", lineas[0], "la primera linea queda igual");
            assertEquals("DESPUES", lineas[lineas.length - 1], "la ultima linea queda igual");
            String esperada = "x".repeat(2000) + "… (198000 caracteres más)";
            int cortadas = 0;
            for (String l : lineas) {
                assertTrue(l.length() <= esperada.length(), "ninguna linea enseñada pasa de 2.000 + el aviso: " + l.length());
                if (l.equals(esperada)) {
                    cortadas++;
                }
            }
            assertEquals(30, cortadas, "las 30 lineas de 200 KB salen cortadas a 2.000");
            assertTrue(visto.length() < 100_000, "se enseñan " + visto.length() + " caracteres, no 6 MB");
            // El log guardado queda entero
            Path stored;
            try (var runs = Files.walk(home.resolve("repos/demo/runs"))) {
                stored = runs.filter(p -> p.getFileName().toString().equals("stdout.log")).findFirst().orElseThrow();
            }
            assertTrue(Files.size(stored) > 6_000_000L, "el stdout.log guardado queda entero: " + Files.size(stored));
            long maxLinea = 0;
            try (var in = new java.io.BufferedReader(new java.io.InputStreamReader(Files.newInputStream(stored), StandardCharsets.UTF_8), 1 << 16)) {
                long actual = 0;
                int ch;
                while ((ch = in.read()) >= 0) {
                    if (ch == '\n') {
                        maxLinea = Math.max(maxLinea, actual);
                        actual = 0;
                    } else {
                        actual++;
                    }
                }
            }
            assertEquals(200_000L, maxLinea, "en el log guardado la linea larga sigue entera");
        }
    }

    /** Q6 por HTTP: un nombre de test con espacios, comillas, ; o $ es un 400 con su frase y no llega a ninguna shell. */
    private static void q6Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n");
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "no_changes", "FAKE_AGENT_COUNTER_FILE", agentCounter.toString());
        List<String> malos = List.of(
                "Foo;touch q6-pwned", "Foo touch q6-pwned", "Foo'bar", "Foo\"bar", "$HOME", "Foo$Bar", "`touch q6-pwned`",
                "Foo|touch q6-pwned", "BarTest#a;touch q6-pwned", "BarTest#$(touch q6-pwned)", "Foo\ntouch q6-pwned", "-Dfoo");
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            for (String nombre : malos) {
                String res = a1cPost(client, srv.baseUrl, cookie,
                        "repo=demo&write=true&noUpdate=true&test=" + encode(nombre), "Arregla la suma", 400);
                assertContains(res, "mal escrito", "'" + nombre + "' es un error de uso con su frase");
            }
            assertTrue(!Files.exists(taskCounter), "ningun nombre malo llega a la tarea de test");
            assertTrue(!Files.exists(agentCounter), "ningun nombre malo lanza el agente");
            assertTrue(!Files.exists(testDir.resolve("repo/q6-pwned")), "no se crea nada en el repo");
            // Uno normal sigue entrando
            String ok = a1cPost(client, srv.baseUrl, cookie,
                    "repo=demo&write=true&noUpdate=true&test=" + encode("BarTest#suma"), "Arregla la suma", 202);
            waitAskDone(client, srv.baseUrl, cookie, jsonString(ok, "runId"), 20_000);

            // X4: reintentar usa el test guardado, y ese tambien se valida: uno con shell dentro es 400 y no llega a ninguna orden
            Path guardado = home.resolve("repos/demo/arreglo.properties");
            assertTrue(Files.isRegularFile(guardado), "X4: el intento anterior queda guardado");
            String original = Files.readString(guardado, StandardCharsets.UTF_8);
            int agentes = Integer.parseInt(Files.readString(agentCounter, StandardCharsets.UTF_8).trim());
            assertTrue(Files.isRegularFile(taskCounter), "X4: el test se paso antes y despues");
            int tareas = Integer.parseInt(Files.readString(taskCounter, StandardCharsets.UTF_8).trim());
            for (String nombre : List.of("BarTest#suma&calc.exe;$(id)\"x y\"", "Foo;touch q6-pwned", "Bar Test", "Foo$Bar", "Foo'bar")) {
                java.util.Properties props = new java.util.Properties();
                props.load(new java.io.StringReader(original));
                props.setProperty("test", nombre);
                java.io.StringWriter sw = new java.io.StringWriter();
                props.store(sw, null);
                Files.writeString(guardado, sw.toString(), StandardCharsets.UTF_8);
                String res = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true&reintentar=true", "", 400);
                assertContains(res, "mal escrito", "X4: el test guardado '" + nombre + "' es un error de uso con su frase");
            }
            assertEquals(agentes, Integer.parseInt(Files.readString(agentCounter, StandardCharsets.UTF_8).trim()),
                    "X4: ningun test guardado malo lanza el agente");
            assertEquals(tareas, Integer.parseInt(Files.readString(taskCounter, StandardCharsets.UTF_8).trim()),
                    "X4: ningun test guardado malo llega a la tarea de test");
            assertTrue(!Files.exists(testDir.resolve("repo/q6-pwned")), "X4: no se crea nada en el repo");
            Files.writeString(guardado, original, StandardCharsets.UTF_8);
            String reintento = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true&reintentar=true", "", 202);
            waitAskDone(client, srv.baseUrl, cookie, jsonString(reintento, "runId"), 20_000);
        }
    }

    private static final String R5_TEST_VACIO = "--test necesita un test: Clase[#método][,…]. Si no quieres test que decida, quita --test.";

    /** R5-1: un test presente y vacio (o solo espacios) es un 400 con la frase de la orden; sin el parametro se lanza sin test como hoy. */
    private static void r51Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n");
        Path agentSpec = testDir.resolve("agent.spec");
        Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString(),
                "FAKE_AGENT_COUNTER_FILE", agentCounter.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            for (String vacio : List.of("test=", "test=%20%20", "test=%09", "test=%20&lanzarIgual=true")) {
                String body = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&" + vacio, "Arregla la suma", 400);
                assertContains(body, R5_TEST_VACIO, "R5-1: la frase de la orden con '" + vacio + "'");
            }
            String sinEscritura = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true&test=", "Arregla la suma", 400);
            assertContains(sinEscritura, R5_TEST_VACIO, "R5-1: tambien sin write, como la orden");
            String reintento = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true&reintentar=true&test=", "", 400);
            assertContains(reintento, R5_TEST_VACIO, "R5-1: tambien con reintentar, como la orden");
            assertTrue(!Files.exists(agentCounter), "R5-1: el agente se lanza 0 veces");
            assertTrue(!Files.exists(taskCounter), "R5-1: no se pasa ningun test");
            // Sin el parametro test se lanza sin test, como hoy
            String sinTest = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true", "Haz otra cosa", 202);
            String done = waitAskDone(client, srv.baseUrl, cookie, jsonString(sinTest, "runId"), 20_000);
            assertContains(done, "\"resultado\":\"SIN_TEST\"", "R5-1: sin el parametro se lanza sin test");
            assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "R5-1: el agente se lanza una vez");
        }
    }

    /**
     * R5-7: el resultado de la tarea de escritura dice como dato si el agente se lanzo y, si no, por que se rechazo:
     * un test que no ejecuta nada se rechaza (agenteLanzado false y la frase en rechazo); un agente que falla ya lanzado dice true.
     */
    private static void r57Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                        + "call.2.exit=0\n");
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "fail", "FAKE_AGENT_COUNTER_FILE", agentCounter.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            String l1 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest%23suma", "Arregla la suma", 202);
            String lanzado = waitAskDone(client, srv.baseUrl, cookie, jsonString(l1, "runId"), 20_000);
            assertEquals("failed", jsonString(lanzado, "status"), "R5-7: el agente que falla deja el run fallado: " + abbreviate(lanzado));
            assertContains(lanzado, "\"agenteLanzado\":true", "R5-7: con el agente lanzado y fallado, lo dice");
            assertContains(lanzado, "\"rechazo\":\"\"", "R5-7: no hubo rechazo");
            assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "R5-7: el agente se lanzo una vez");

            String l2 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=Bar", "Arregla la suma", 202);
            String rechazado = waitAskDone(client, srv.baseUrl, cookie, jsonString(l2, "runId"), 20_000);
            assertEquals("failed", jsonString(rechazado, "status"), "R5-7: un test que no ejecuta nada deja el run fallado: " + abbreviate(rechazado));
            assertContains(rechazado, "\"agenteLanzado\":false", "R5-7: con el rechazo, el agente no se lanzo");
            assertContains(rechazado, "\"rechazo\":\"El test 'Bar' compila pero no ejecuta ningún test", "R5-7: la frase del rechazo va como dato");
            assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "R5-7: el agente no se lanza otra vez");
            // R6-6: un rechazo no es un resultado: ni se guarda el suyo ni queda el de la tarea anterior, y al recargar no se pinta nada
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false",
                    "R6-6: tras un rechazo no hay ultimo resultado");
        }
    }

    /**
     * R5-8: el servidor guarda el ultimo resultado de cada repo con su rama y su hora y lo da por GET /api/agent/ultimo;
     * DELETE /api/agent/ultimo, descartar todo (POST /api/git/discard sin path), cerrar la tarea y lanzar otra lo borran.
     */
    private static void r58Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\n");
        Path agentSpec = testDir.resolve("agent.spec");
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString(),
                "FAKE_AGENT_COUNTER_FILE", agentCounter.toString(), "FAKE_AGENT_MUTATE_DELAY_MS", "1500");
        String rama = gitOut(testDir.resolve("repo"), "rev-parse", "--abbrev-ref", "HEAD").trim();
        String guardado;
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false", "R5-8: sin tarea no hay ultimo resultado");

            String ask = "repo=demo&write=true&noUpdate=true&test=BarTest%23suma";
            r58Tarea(client, srv, cookie, agentSpec, 1, ask);
            String ultimo = r58Llamada(client, srv, cookie, "GET");
            assertContains(ultimo, "\"hay\":true", "R5-8: tras la tarea hay ultimo resultado: " + abbreviate(ultimo));
            assertContains(ultimo, "\"resultado\":\"NO_PASA\"", "R5-8: el resultado");
            assertContains(ultimo, "\"test\":\"BarTest#suma\"", "R5-8: el test");
            assertContains(ultimo, "\"intento\":1", "R5-8: el intento");
            assertContains(ultimo, "\"fichero\":\"src/test/java/BarTest.java\",\"linea\":42", "R5-8: el fallo");
            assertContains(ultimo, "\"rama\":\"" + rama + "\"", "R5-8: la rama");
            assertTrue(jsonString(ultimo, "hora").matches("\\d{4}-\\d{2}-\\d{2}T.*"), "R5-8: la hora: " + jsonString(ultimo, "hora"));

            // Cerrar la tarjeta (DELETE) lo borra
            assertContains(r58Llamada(client, srv, cookie, "DELETE"), "\"ok\":true", "R5-8: DELETE responde ok");
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false", "R5-8: tras cerrar no hay ultimo resultado");

            // Descartar todo (sin path) lo borra; descartar un fichero no
            r58Tarea(client, srv, cookie, agentSpec, 2, ask);
            r58Post(client, srv, cookie, "/api/git/discard?repo=demo&path=src/main/java/Bar.java");
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":true", "R5-8: descartar un fichero no borra el resultado");
            r58Tarea(client, srv, cookie, agentSpec, 3, ask);
            r58Post(client, srv, cookie, "/api/git/discard?repo=demo");
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false", "R5-8: tras descartar todo no hay ultimo resultado");

            // Cerrar la tarea (actualizar el handoff) lo borra
            r58Tarea(client, srv, cookie, agentSpec, 4, ask);
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":true", "R5-8: otra tarea deja otro resultado");
            String cierre = r58Post(client, srv, cookie, "/api/handoff/update?repo=demo");
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false", "R5-8: tras cerrar la tarea no hay ultimo resultado");
            waitAskDone(client, srv.baseUrl, cookie, jsonString(cierre, "runId"), 30_000);

            // Lanzar otra tarea de escritura lo borra en cuanto sale (el agente tarda 1,5 s: aun no hay resultado nuevo)
            r58Tarea(client, srv, cookie, agentSpec, 5, ask);
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":true", "R5-8: hay resultado antes de lanzar otra");
            String otra = a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true&reintentar=true", "", 202);
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false", "R5-8: al lanzar otra tarea se borra el resultado anterior");
            waitAskDone(client, srv.baseUrl, cookie, jsonString(otra, "runId"), 30_000);
            String nuevo = r58Llamada(client, srv, cookie, "GET");
            assertContains(nuevo, "\"intento\":2", "R5-8: al acabar la nueva queda su propio resultado: " + abbreviate(nuevo));

            // D1: una tarea de la orden (otra JVM) borra el resultado al empezar y deja el suyo al acabar, no el de la ventana
            Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 6; }\\n\n", StandardCharsets.UTF_8);
            Path markerOrden = testDir.resolve("orden.marker");
            Map<String, String> envOrden = new java.util.HashMap<>(env);
            envOrden.put("FAKE_AGENT_MARKER_FILE", markerOrden.toString());
            Process orden = startCli(javaExe, ideClasses, home, testDir, envOrden, "ask", "demo", "--reintentar", "--no-update");
            try {
                waitForFileExists(markerOrden, 20_000);
                assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false",
                        "D1: mientras corre la tarea de la orden no queda el resultado de la ventana");
                String ordenOut = new String(orden.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertEquals(1, orden.waitFor(), "D1: la orden acaba con NO_PASA (1): " + ordenOut);
            } finally {
                orden.destroyForcibly();
            }
            String deLaOrden = r58Llamada(client, srv, cookie, "GET");
            assertContains(deLaOrden, "\"hay\":true", "D1: al acabar la orden el servidor conoce su resultado: " + abbreviate(deLaOrden));
            assertContains(deLaOrden, "\"intento\":3", "D1: es el resultado de la orden (tercer intento), no el de la ventana: " + abbreviate(deLaOrden));
            assertContains(deLaOrden, "\"rama\":\"" + rama + "\"", "D1: con su rama");
            assertTrue(java.time.Instant.parse(jsonString(deLaOrden, "hora")).isAfter(java.time.Instant.parse(jsonString(nuevo, "hora"))),
                    "D1: con su propia hora, mas nueva que la de la ventana");

            // `ide descartar --todo` lo borra
            assertContains(runCli(javaExe, ideClasses, home, testDir, "descartar", "--repo", "demo", "--todo"), "Descarte completado",
                    "D1: la orden descarta");
            assertContains(r58Llamada(client, srv, cookie, "GET"), "\"hay\":false", "D1: tras `ide descartar --todo` no hay resultado");

            r58Tarea(client, srv, cookie, agentSpec, 7, ask);
            guardado = r58Llamada(client, srv, cookie, "GET");
            assertContains(guardado, "\"hay\":true", "D1: otra tarea deja resultado");
        }

        // Vive en disco: un servidor nuevo sobre el mismo IDEFALSO_HOME da el mismo resultado
        try (ServerHandle otro = startServer(javaExe, ideClasses, home, testDir, env)) {
            assertEquals(guardado, r58Llamada(HttpClient.newHttpClient(), otro, authenticateCookie(otro), "GET"),
                    "D1: tras reiniciar el servidor sigue el mismo resultado");
        }
    }

    /** Lanza una tarea de escritura cuyo agente deja Bar.java con un contenido distinto cada vez y espera a que acabe. */
    private static void r58Tarea(HttpClient client, ServerHandle srv, String cookie, Path agentSpec, int n, String ask) throws Exception {
        Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = " + n + "; }\\n\n", StandardCharsets.UTF_8);
        String lanzada = a1cPost(client, srv.baseUrl, cookie, ask, "Arregla la suma", 202);
        waitAskDone(client, srv.baseUrl, cookie, jsonString(lanzada, "runId"), 30_000);
    }

    private static String r58Llamada(HttpClient client, ServerHandle srv, String cookie, String method) throws Exception {
        HttpResponse<String> r = client.send(
                HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ultimo?repo=demo"))
                        .header("Cookie", cookie).method(method, HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, r.statusCode(), method + " /api/agent/ultimo: " + abbreviate(r.body()));
        return r.body();
    }

    private static String r58Post(HttpClient client, ServerHandle srv, String cookie, String path) throws Exception {
        HttpResponse<String> r = client.send(
                HttpRequest.newBuilder(URI.create(srv.baseUrl + path)).header("Cookie", cookie)
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertTrue(r.statusCode() == 200 || r.statusCode() == 202, "POST " + path + ": " + r.statusCode() + " " + abbreviate(r.body()));
        return r.body();
    }

    /** R5-6 por la ventana: con el HEAD suelto, GET /api/pr/envio da el motivo y POST /api/pr/push se niega con el mismo. */
    private static void r56Http(Path testDir, String javaExe, Path ideClasses, Path fakeAgent) throws Exception {
        Path home = testDir.resolve("home");
        Path bare = testDir.resolve("bare.git");
        Files.createDirectories(bare);
        gitOut(bare, "init", "--bare", "-b", "main");
        Path repo = createGitRepo(testDir.resolve("repo"));
        gitOut(repo, "branch", "-M", "main");
        gitOut(repo, "remote", "add", "origin", bare.toString());
        gitOut(repo, "push", "-u", "origin", "main");
        gitOut(repo, "checkout", "-b", "feat/suelta");
        setupFakeAgentHome(home, javaExe, fakeAgent, Map.of());
        runCli(javaExe, ideClasses, home, testDir, "repo", "add", "demo", repo.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, Map.of())) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest envioReq = HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/envio?repo=demo"))
                    .header("Cookie", cookie).GET().build();
            String conRama = client.send(envioReq, HttpResponse.BodyHandlers.ofString()).body();
            assertContains(conRama, "\"ramaSuelta\":false,\"ramaSueltaMotivo\":\"\"", "con rama, el envio no dice HEAD suelto: " + abbreviate(conRama));

            gitOut(repo, "checkout", "--detach");
            String suelta = client.send(envioReq, HttpResponse.BodyHandlers.ofString()).body();
            assertContains(suelta, "\"ramaSuelta\":true", "con HEAD suelto, el envio lo dice: " + abbreviate(suelta));
            assertContains(suelta, "\"ramaSueltaMotivo\":\"HEAD suelto", "con HEAD suelto, el envio da el motivo");

            String head = gitOut(repo, "rev-parse", "HEAD").trim();
            HttpResponse<String> push = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/push?repo=demo"))
                            .header("Cookie", cookie).header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + head + "\",\"confirmarMal\":true}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertContains(push.body(), "\"hecho\":false,\"motivo\":\"sin_rama\"", "el push con HEAD suelto se niega: " + push.body());
            assertContains(push.body(), "HEAD suelto", "el push da la misma frase");
            assertTrue(gitOut(bare, "show-ref").lines().noneMatch(l -> l.contains("suelta")), "el remoto no recibe nada");

            // R6-2: «Crear PR en borrador» dice lo mismo (sin rama), no «haz push primero»
            HttpResponse<String> crear = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/pr/crear?repo=demo"))
                            .header("Cookie", cookie).header("Content-Type", "application/json; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"visto\":\"" + head + "\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertContains(crear.body(), "\"hecho\":false,\"motivo\":\"sin_rama\"", "R6-2: crear la PR con HEAD suelto da sin_rama: " + crear.body());
            assertContains(crear.body(), "HEAD suelto", "R6-2: crear la PR da la misma frase que el push");
            assertTrue(!crear.body().contains("haz push primero"), "R6-2: no manda a hacer un push imposible: " + crear.body());
        }
    }

    /** R5-3 por la ventana: un message de 28 MB en el informe (con -Xmx48m) se dice con su frase y el servidor sigue atendiendo. */
    private static void r53Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\ncall.1.xmlMessageBytes=" + (28L << 20) + "\n");
        Path agentSpec = testDir.resolve("agent.spec");
        Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString(),
                "FAKE_AGENT_COUNTER_FILE", agentCounter.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            String l1 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest%23suma", "Arregla la suma", 202);
            String d1 = waitAskDone(client, srv.baseUrl, cookie, jsonString(l1, "runId"), 30_000);
            assertEquals("failed", jsonString(d1, "status"), "R5-3: la tarea falla con su frase: " + abbreviate(d1));
            assertContains(d1, "informe de surefire demasiado grande para leerlo", "R5-3: la frase sale en el resultado");
            assertNotContains(d1, "OutOfMemory", "R5-3: sin OutOfMemoryError en el resultado");
            assertTrue(!Files.exists(agentCounter), "R5-3: el agente se lanza 0 veces");
            assertTrue(Files.size(home.getParent().resolve("repo/target/surefire-reports/TEST-BarTest.xml")) > (28L << 20), "el informe de la prueba pesa 28 MB");
            // El servidor sigue respondiendo y sigue lanzando tareas
            HttpResponse<String> vivo = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/escritura?repo=demo")).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, vivo.statusCode(), "R5-3: el servidor responde a la peticion siguiente: " + abbreviate(vivo.body()));
            assertContains(vivo.body(), "\"enCurso\":false", "R5-3: ya no hay tarea de escritura en curso");
            String l2 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest%23suma", "Arregla la suma", 202);
            String d2 = waitAskDone(client, srv.baseUrl, cookie, jsonString(l2, "runId"), 30_000);
            assertContains(d2, "\"resultado\":\"NO_PASA\"", "R5-3: la tarea siguiente corre con normalidad: " + abbreviate(d2));
        }
    }

    /**
     * O1 (R6-4) por HTTP: un directorio de informes sin permiso es un informe ilegible. El run falla con esa frase, el agente
     * no se lanza y GET /api/agent/ultimo dice hay:false (no hay:true con resultado:null). La prueba que llama devuelve los permisos.
     */
    private static void o1Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "exit=1\nxml.TEST-BarTest.xml=" + A1C_RED_XML + "\nreportsDenied=true\n");
        Path agentSpec = testDir.resolve("agent.spec");
        Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString(),
                "FAKE_AGENT_COUNTER_FILE", agentCounter.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            String l1 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest%23suma", "Arregla la suma", 202);
            String d1 = waitAskDone(client, srv.baseUrl, cookie, jsonString(l1, "runId"), 30_000);
            assertEquals("failed", jsonString(d1, "status"), "O1: la tarea falla con su frase: " + abbreviate(d1));
            assertContains(d1, "Informe surefire ilegible", "O1: dice que el informe es ilegible");
            assertContains(d1, "surefire-reports", "O1: nombra el directorio");
            assertNotContains(d1, "AccessDeniedException", "O1: sin la excepcion en crudo");
            assertTrue(!Files.exists(agentCounter), "O1: el agente se lanza 0 veces");
            HttpResponse<String> ultimo = client.send(
                    HttpRequest.newBuilder(URI.create(srv.baseUrl + "/api/agent/ultimo?repo=demo")).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ultimo.statusCode(), "O1: GET /api/agent/ultimo: " + abbreviate(ultimo.body()));
            assertContains(ultimo.body(), "\"hay\":false", "O1: un rechazo no deja ultimo resultado: " + abbreviate(ultimo.body()));
        }
    }

    /** C7 por HTTP: un test que compila y no ejecuta nada no decide: el run falla con su frase y el agente no se lanza. */
    private static void c7Http(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent) throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "call.1.exit=0\n"
                        + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_ALL_SKIPPED_XML + "\n"
                        + "call.3.exit=1\ncall.3.stdout=[ERROR] COMPILATION ERROR :\\n[ERROR] BarTest.java:[3,5] cannot find symbol\n"
                        + "call.4.exit=0\ncall.4.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n"
                        + "call.5.exit=1\ncall.5.xml.TEST-BarTest.xml=" + A1C_RED_Y_DESACTIVADO_XML + "\n");
        Path agentSpec = testDir.resolve("agent.spec");
        Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString(),
                "FAKE_AGENT_COUNTER_FILE", agentCounter.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            // Una clase que no es de test: compila, no ejecuta nada
            String l1 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=Bar", "Arregla la suma", 202);
            String d1 = waitAskDone(client, srv.baseUrl, cookie, jsonString(l1, "runId"), 20_000);
            assertEquals("failed", jsonString(d1, "status"), "una clase que no es de test: el run falla: " + d1);
            assertContains(d1, "no ejecuta ningún test", "una clase que no es de test: lo dice");
            assertContains(d1, "Bar", "una clase que no es de test: nombra el test");
            assertTrue(!d1.contains("\"resultado\":\"PASA\"") && !d1.contains("\"resultado\":\"NO_PASA\""),
                    "una clase que no es de test no decide nada: " + d1);
            assertTrue(!Files.exists(agentCounter), "una clase que no es de test: el agente se lanza 0 veces");
            // Un test desactivado
            String l2 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest%23suma", "Arregla la suma", 202);
            String d2 = waitAskDone(client, srv.baseUrl, cookie, jsonString(l2, "runId"), 20_000);
            assertEquals("failed", jsonString(d2, "status"), "un test desactivado: el run falla: " + d2);
            assertContains(d2, "no ejecuta ningún test", "un test desactivado: lo dice");
            assertTrue(!Files.exists(agentCounter), "un test desactivado: el agente se lanza 0 veces");
            // Un test que no compila sigue como hoy: se lanza el agente y pasa
            String l3 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest%23suma", "Arregla la suma", 202);
            String d3 = waitAskDone(client, srv.baseUrl, cookie, jsonString(l3, "runId"), 20_000);
            assertContains(d3, "\"resultado\":\"PASA\"", "un test que no compila sigue como hoy: " + d3);
            assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "no compila: el agente se lanza una vez");
            // X3: un test en rojo y otro desactivado en la misma clase no puede dar PASA: se dice antes de gastar
            String l4 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest", "Arregla la suma", 202);
            String d4 = waitAskDone(client, srv.baseUrl, cookie, jsonString(l4, "runId"), 20_000);
            assertEquals("failed", jsonString(d4, "status"), "X3: un test con un desactivado: el run falla: " + d4);
            assertContains(d4, "saltados o desactivados", "X3: lo dice");
            assertContains(d4, "No se ha lanzado el agente", "X3: dice que el agente no se ha lanzado");
            assertTrue(!d4.contains("\"resultado\":\"PASA\"") && !d4.contains("\"resultado\":\"NO_PASA\""),
                    "X3: un test con un desactivado no decide nada: " + d4);
            assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "X3: el agente no se lanza otra vez");
        }
    }

    private static final String A1C_RED_Y_DESACTIVADO_XML = "<testsuite name=\"BarTest\" tests=\"2\" failures=\"1\" errors=\"0\" skipped=\"1\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"><failure message=\"expected 3 but was 2\">"
            + "java.lang.AssertionError: expected 3 but was 2\\n\\tat BarTest.suma(BarTest.java:42)</failure></testcase>"
            + "<testcase classname=\"BarTest\" name=\"pendiente\"><skipped/></testcase></testsuite>";

    private static final String A1C_MIXED_XML = "<testsuite name=\"BarTest\" tests=\"2\" failures=\"0\" errors=\"0\" skipped=\"1\">"
            + "<testcase classname=\"BarTest\" name=\"suma\"/>"
            + "<testcase classname=\"BarTest\" name=\"resta\"><skipped/></testcase></testsuite>";

    /** F1 por HTTP: el verde con un test saltado, o sin ningun test corrido, es NO_PASA. */
    private static void a1cNoEjecutadoHttp(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent)
            throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                        + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_MIXED_XML + "\n"
                        + "call.3.exit=1\ncall.3.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                        + "call.4.exit=0\n");
        Path agentSpec = testDir.resolve("agent.spec");
        Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
        Map<String, String> env = Map.of("FAKE_AGENT_MODE", "mutate_spec", "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, env)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            // un saltado entre los tests que decide
            String launch1 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest", "Arregla la suma", 202);
            String done1 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch1, "runId"), 20_000);
            assertContains(done1, "\"resultado\":\"NO_PASA\"", "un saltado no es PASA");
            assertContains(done1, "el test que decide no se ha ejecutado", "dice que no se ha ejecutado");
            // el build sale verde pero no corre ningun test
            String launch2 = a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true&test=BarTest", "Arregla la suma", 202);
            String done2 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch2, "runId"), 20_000);
            assertContains(done2, "\"resultado\":\"NO_PASA\"", "sin tests corridos es NO_PASA");
            assertContains(done2, "el test que decide no se ha ejecutado", "sin tests corridos dice que no se ha ejecutado");
            assertNotContains(done2, "SIN_TESTS", "sin hablar de tests afectados");
        }
    }

    /** F4 por HTTP: una tarea de escritura por repo entre la ventana y la orden, en los dos sentidos. */
    private static void a1cExclusionHttp(Path testDir, String javaExe, Path ideClasses, Path testClasses, Path fakeAgent)
            throws Exception {
        Files.createDirectories(testDir);
        Path taskCounter = testDir.resolve("task.counter");
        Path agentCounter = testDir.resolve("agent.counter");
        Path home = a1cHome(testDir, javaExe, ideClasses, testClasses, fakeAgent, taskCounter,
                "call.1.exit=1\ncall.1.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                        + "call.2.exit=0\ncall.2.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n"
                        + "call.3.exit=1\ncall.3.xml.TEST-BarTest.xml=" + A1C_RED_XML + "\n"
                        + "call.4.exit=0\ncall.4.xml.TEST-BarTest.xml=" + A1C_GREEN_XML + "\n");
        Path agentSpec = testDir.resolve("agent.spec");
        Files.writeString(agentSpec, "TEXT src/main/java/Bar.java class Bar { int a = 1; }\\n\n", StandardCharsets.UTF_8);
        Path markerVentana = testDir.resolve("ventana.marker");
        Path markerOrden = testDir.resolve("orden.marker");
        Map<String, String> lento = Map.of(
                "FAKE_AGENT_MODE", "mutate_spec",
                "FAKE_AGENT_MUTATE_SPEC", agentSpec.toString(),
                "FAKE_AGENT_COUNTER_FILE", agentCounter.toString(),
                "FAKE_AGENT_MUTATE_DELAY_MS", "4000");
        Map<String, String> envServidor = new java.util.HashMap<>(lento);
        envServidor.put("FAKE_AGENT_MARKER_FILE", markerVentana.toString());
        try (ServerHandle srv = startServer(javaExe, ideClasses, home, testDir, envServidor)) {
            String cookie = authenticateCookie(srv);
            HttpClient client = HttpClient.newHttpClient();
            assertTrue(!escrituraEnCurso(client, srv.baseUrl, cookie), "X5: sin ninguna tarea no hay escritura en curso");
            for (String[] malo : new String[][] {{"/api/agent/escritura", "400"}, {"/api/agent/escritura?repo=noexiste", "400"}}) {
                HttpResponse<String> r = client.send(
                        HttpRequest.newBuilder(URI.create(srv.baseUrl + malo[0])).header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(Integer.parseInt(malo[1]), r.statusCode(), "X5: GET " + malo[0] + " -> " + r.body());
            }

            // Ventana primero, orden despues: la orden se rechaza con 2 y no lanza el agente
            String launch1 = a1cPost(client, srv.baseUrl, cookie,
                    "repo=demo&write=true&noUpdate=true&test=" + encode("BarTest#suma"), "Arregla la suma", 202);
            waitForFileExists(markerVentana, 20_000);
            assertTrue(escrituraEnCurso(client, srv.baseUrl, cookie), "X5: con una tarea de la ventana en marcha, hay escritura en curso");
            Process orden = startCli(javaExe, ideClasses, home, testDir, Map.of("FAKE_AGENT_MODE", "no_changes",
                    "FAKE_AGENT_COUNTER_FILE", agentCounter.toString()),
                    "ask", "demo", "Otra cosa", "--write", "--no-update");
            String ordenOut = new String(orden.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(2, orden.waitFor(), "ventana + orden: la orden sale con 2: " + ordenOut);
            assertContains(ordenOut, "Ya hay una tarea de escritura", "ventana + orden: la frase dice por que");
            assertEquals("1", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "la orden rechazada no lanza el agente");
            // Ventana y ventana: sigue el 409 de siempre
            a1cPost(client, srv.baseUrl, cookie, "repo=demo&write=true&noUpdate=true", "Otra cosa", 409);
            String done1 = waitAskDone(client, srv.baseUrl, cookie, jsonString(launch1, "runId"), 30_000);
            assertContains(done1, "\"resultado\":\"PASA\"", "ventana + orden: la primera acaba bien");
            assertEquals("completed", jsonString(done1, "status"), "ventana + orden: el run termina bien");
            assertTrue(!escrituraEnCurso(client, srv.baseUrl, cookie), "X5: acabada la tarea de la ventana ya no hay escritura en curso");

            // Orden primero, ventana despues: la ventana recibe 409 con la frase y la orden acaba bien
            Map<String, String> envOrden = new java.util.HashMap<>(lento);
            envOrden.put("FAKE_AGENT_MARKER_FILE", markerOrden.toString());
            Process primera = startCli(javaExe, ideClasses, home, testDir, envOrden,
                    "ask", "demo", "Arregla de nuevo", "--write", "--no-update", "--test", "BarTest#suma", "--json");
            try {
                waitForFileExists(markerOrden, 20_000);
                assertTrue(escrituraEnCurso(client, srv.baseUrl, cookie), "X5: con una tarea de la orden en marcha (otro proceso), hay escritura en curso");
                assertTrue(escrituraEnCurso(client, srv.baseUrl, cookie), "X5: mirarlo no suelta el cerrojo de la orden");
                String rechazo = a1cPost(client, srv.baseUrl, cookie,
                        "repo=demo&write=true&noUpdate=true&test=" + encode("BarTest#suma"), "Otra cosa", 409);
                assertContains(rechazo, "Ya hay una tarea de escritura", "orden + ventana: la frase dice por que");
                a1cPost(client, srv.baseUrl, cookie, "repo=demo&noUpdate=true&reintentar=true", "", 409);
                String primeraOut = new String(primera.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertEquals(0, primera.waitFor(), "orden + ventana: la orden acaba bien: " + primeraOut);
                assertContains(primeraOut, "\"resultado\":\"PASA\"", "orden + ventana: la orden da PASA");
                assertTrue(!escrituraEnCurso(client, srv.baseUrl, cookie), "X5: acabada la orden ya no hay escritura en curso");
            } finally {
                primera.destroyForcibly();
            }
            assertEquals("2", Files.readString(agentCounter, StandardCharsets.UTF_8).trim(), "solo dos lanzamientos del agente");
        }
    }

    /** X5: GET /api/agent/escritura: si hay una tarea de escritura en curso en el repo (la ventana, otra ventana o la orden). */
    private static boolean escrituraEnCurso(HttpClient client, String baseUrl, String cookie) throws Exception {
        HttpResponse<String> res = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/agent/escritura?repo=demo")).header("Cookie", cookie).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, res.statusCode(), "GET /api/agent/escritura -> " + res.body());
        assertContains(res.body(), "\"repo\":\"demo\"", "X5: la respuesta dice de que repo habla");
        return jsonBool(res.body(), "enCurso");
    }

    private static String gitOut(Path repo, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        var res = ide.ExternalProcess.run(cmd, repo, 10_000);
        assertEquals(0, res.exitCode(), "git " + String.join(" ", args));
        return res.stdout();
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
