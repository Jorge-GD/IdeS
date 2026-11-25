import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LineMap;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class Bench {

    private static final Path WORKSPACE = Path.of("").toAbsolutePath().normalize();
    private static final Path BENCH_ROOT = WORKSPACE.resolve(".test-home/bench");
    private static final Path BUILD_CLASSES = WORKSPACE.resolve("build/classes");
    private static final Path REPORT_FILE = WORKSPACE.resolve("docs/revision/base.md");
    private static final String JAVA_EXE = ProcessHandle.current().info().command().orElse("java");
    private static final Pattern URL_PATTERN =
            Pattern.compile("http://127\\.0\\.0\\.1:(\\d+)/\\?token=([0-9a-fA-F]+)");

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--only-size".equals(args[0])) {
            SizeAndDepsResult sizeDeps = analyzeCodebase();
            for (PkgEdge e : sizeDeps.packageEdges()) {
                System.out.println(e.from() + " -> " + e.to() + " (" + e.fileCount() + ")");
            }
            System.out.println("CYCLES=" + sizeDeps.cycles());
            return;
        }
        deleteTree(BENCH_ROOT);
        Files.createDirectories(BENCH_ROOT);
        Files.createDirectories(REPORT_FILE.getParent());

        try {
            String commitFull = runSimple(WORKSPACE, "git", "rev-parse", "HEAD").trim();
            String commitShort = runSimple(WORKSPACE, "git", "rev-parse", "--short", "HEAD").trim();
            String branch = runSimple(WORKSPACE, "git", "rev-parse", "--abbrev-ref", "HEAD").trim();

            Path testClasses = BENCH_ROOT.resolve("test-classes");
            compileHelpers(testClasses);

            Path home = BENCH_ROOT.resolve("home");
            Path demoRepo = BENCH_ROOT.resolve("demo-repo");
            Path navRepo = BENCH_ROOT.resolve("nav-repo");
            copyTree(WORKSPACE.resolve("tests/fixtures/demo-repo"), demoRepo);
            copyTree(WORKSPACE.resolve("tests/fixtures/nav-repo"), navRepo);
            initGitRepo(demoRepo);
            initGitRepo(navRepo);

            setupBenchHome(home, testClasses);
            runIdeSh(home, BENCH_ROOT, "repo", "add", "demo", demoRepo.toString());
            runCliDirect(home, BENCH_ROOT, "repo", "add", "nav", navRepo.toString());
            configureDemoTasks(home, testClasses);

            System.out.println("[Bench 1/7] Arranque CLI (ide repo list)...");
            CliBenchResult cliBench = measureCliStartup(home);

            System.out.println("[Bench 2/7] Arranque del servidor (ide serve)...");
            ServerStartupResult srvStartup = measureServerStartup(home);

            System.out.println("[Bench 3/7] RSS del servidor en reposo (30s) y tras sesion con guion...");
            ServerRssResult rssResult = measureServerRss(home, navRepo);

            System.out.println("[Bench 4/7] Peticiones HTTP/min con ventana abierta y quieta...");
            IdleHttpResult idleHttp = measureIdleWindowRequests(home);

            System.out.println("[Bench 5/7] Indexacion de navegacion en nav-repo...");
            NavIndexResult navBench = measureNavIndexing();

            System.out.println("[Bench 6/7] Duracion de RunTests y NavTests...");
            TestRunResult runTestsRes = measureTestSuite("tests/RunTests.java");
            TestRunResult navTestsRes = measureTestSuite("tests/NavTests.java");

            System.out.println("[Bench 7/7] Tamano de codigo, metodos > 60 lineas y dependencias...");
            SizeAndDepsResult sizeDeps = analyzeCodebase();

            String markdown = renderMarkdown(
                    commitFull, commitShort, branch,
                    cliBench, srvStartup, rssResult, idleHttp, navBench,
                    runTestsRes, navTestsRes, sizeDeps);
            Files.writeString(REPORT_FILE, markdown, StandardCharsets.UTF_8);

            System.out.println();
            System.out.println("Informe escrito en " + WORKSPACE.relativize(REPORT_FILE));
            System.out.printf(Locale.ROOT,
                    "CLI median=%d ms (direct=%d ms) | Serve median=%d ms | RSS idle=%.2f MB, active=%.2f MB | Idle req/min=%d | Nav first=%d ms (inc=%d ms) | RunTests=%.2fs | NavTests=%.2fs%n",
                    cliBench.wrapperMedianMs, cliBench.directMedianMs,
                    srvStartup.medianMs,
                    rssResult.idleRssKb / 1024.0, rssResult.activeRssKb / 1024.0,
                    idleHttp.totalPerMin,
                    navBench.coldMs, navBench.incrementalMs,
                    runTestsRes.durationMs / 1000.0, navTestsRes.durationMs / 1000.0);

            if (runTestsRes.exitCode != 0 || navTestsRes.exitCode != 0) {
                throw new IllegalStateException("Alguna suite de tests fallo en la base.");
            }
        } finally {
            deleteTree(BENCH_ROOT);
        }
    }

    private static void compileHelpers(Path testClasses) throws IOException {
        Files.createDirectories(testClasses);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) {
            throw new IllegalStateException("javac no disponible");
        }
        int rc = javac.run(null, System.out, System.err,
                "-encoding", "UTF-8",
                "-d", testClasses.toString(),
                WORKSPACE.resolve("tests/FakeAgent.java").toString(),
                WORKSPACE.resolve("tests/FakeTask.java").toString());
        if (rc != 0) {
            throw new IllegalStateException("Error compilando FakeAgent/FakeTask: rc=" + rc);
        }
    }

    private static void setupBenchHome(Path home, Path testClasses) throws IOException {
        Files.createDirectories(home);
        Properties p = new Properties();
        String agentCmd = "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeAgent";
        p.setProperty("agent.command", agentCmd);
        p.setProperty("agent.args.base", "");
        p.setProperty("agent.args.readonly", "");
        p.setProperty("agent.args.write", "");
        p.setProperty("agent.flag.model", "");
        p.setProperty("agent.flag.effort", "");
        p.setProperty("agent.flag.agent", "");
        p.setProperty("agent.model", "");
        p.setProperty("agent.effort", "");
        p.setProperty("agent.timeoutSec", "15");
        p.setProperty("agent.retries", "0");
        p.setProperty("handoff.model", "");
        p.setProperty("handoff.update", "auto");
        p.setProperty("handoff.maxBytes", "12000");
        try (var w = Files.newBufferedWriter(home.resolve("config.properties"), StandardCharsets.UTF_8)) {
            p.store(w, null);
        }
    }

    private static void configureDemoTasks(Path home, Path testClasses) throws IOException {
        String fakeTaskPrefix = "\"" + JAVA_EXE.replace("\\", "/") + "\" -cp \""
                + testClasses.toString().replace("\\", "/") + "\" FakeTask";
        String tareas = """
                build.cmd=%s print --line "BENCH_BUILD_OK"
                build.kind=build
                test.cmd=%s print --line "BENCH_TEST_OK"
                test.kind=plain
                """.formatted(fakeTaskPrefix, fakeTaskPrefix);
        Files.writeString(home.resolve("repos/demo/tareas.properties"), tareas, StandardCharsets.UTF_8);
    }

    private static void initGitRepo(Path repoDir) throws Exception {
        runSimple(repoDir, "git", "init", "-q");
        runSimple(repoDir, "git", "config", "user.email", "bench@example.com");
        runSimple(repoDir, "git", "config", "user.name", "Bench User");
        runSimple(repoDir, "git", "add", ".");
        runSimple(repoDir, "git", "commit", "-q", "-m", "bench init");
    }

    private record CliBenchResult(List<Long> wrapperRunsMs, long wrapperMedianMs, long wrapperMinMs, long wrapperMaxMs,
                                  List<Long> directRunsMs, long directMedianMs) {}

    private static CliBenchResult measureCliStartup(Path home) throws Exception {
        // Warmup via ide.sh (compiles build/classes if needed and warms OS page cache)
        runIdeSh(home, BENCH_ROOT, "repo", "list");

        List<Long> wrapper = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            long t0 = System.nanoTime();
            String out = runIdeSh(home, BENCH_ROOT, "repo", "list");
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            if (!out.contains("demo") || !out.contains("nav")) {
                throw new IllegalStateException("Salida inesperada de ide.sh repo list: " + out);
            }
            wrapper.add(ms);
        }

        List<Long> direct = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            long t0 = System.nanoTime();
            String out = runCliDirect(home, BENCH_ROOT, "repo", "list");
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            if (!out.contains("demo")) {
                throw new IllegalStateException("Salida inesperada de CLI directo: " + out);
            }
            direct.add(ms);
        }

        return new CliBenchResult(
                wrapper, median(wrapper), Collections.min(wrapper), Collections.max(wrapper),
                direct, median(direct));
    }

    private record ServerStartupResult(List<Long> runsMs, long medianMs) {}

    private static ServerStartupResult measureServerStartup(Path home) throws Exception {
        Path cwd = BENCH_ROOT.resolve("srv-startup-cwd");
        Files.createDirectories(cwd);
        List<Long> runs = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            long t0 = System.nanoTime();
            ProcessBuilder pb = new ProcessBuilder(WORKSPACE.resolve("ide.sh").toString(), "serve");
            pb.directory(cwd.toFile());
            pb.redirectErrorStream(true);
            pb.environment().put("IDEFALSO_HOME", home.toString());
            Process proc = pb.start();
            try {
                waitForServerReady(proc, 10_000L);
                long ms = (System.nanoTime() - t0) / 1_000_000L;
                runs.add(ms);
            } finally {
                killTree(proc);
            }
        }
        return new ServerStartupResult(runs, median(runs));
    }

    private record ServerRssResult(
            long idleRssKb, long idleHwmKb, long idleHeapUsed, long idleHeapMax,
            long activeRssKb, long activeHwmKb, long activeHeapUsed, long activeHeapMax) {}

    private static ServerRssResult measureServerRss(Path home, Path navRepo) throws Exception {
        Path cwd = BENCH_ROOT.resolve("srv-rss-cwd");
        Files.createDirectories(cwd);
        Process proc = startServerDirect(home, cwd, Map.of("FAKE_AGENT_MODE", "reply"));
        try {
            ServerInfo info = waitForServerReady(proc, 10_000L);
            String cookie = authenticateCookie(info.baseUrl(), info.token());
            HttpClient client = HttpClient.newHttpClient();

            Thread.sleep(30_000L);
            long idleRssKb = readProcStatusKb(proc.pid(), "VmRSS:");
            long idleHwmKb = readProcStatusKb(proc.pid(), "VmHWM:");
            String idleStatus = getString(client, info.baseUrl() + "/api/status", cookie);
            long idleHeapUsed = jsonLong(idleStatus, "heapUsedBytes");
            long idleHeapMax = jsonLong(idleStatus, "heapMaxBytes");

            // Guion: 5 ficheros, 3 preguntas FakeAgent, 2 tareas, 5 busquedas en la paleta
            List<String> files = List.of(
                    "src/com/acme/model/Order.java",
                    "src/com/acme/service/OrderService.java",
                    "src/com/acme/model/OrderStatus.java",
                    "src/com/acme/model/DiscountPolicy.java",
                    "src/com/acme/repo/OrderRepository.java"
            );
            for (String f : files) {
                if (Files.exists(navRepo.resolve(f))) {
                    getString(client, info.baseUrl() + "/api/files/read?repo=nav&path=" + enc(f), cookie);
                    getString(client, info.baseUrl() + "/api/nav/outline?repo=nav&file=" + enc(f), cookie);
                }
            }

            for (int i = 1; i <= 3; i++) {
                String askBody = "Pregunta de benchmark #" + i + " sobre demo";
                HttpResponse<String> askResp = postText(
                        client,
                        info.baseUrl() + "/api/agent/ask?repo=demo&write=false&noUpdate=true",
                        cookie,
                        askBody);
                if (askResp.statusCode() != 202) {
                    throw new IllegalStateException("ask fallo: " + askResp.statusCode() + " " + askResp.body());
                }
                String runId = jsonString(askResp.body(), "runId");
                waitAskDone(client, info.baseUrl(), cookie, runId);
            }

            for (String task : List.of("build", "test")) {
                HttpResponse<String> taskResp = postText(
                        client,
                        info.baseUrl() + "/api/tasks/run?repo=demo&task=" + enc(task),
                        cookie,
                        "");
                if (taskResp.statusCode() != 202) {
                    throw new IllegalStateException("task fallo: " + taskResp.statusCode() + " " + taskResp.body());
                }
                String runId = jsonString(taskResp.body(), "runId");
                waitTaskDone(client, info.baseUrl(), cookie, runId);
            }

            List<String> queries = List.of("Order", "Service", "add", "calc", "Status");
            for (String q : queries) {
                getString(client, info.baseUrl() + "/api/files/search?repo=nav&mode=name&q=" + enc(q) + "&limit=25", cookie);
                getString(client, info.baseUrl() + "/api/nav/symbols?repo=nav&q=" + enc(q) + "&limit=25", cookie);
            }

            long activeRssKb = readProcStatusKb(proc.pid(), "VmRSS:");
            long activeHwmKb = readProcStatusKb(proc.pid(), "VmHWM:");
            String activeStatus = getString(client, info.baseUrl() + "/api/status", cookie);
            long activeHeapUsed = jsonLong(activeStatus, "heapUsedBytes");
            long activeHeapMax = jsonLong(activeStatus, "heapMaxBytes");

            return new ServerRssResult(
                    idleRssKb, idleHwmKb, idleHeapUsed, idleHeapMax,
                    activeRssKb, activeHwmKb, activeHeapUsed, activeHeapMax);
        } finally {
            killTree(proc);
        }
    }

    private record IdleHttpResult(int totalPerMin, Map<String, Long> byPath, String browserUsed, String note) {}

    private static IdleHttpResult measureIdleWindowRequests(Path home) throws Exception {
        String browser = findHeadlessBrowser();
        Path cwd = BENCH_ROOT.resolve("srv-idle-cwd");
        Files.createDirectories(cwd);
        Process srvProc = startServerDirect(home, cwd, Map.of());
        HttpServer proxy = null;
        Process browserProc = null;
        try {
            ServerInfo srv = waitForServerReady(srvProc, 10_000L);
            Map<String, LongAdder> counts = new ConcurrentHashMap<>();
            HttpClient proxyClient = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

            InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
            proxy = HttpServer.create(new InetSocketAddress(loopback, 0), 64);
            int proxyPort = proxy.getAddress().getPort();
            proxy.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            proxy.createContext("/", ex -> forwardAndCount(ex, srv.port(), proxyPort, proxyClient, counts));
            proxy.start();

            String proxyUrl = "http://127.0.0.1:" + proxyPort + "/?token=" + srv.token();
            Path profileDir = BENCH_ROOT.resolve("chrome-profile");
            Files.createDirectories(profileDir);

            List<String> cmd = List.of(
                    browser,
                    "--headless=new",
                    "--disable-gpu",
                    "--no-sandbox",
                    "--disable-background-timer-throttling",
                    "--disable-renderer-backgrounding",
                    "--user-data-dir=" + profileDir,
                    "--remote-debugging-port=0",
                    proxyUrl
            );

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            browserProc = pb.start();
            // Drain browser stdout/stderr asynchronously
            Process bpRef = browserProc;
            Thread drainer = Thread.ofVirtual().start(() -> {
                try (var is = bpRef.getInputStream()) {
                    is.readAllBytes();
                } catch (IOException ignored) {
                }
            });

            // Wait 6s for initial page load + init() burst to settle
            Thread.sleep(6_000L);
            counts.clear();

            // Measure exact 60s window with browser tab open and idle
            Thread.sleep(60_000L);

            Map<String, Long> snapshot = new TreeMap<>();
            long total = 0;
            for (var e : counts.entrySet()) {
                long v = e.getValue().sum();
                if (v > 0) {
                    snapshot.put(e.getKey(), v);
                    total += v;
                }
            }
            if (total == 0) {
                throw new IllegalStateException("El navegador no genero peticiones en 60s con " + browser);
            }
            drainer.interrupt();
            String note = "2 repos registrados (demo, nav), 0 tareas kind=service activas. "
                    + "Nota: app.js:1522 lanza refreshGuardianAndStatus cada 5 s (GET /api/guardian/status + GET /api/status); "
                    + "si el repo activo tuviera N tareas kind=service con puerto, checkServicePorts añadiria N*12 req/min adicionales.";
            return new IdleHttpResult((int) total, snapshot, browser, note);
        } finally {
            killTree(browserProc);
            if (proxy != null) {
                proxy.stop(0);
            }
            killTree(srvProc);
        }
    }

    private static void forwardAndCount(
            HttpExchange ex,
            int targetPort,
            int proxyPort,
            HttpClient client,
            Map<String, LongAdder> counts) throws IOException {
        try (ex) {
            URI reqUri = ex.getRequestURI();
            String path = reqUri.getPath();
            counts.computeIfAbsent(path, k -> new LongAdder()).increment();

            String targetQuery = reqUri.getRawQuery() == null ? "" : "?" + reqUri.getRawQuery();
            URI targetUri = URI.create("http://127.0.0.1:" + targetPort + reqUri.getRawPath() + targetQuery);
            byte[] body = ex.getRequestBody().readAllBytes();
            HttpRequest.Builder rb = HttpRequest.newBuilder(targetUri)
                    .method(ex.getRequestMethod(),
                            body.length == 0 ? HttpRequest.BodyPublishers.noBody()
                                    : HttpRequest.BodyPublishers.ofByteArray(body));
            for (var entry : ex.getRequestHeaders().entrySet()) {
                String name = entry.getKey();
                if (name.equalsIgnoreCase("Host") || name.equalsIgnoreCase("Content-Length")
                        || name.equalsIgnoreCase("Connection")) {
                    continue;
                }
                for (String val : entry.getValue()) {
                    if (name.equalsIgnoreCase("Origin")) {
                        val = val.replace(":" + proxyPort, ":" + targetPort);
                    }
                    rb.header(name, val);
                }
            }
            HttpResponse<byte[]> resp = client.send(rb.build(), HttpResponse.BodyHandlers.ofByteArray());
            Headers outHeaders = ex.getResponseHeaders();
            for (var h : resp.headers().map().entrySet()) {
                String k = h.getKey();
                if (k.equalsIgnoreCase("Transfer-Encoding") || k.equalsIgnoreCase("Content-Length")) {
                    continue;
                }
                for (String v : h.getValue()) {
                    outHeaders.add(k, v);
                }
            }
            byte[] respBody = resp.body();
            ex.sendResponseHeaders(resp.statusCode(), respBody.length == 0 ? -1 : respBody.length);
            if (respBody.length > 0) {
                ex.getResponseBody().write(respBody);
            }
        } catch (Exception e) {
            byte[] msg = ("Proxy error: " + e.getMessage()).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(502, msg.length);
            ex.getResponseBody().write(msg);
        }
    }

    private record NavIndexResult(
            int totalFiles, int parsedFilesCold, long coldMs,
            long warmMedianMs, List<Long> warmRunsMs,
            long incrementalMs, int incrementalParsed, int incrementalSkipped) {}

    private static NavIndexResult measureNavIndexing() throws Exception {
        Path navCopy = BENCH_ROOT.resolve("nav-index-copy");
        copyTree(WORKSPACE.resolve("tests/fixtures/nav-repo"), navCopy);

        try (URLClassLoader cl = new URLClassLoader(new URL[]{BUILD_CLASSES.toUri().toURL()},
                Bench.class.getClassLoader())) {
            Class<?> javaIndexCls = cl.loadClass("ide.nav.JavaIndex");
            Method openMethod = javaIndexCls.getMethod("open", Path.class);
            Method updateMethod = javaIndexCls.getMethod("update");

            Object idxCold = openMethod.invoke(null, navCopy);
            long t0 = System.nanoTime();
            Object statsCold = updateMethod.invoke(idxCold);
            long coldMs = (System.nanoTime() - t0) / 1_000_000L;

            Class<?> statsCls = statsCold.getClass();
            int totalFiles = (int) statsCls.getMethod("totalFiles").invoke(statsCold);
            int parsedCold = (int) statsCls.getMethod("parsedFiles").invoke(statsCold);

            List<Long> warmRuns = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                Object idxWarm = openMethod.invoke(null, navCopy);
                long w0 = System.nanoTime();
                updateMethod.invoke(idxWarm);
                warmRuns.add((System.nanoTime() - w0) / 1_000_000L);
            }

            // Incremental: touch 1 file on idxCold
            Path touched = navCopy.resolve("src/com/acme/model/Order.java");
            FileTime prev = Files.getLastModifiedTime(touched);
            Files.setLastModifiedTime(touched, FileTime.from(prev.toInstant().plusSeconds(5)));

            long inc0 = System.nanoTime();
            Object statsInc = updateMethod.invoke(idxCold);
            long incMs = (System.nanoTime() - inc0) / 1_000_000L;
            int incParsed = (int) statsCls.getMethod("parsedFiles").invoke(statsInc);
            int incSkipped = (int) statsCls.getMethod("skippedFiles").invoke(statsInc);

            return new NavIndexResult(
                    totalFiles, parsedCold, coldMs,
                    median(warmRuns), warmRuns,
                    incMs, incParsed, incSkipped);
        }
    }

    private record TestRunResult(String target, int exitCode, long durationMs, String summaryLine) {}

    private static TestRunResult measureTestSuite(String scriptRel) throws Exception {
        long t0 = System.nanoTime();
        ProcessBuilder pb = new ProcessBuilder(JAVA_EXE, scriptRel);
        pb.directory(WORKSPACE.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc = p.waitFor();
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        String summary = "(sin resumen)";
        for (String line : output.split("\\R")) {
            if (line.startsWith("Resumen:")) {
                summary = line.trim();
            }
        }
        if (rc != 0) {
            System.out.println(output);
        }
        return new TestRunResult(scriptRel, rc, ms, summary);
    }

    private record ClassSize(String relPath, String pkg, int lines) {}

    private record MethodSize(String relPath, String className, String methodName, int startLine, int endLine, int lines) {}

    private record PkgEdge(String from, String to, int fileCount) {}

    private record SizeAndDepsResult(
            int totalJavaFiles, int totalJavaLines,
            List<ClassSize> top10Classes,
            List<MethodSize> longMethods,
            Map<String, Integer> packageFileCounts,
            List<PkgEdge> packageEdges,
            List<List<String>> cycles,
            Map<String, Integer> webAndTestLines) {}

    private static SizeAndDepsResult analyzeCodebase() throws Exception {
        Path srcIde = WORKSPACE.resolve("src/ide");
        List<Path> javaFiles;
        try (Stream<Path> walk = Files.walk(srcIde)) {
            javaFiles = walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }

        List<ClassSize> allClasses = new ArrayList<>();
        int totalJavaLines = 0;
        for (Path f : javaFiles) {
            int lines = Files.readAllLines(f, StandardCharsets.UTF_8).size();
            totalJavaLines += lines;
            String rel = WORKSPACE.relativize(f).toString().replace('\\', '/');
            allClasses.add(new ClassSize(rel, "", lines));
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        List<MethodSize> longMethods = new ArrayList<>();
        Map<String, String> pathToPkg = new HashMap<>();
        Map<String, Set<String>> knownSimpleNamesByPkg = new HashMap<>();
        Map<String, Set<String>> fileImports = new HashMap<>();
        Map<String, Set<String>> fileIdentifiers = new HashMap<>();
        Map<String, Integer> pkgFileCounts = new TreeMap<>();

        try (StandardJavaFileManager fm = compiler.getStandardFileManager(diags, Locale.ROOT, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromPaths(javaFiles);
            JavacTask task = (JavacTask) compiler.getTask(null, fm, diags, List.of("-proc:none"), null, units);
            Trees trees = Trees.instance(task);
            SourcePositions positions = trees.getSourcePositions();
            Iterable<? extends CompilationUnitTree> parsed = task.parse();

            for (CompilationUnitTree cu : parsed) {
                Path filePath = Path.of(cu.getSourceFile().toUri()).toAbsolutePath().normalize();
                String rel = WORKSPACE.relativize(filePath).toString().replace('\\', '/');
                String pkg = cu.getPackageName() == null ? "(default)" : cu.getPackageName().toString();
                pathToPkg.put(rel, pkg);
                pkgFileCounts.merge(pkg, 1, Integer::sum);

                Set<String> imports = new HashSet<>();
                for (ImportTree imp : cu.getImports()) {
                    imports.add(imp.getQualifiedIdentifier().toString());
                }
                fileImports.put(rel, imports);

                Set<String> ids = new HashSet<>();
                LineMap lineMap = cu.getLineMap();
                Deque<String> classStack = new ArrayDeque<>();

                new TreePathScanner<Void, Void>() {
                    @Override
                    public Void visitClass(ClassTree node, Void unused) {
                        String name = node.getSimpleName().toString();
                        if (!name.isEmpty()) {
                            knownSimpleNamesByPkg.computeIfAbsent(pkg, k -> new HashSet<>()).add(name);
                            classStack.push(name);
                        }
                        try {
                            return super.visitClass(node, unused);
                        } finally {
                            if (!name.isEmpty()) {
                                classStack.pop();
                            }
                        }
                    }

                    @Override
                    public Void visitMethod(MethodTree node, Void unused) {
                        long startPos = positions.getStartPosition(cu, node);
                        long endPos = positions.getEndPosition(cu, node);
                        if (startPos >= 0 && endPos >= startPos) {
                            int startLine = (int) lineMap.getLineNumber(startPos);
                            int endLine = (int) lineMap.getLineNumber(endPos);
                            int len = endLine - startLine + 1;
                            if (len > 60) {
                                String cls = classStack.isEmpty() ? "?" : String.join(".", reverseList(classStack));
                                String mName = "<init>".equals(node.getName().toString())
                                        ? cls + " (ctor)" : node.getName().toString();
                                longMethods.add(new MethodSize(rel, cls, mName, startLine, endLine, len));
                            }
                        }
                        return super.visitMethod(node, unused);
                    }

                    @Override
                    public Void visitIdentifier(IdentifierTree node, Void unused) {
                        ids.add(node.getName().toString());
                        return super.visitIdentifier(node, unused);
                    }

                    @Override
                    public Void visitImport(ImportTree node, Void unused) {
                        return null;
                    }

                    @Override
                    public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                        if (node == cu.getPackageName()) {
                            return null;
                        }
                        String full = node.toString();
                        if (full.startsWith("ide.")) {
                            ids.add(full);
                        }
                        return super.visitMemberSelect(node, unused);
                    }

                    @Override
                    public Void visitAnnotation(AnnotationTree node, Void unused) {
                        return super.visitAnnotation(node, unused);
                    }
                }.scan(cu, null);

                fileIdentifiers.put(rel, ids);
            }
        }

        List<ClassSize> enrichedClasses = allClasses.stream()
                .map(c -> new ClassSize(c.relPath(), pathToPkg.getOrDefault(c.relPath(), ""), c.lines()))
                .sorted(Comparator.comparingInt(ClassSize::lines).reversed().thenComparing(ClassSize::relPath))
                .limit(10)
                .toList();

        longMethods.sort(Comparator.comparingInt(MethodSize::lines).reversed()
                .thenComparing(MethodSize::relPath)
                .thenComparingInt(MethodSize::startLine));

        // Build package dependency graph across ide* packages
        Set<String> allPkgs = new TreeSet<>(pkgFileCounts.keySet());
        Map<String, Map<String, Integer>> edgeCounts = new TreeMap<>();
        for (String p : allPkgs) {
            edgeCounts.put(p, new TreeMap<>());
        }

        for (String rel : pathToPkg.keySet()) {
            String fromPkg = pathToPkg.get(rel);
            Set<String> depsOfFile = new HashSet<>();

            for (String imp : fileImports.getOrDefault(rel, Set.of())) {
                if (imp.endsWith(".*")) {
                    String candidatePkg = imp.substring(0, imp.length() - 2);
                    if (allPkgs.contains(candidatePkg) && !candidatePkg.equals(fromPkg)) {
                        depsOfFile.add(candidatePkg);
                    }
                } else {
                    int dot = imp.lastIndexOf('.');
                    if (dot > 0) {
                        String candidatePkg = imp.substring(0, dot);
                        if (allPkgs.contains(candidatePkg) && !candidatePkg.equals(fromPkg)) {
                            depsOfFile.add(candidatePkg);
                        }
                    }
                }
            }

            // Also detect qualified usages like ide.nav.Foo without import
            for (String id : fileIdentifiers.getOrDefault(rel, Set.of())) {
                if (id.startsWith("ide.")) {
                    int dot = id.lastIndexOf('.');
                    if (dot > 0) {
                        String candidatePkg = id.substring(0, dot);
                        if (allPkgs.contains(candidatePkg) && !candidatePkg.equals(fromPkg)) {
                            depsOfFile.add(candidatePkg);
                        }
                    }
                }
            }

            for (String toPkg : depsOfFile) {
                edgeCounts.get(fromPkg).merge(toPkg, 1, Integer::sum);
            }
        }

        List<PkgEdge> pkgEdges = new ArrayList<>();
        Map<String, Set<String>> adj = new TreeMap<>();
        for (String from : allPkgs) {
            adj.put(from, new TreeSet<>());
            for (var e : edgeCounts.get(from).entrySet()) {
                pkgEdges.add(new PkgEdge(from, e.getKey(), e.getValue()));
                adj.get(from).add(e.getKey());
            }
        }

        List<List<String>> cycles = findCyclesTarjan(allPkgs, adj);

        Map<String, Integer> webAndTestLines = new LinkedHashMap<>();
        for (String p : List.of(
                "src/ide/web/app.js", "src/ide/web/core.js", "src/ide/web/index.html", "src/ide/web/styles.css",
                "ide.sh", "ide.ps1", "prueba-vdi.ps1",
                "tests/RunTests.java", "tests/ServerHttpTests.java", "tests/NavSuite.java",
                "tests/UnitChecks.java", "tests/FakeAgent.java", "tests/FakeTask.java", "tests/web/core.test.js")) {
            Path path = WORKSPACE.resolve(p);
            if (Files.isRegularFile(path)) {
                webAndTestLines.put(p, Files.readAllLines(path, StandardCharsets.UTF_8).size());
            }
        }

        return new SizeAndDepsResult(
                javaFiles.size(), totalJavaLines,
                enrichedClasses, longMethods, pkgFileCounts, pkgEdges, cycles, webAndTestLines);
    }

    private static List<List<String>> findCyclesTarjan(Set<String> nodes, Map<String, Set<String>> adj) {
        Map<String, Integer> indexMap = new HashMap<>();
        Map<String, Integer> lowMap = new HashMap<>();
        Deque<String> stack = new ArrayDeque<>();
        Set<String> onStack = new HashSet<>();
        AtomicInteger nextIndex = new AtomicInteger(0);
        List<List<String>> sccs = new ArrayList<>();

        for (String v : nodes) {
            if (!indexMap.containsKey(v)) {
                tarjanDfs(v, adj, indexMap, lowMap, stack, onStack, nextIndex, sccs);
            }
        }
        return sccs;
    }

    private static void tarjanDfs(
            String v,
            Map<String, Set<String>> adj,
            Map<String, Integer> indexMap,
            Map<String, Integer> lowMap,
            Deque<String> stack,
            Set<String> onStack,
            AtomicInteger nextIndex,
            List<List<String>> sccs) {
        int idx = nextIndex.getAndIncrement();
        indexMap.put(v, idx);
        lowMap.put(v, idx);
        stack.push(v);
        onStack.add(v);

        for (String w : adj.getOrDefault(v, Set.of())) {
            if (!indexMap.containsKey(w)) {
                tarjanDfs(w, adj, indexMap, lowMap, stack, onStack, nextIndex, sccs);
                lowMap.put(v, Math.min(lowMap.get(v), lowMap.get(w)));
            } else if (onStack.contains(w)) {
                lowMap.put(v, Math.min(lowMap.get(v), indexMap.get(w)));
            }
        }

        if (lowMap.get(v).equals(indexMap.get(v))) {
            List<String> comp = new ArrayList<>();
            while (true) {
                String w = stack.pop();
                onStack.remove(w);
                comp.add(w);
                if (w.equals(v)) {
                    break;
                }
            }
            if (comp.size() > 1) {
                Collections.reverse(comp);
                sccs.add(comp);
            }
        }
    }

    private static String renderMarkdown(
            String commitFull, String commitShort, String branch,
            CliBenchResult cli, ServerStartupResult srvStartup, ServerRssResult rss,
            IdleHttpResult idle, NavIndexResult nav,
            TestRunResult runTests, TestRunResult navTests,
            SizeAndDepsResult sizeDeps) {
        String now = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z")
                .withZone(ZoneId.systemDefault()).format(Instant.now());
        String os = System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")";
        String jdk = System.getProperty("java.version") + " (" + System.getProperty("java.vm.name") + ")";

        StringBuilder sb = new StringBuilder();
        sb.append("# Revisión R1 — Fase 0: Medidas base\n\n");
        sb.append("- **Commit:** `").append(commitShort).append("` (`").append(commitFull).append("`, rama `").append(branch).append("`)\n");
        sb.append("- **Fecha:** ").append(now).append('\n');
        sb.append("- **Entorno:** ").append(os).append(", JDK ").append(jdk).append(", CPUs=")
                .append(Runtime.getRuntime().availableProcessors()).append('\n');
        sb.append("- **Nota de contrato:** `-XX:+UseCompactObjectHeaders` ya fue medido y descartado (~133 MB RSS con y sin el flag) y no se repite.\n\n");

        sb.append("## 1. Arranque de la CLI (`ide repo list`)\n\n");
        sb.append("| Modo | Mediana (ms) | Mín (ms) | Máx (ms) | 10 ejecuciones en caliente (ms) |\n");
        sb.append("|---|---:|---:|---:|---|\n");
        sb.append("| `./ide.sh repo list` (wrapper + JVM `-Xmx96m -XX:+UseSerialGC`) | ")
                .append(cli.wrapperMedianMs).append(" | ").append(cli.wrapperMinMs).append(" | ").append(cli.wrapperMaxMs)
                .append(" | ").append(joinMs(cli.wrapperRunsMs)).append(" |\n");
        sb.append("| `java -XX:+UseSerialGC -Xmx96m -cp build/classes ide.Ide repo list` | ")
                .append(cli.directMedianMs).append(" | ").append(Collections.min(cli.directRunsMs)).append(" | ")
                .append(Collections.max(cli.directRunsMs)).append(" | ").append(joinMs(cli.directRunsMs)).append(" |\n\n");

        sb.append("## 2. Arranque del servidor (`./ide.sh serve`)\n\n");
        sb.append("- Tiempo hasta imprimir la línea con la URL (`IdeFalso escuchando en http://127.0.0.1:...`), 3 ejecuciones en caliente:\n");
        sb.append("  - **Mediana:** **").append(srvStartup.medianMs).append(" ms**\n");
        sb.append("  - **Lecturas:** ").append(joinMs(srvStartup.runsMs)).append(" ms\n\n");

        sb.append("## 3. RSS y memoria del servidor (`-XX:+UseSerialGC -Xmx48m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=16m`)\n\n");
        sb.append("| Momento | VmRSS (kB) | VmRSS (MB) | VmHWM (kB) | VmHWM (MB) | Heap usado (MB) | Heap máx (MB) |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|\n");
        sb.append(String.format(Locale.ROOT,
                "| En reposo (30 s) | %d | %.2f | %d | %.2f | %.2f | %.2f |%n",
                rss.idleRssKb, rss.idleRssKb / 1024.0, rss.idleHwmKb, rss.idleHwmKb / 1024.0,
                rss.idleHeapUsed / (1024.0 * 1024.0), rss.idleHeapMax / (1024.0 * 1024.0)));
        sb.append(String.format(Locale.ROOT,
                "| Tras sesión con guion (5 ficheros, 3 `ask` FakeAgent, 2 tareas, 5 búsquedas paleta) | %d | %.2f | %d | %.2f | %.2f | %.2f |%n%n",
                rss.activeRssKb, rss.activeRssKb / 1024.0, rss.activeHwmKb, rss.activeHwmKb / 1024.0,
                rss.activeHeapUsed / (1024.0 * 1024.0), rss.activeHeapMax / (1024.0 * 1024.0)));

        sb.append("## 4. Peticiones HTTP por minuto con la ventana abierta y quieta\n\n");
        sb.append("- **Navegador:** `").append(idle.browserUsed).append("` (headless, pestaña abierta y quieta 60 s tras 6 s de asentamiento).\n");
        sb.append("- **Escenario:** ").append(idle.note).append('\n');
        sb.append("- **Total en 60 s:** **").append(idle.totalPerMin).append(" peticiones/min**\n\n");
        sb.append("| Ruta HTTP | Peticiones en 60 s |\n");
        sb.append("|---|---:|\n");
        for (var e : idle.byPath.entrySet()) {
            sb.append("| `").append(e.getKey()).append("` | ").append(e.getValue()).append(" |\n");
        }
        sb.append('\n');

        sb.append("## 5. Indexación de navegación (`tests/fixtures/nav-repo`, ").append(nav.totalFiles).append(" ficheros `.java`)\n\n");
        sb.append("| Operación | Tiempo (ms) | Detalle |\n");
        sb.append("|---|---:|---|\n");
        sb.append("| 1ª indexación (fría en esta JVM) | ").append(nav.coldMs)
                .append(" | parsed=").append(nav.parsedFilesCold).append("/").append(nav.totalFiles).append(" |\n");
        sb.append("| Indexación completa en caliente (mediana de 10) | ").append(nav.warmMedianMs)
                .append(" | valores: ").append(joinMs(nav.warmRunsMs)).append(" ms |\n");
        sb.append("| Reindexado incremental (1 fichero tocado) | ").append(nav.incrementalMs)
                .append(" | parsed=").append(nav.incrementalParsed).append(", skipped=").append(nav.incrementalSkipped).append(" |\n\n");

        sb.append("## 6. Duración de suites de tests\n\n");
        sb.append("| Suite | Código salida | Duración (ms) | Duración (s) | Resumen |\n");
        sb.append("|---|---:|---:|---:|---|\n");
        for (TestRunResult r : List.of(runTests, navTests)) {
            sb.append(String.format(Locale.ROOT, "| `java %s` | %d | %d | %.2f | %s |%n",
                    r.target, r.exitCode, r.durationMs, r.durationMs / 1000.0, r.summaryLine));
        }
        sb.append('\n');

        sb.append("## 7. Tamaño y dependencias del código\n\n");
        sb.append("- **Total en `src/ide/**`:** ").append(sizeDeps.totalJavaFiles).append(" ficheros `.java`, ")
                .append(sizeDeps.totalJavaLines).append(" líneas.\n\n");

        sb.append("### 7.1 Las 10 clases Java más largas (`src/ide/**`)\n\n");
        sb.append("| # | Fichero | Paquete | Líneas |\n");
        sb.append("|---:|---|---|---:|\n");
        int rank = 1;
        for (ClassSize cs : sizeDeps.top10Classes) {
            sb.append("| ").append(rank++).append(" | `").append(cs.relPath).append("` | `")
                    .append(cs.pkg).append("` | ").append(cs.lines).append(" |\n");
        }
        sb.append('\n');

        sb.append("### 7.2 Otros ficheros relevantes (web, scripts y tests)\n\n");
        sb.append("| Fichero | Líneas |\n");
        sb.append("|---|---:|\n");
        for (var e : sizeDeps.webAndTestLines.entrySet()) {
            sb.append("| `").append(e.getKey()).append("` | ").append(e.getValue()).append(" |\n");
        }
        sb.append('\n');

        sb.append("### 7.3 Métodos de más de 60 líneas en `src/ide/**` (AST `JavacTask.parse`)\n\n");
        sb.append("| # | Fichero | Clase | Método | Rango | Líneas |\n");
        sb.append("|---:|---|---|---|---|---:|\n");
        int mRank = 1;
        for (MethodSize ms : sizeDeps.longMethods) {
            sb.append("| ").append(mRank++).append(" | `").append(ms.relPath).append("` | `")
                    .append(ms.className).append("` | `").append(ms.methodName).append("` | L")
                    .append(ms.startLine).append("-L").append(ms.endLine).append(" | ").append(ms.lines).append(" |\n");
        }
        sb.append('\n');

        sb.append("### 7.4 Dependencias entre paquetes (`src/ide/**`) y ciclos\n\n");
        sb.append("| Paquete | Ficheros `.java` |\n");
        sb.append("|---|---:|\n");
        for (var e : sizeDeps.packageFileCounts.entrySet()) {
            sb.append("| `").append(e.getKey()).append("` | ").append(e.getValue()).append(" |\n");
        }
        sb.append('\n');

        sb.append("| Paquete origen | Paquete destino | Ficheros con dependencia |\n");
        sb.append("|---|---|---:|\n");
        for (PkgEdge edge : sizeDeps.packageEdges) {
            sb.append("| `").append(edge.from).append("` | `").append(edge.to).append("` | ")
                    .append(edge.fileCount).append(" |\n");
        }
        sb.append('\n');

        if (sizeDeps.cycles.isEmpty()) {
            sb.append("- **Ciclos entre paquetes:** **Ninguno** (grafo acíclico dirigido verificado con Tarjan SCC).\n");
        } else {
            sb.append("- **Ciclos entre paquetes detectados:** ").append(sizeDeps.cycles.size()).append('\n');
            for (List<String> cyc : sizeDeps.cycles) {
                sb.append("  - `").append(String.join(" <-> ", cyc)).append("`\n");
            }
        }
        return sb.toString();
    }

    private record ServerInfo(int port, String token, String baseUrl) {}

    private static Process startServerDirect(Path home, Path cwd, Map<String, String> extraEnv) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(
                JAVA_EXE,
                "-XX:+UseSerialGC",
                "-Xmx48m",
                "-XX:TieredStopAtLevel=1",
                "-XX:ReservedCodeCacheSize=16m",
                "-cp", BUILD_CLASSES.toString(),
                "ide.Ide",
                "serve"
        );
        pb.directory(cwd.toFile());
        pb.redirectErrorStream(true);
        pb.environment().put("IDEFALSO_HOME", home.toString());
        pb.environment().putAll(extraEnv);
        return pb.start();
    }

    private static ServerInfo waitForServerReady(Process proc, long timeoutMs) throws Exception {
        BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8));
        List<String> lines = new ArrayList<>();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive() && !br.ready()) {
                throw new IllegalStateException("Servidor termino prematuramente (exit=" + proc.exitValue()
                        + "): " + String.join("\n", lines));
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
                    // Drain remaining output asynchronously so stdout never blocks
                    Thread.ofVirtual().start(() -> {
                        try {
                            while (br.readLine() != null) {
                                // discard
                            }
                        } catch (IOException ignored) {
                        }
                    });
                    return new ServerInfo(port, token, "http://127.0.0.1:" + port);
                }
            } else {
                Thread.sleep(10);
            }
        }
        throw new IllegalStateException("Timeout esperando URL de ide serve: " + String.join("\n", lines));
    }

    private static String authenticateCookie(String baseUrl, String token) throws Exception {
        HttpClient noRedirect = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> resp = noRedirect.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/?token=" + token)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        String setCookie = resp.headers().firstValue("Set-Cookie")
                .orElseThrow(() -> new IllegalStateException("Falta Set-Cookie: status=" + resp.statusCode()));
        return setCookie.split(";", 2)[0].trim();
    }

    private static String getString(HttpClient client, String url, String cookie) throws Exception {
        HttpResponse<String> resp = client.send(
                HttpRequest.newBuilder(URI.create(url)).header("Cookie", cookie).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("GET " + url + " -> " + resp.statusCode() + ": " + resp.body());
        }
        return resp.body();
    }

    private static HttpResponse<String> postText(HttpClient client, String url, String cookie, String body)
            throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Cookie", cookie)
                        .POST(body == null || body.isEmpty()
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void waitAskDone(HttpClient client, String baseUrl, String cookie, String runId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            String body = getString(client, baseUrl + "/api/agent/runs/" + runId + "/output?offset=0", cookie);
            if (jsonBool(body, "done")) {
                return;
            }
            Thread.sleep(30);
        }
        throw new IllegalStateException("Timeout esperando fin de ask " + runId);
    }

    private static void waitTaskDone(HttpClient client, String baseUrl, String cookie, String runId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            String body = getString(client, baseUrl + "/api/tasks/runs/" + runId + "/output?offset=0", cookie);
            if (jsonBool(body, "done")) {
                return;
            }
            Thread.sleep(30);
        }
        throw new IllegalStateException("Timeout esperando fin de task " + runId);
    }

    private static String runIdeSh(Path home, Path cwd, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(WORKSPACE.resolve("ide.sh").toString());
        cmd.addAll(List.of(args));
        return runWithHome(home, cwd, cmd);
    }

    private static String runCliDirect(Path home, Path cwd, String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(JAVA_EXE);
        cmd.add("-XX:+UseSerialGC");
        cmd.add("-Xmx96m");
        cmd.add("-cp");
        cmd.add(BUILD_CLASSES.toString());
        cmd.add("ide.Ide");
        cmd.addAll(List.of(args));
        return runWithHome(home, cwd, cmd);
    }

    private static String runWithHome(Path home, Path cwd, List<String> cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd.toFile());
        pb.redirectErrorStream(true);
        pb.environment().put("IDEFALSO_HOME", home.toString());
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc = p.waitFor();
        if (rc != 0) {
            throw new IllegalStateException("Fallo comando " + String.join(" ", cmd) + " rc=" + rc + "\n" + out);
        }
        return out;
    }

    private static String runSimple(Path cwd, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc = p.waitFor();
        if (rc != 0) {
            throw new IllegalStateException("Fallo " + Arrays.toString(cmd) + ": " + out);
        }
        return out;
    }

    private static String findHeadlessBrowser() throws IOException {
        List<Path> candidates = new ArrayList<>();
        candidates.add(Path.of("/usr/bin/google-chrome"));
        candidates.add(Path.of("/usr/bin/chromium"));
        candidates.add(Path.of("/usr/bin/chromium-browser"));
        Path pwCache = Path.of(System.getProperty("user.home"), ".cache/ms-playwright");
        if (Files.isDirectory(pwCache)) {
            try (Stream<Path> walk = Files.walk(pwCache, 4)) {
                walk.filter(p -> Files.isRegularFile(p) && Files.isExecutable(p)
                                && ("chrome".equals(p.getFileName().toString())
                                || "headless_shell".equals(p.getFileName().toString())))
                        .forEach(candidates::add);
            }
        }
        for (Path p : candidates) {
            if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                return p.toString();
            }
        }
        throw new IllegalStateException("No se encontro navegador headless (chrome/chromium)");
    }

    private static long readProcStatusKb(long pid, String prefix) throws IOException {
        Path status = Path.of("/proc", Long.toString(pid), "status");
        for (String line : Files.readAllLines(status, StandardCharsets.UTF_8)) {
            if (line.startsWith(prefix)) {
                String num = line.substring(prefix.length()).replace("kB", "").trim();
                return Long.parseLong(num);
            }
        }
        throw new IllegalStateException("No se encontro " + prefix + " en " + status);
    }

    private static long median(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        if (n % 2 == 1) {
            return sorted.get(n / 2);
        }
        return (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    private static String joinMs(List<Long> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(values.get(i));
        }
        return sb.toString();
    }

    private static List<String> reverseList(Deque<String> deque) {
        List<String> list = new ArrayList<>(deque);
        Collections.reverse(list);
        return list;
    }

    private static long jsonLong(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\":(-?\\d+)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException("Falta campo " + field + " en " + json);
        }
        return Long.parseLong(m.group(1));
    }

    private static String jsonString(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException("Falta string " + field + " en " + json);
        }
        return m.group(1);
    }

    private static boolean jsonBool(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\":(true|false)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException("Falta bool " + field + " en " + json);
        }
        return Boolean.parseBoolean(m.group(1));
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    private static void killTree(Process proc) {
        if (proc == null) {
            return;
        }
        try {
            ProcessHandle ph = proc.toHandle();
            ph.descendants().forEach(ProcessHandle::destroyForcibly);
            ph.destroyForcibly();
            proc.waitFor(3, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    private static void copyTree(Path src, Path dst) throws IOException {
        try (Stream<Path> walk = Files.walk(src)) {
            for (Path p : walk.toList()) {
                Path target = dst.resolve(src.relativize(p));
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
