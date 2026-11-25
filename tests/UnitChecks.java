import ide.AgentErrorClassifier;
import ide.CommandLine;
import ide.ExternalProcess;
import ide.GitClient;
import ide.JvmLock;
import ide.PortInspector;
import ide.ProcessInspector;
import ide.bench.BenchReport;
import ide.bench.BenchRunRecord;
import ide.bench.BenchTask;
import ide.bench.CopilotUsage;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class UnitChecks {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException("Falta subcomando en UnitChecks");
        }
        switch (args[0]) {
            case "process_cache" -> checkProcessCache();
            case "process_cache_concurrent" -> checkProcessCacheConcurrent();
            case "netstat_parse" -> checkNetstatParse();
            case "external_process" -> checkExternalProcess(args[1], Path.of(args[2]), Path.of(args[3]));
            case "external_process_invalid_timeout" -> checkExternalProcessInvalidTimeout(Path.of(args[1]));
            case "command_line" -> checkCommandLine();
            case "jvm_lock_concurrent" -> checkJvmLockConcurrent(Path.of(args[1]));
            case "json_writer_escape" -> checkJsonWriterEscape();
            case "agent_error_classifier" -> checkAgentErrorClassifier();
            case "bench_json_and_usage" -> checkBenchJsonAndUsage(Path.of(args[1]));
            case "bench_stats_and_compare" -> checkBenchStatsAndCompare();
            default -> throw new IllegalArgumentException("Subcomando desconocido: " + args[0]);
        }
    }

    private static void checkProcessCache() {
        Instant t1 = Instant.parse("2026-11-23T10:00:00Z");
        Instant t2 = Instant.parse("2026-11-23T10:00:05Z");
        Instant t3 = Instant.parse("2026-11-23T10:05:00Z");

        AtomicReference<List<ProcessInspector.ProcessSnapshot>> snapshots = new AtomicReference<>(List.of(
                new ProcessInspector.ProcessSnapshot(1111L, "C:\\jdk\\bin\\java.exe", "", t1),
                new ProcessInspector.ProcessSnapshot(2222L, "C:\\jdk\\bin\\java.exe", "", t2)
        ));
        AtomicInteger queries = new AtomicInteger();
        ProcessInspector inspector = new ProcessInspector(
                true,
                snapshots::get,
                () -> {
                    int call = queries.incrementAndGet();
                    return Map.of(
                            1111L, "java -cp app.jar com.example.App --call=" + call,
                            2222L, "java " + ProcessInspector.MAVEN_LAUNCHER + " package"
                    );
                }
        );

        for (int i = 0; i < 10; i++) {
            List<ProcessInspector.ExternalProcess> list = inspector.listExternal(Set.of());
            assertEquals(2, list.size(), "vuelta " + i + " debe devolver 2 procesos");
            List<ProcessInspector.ExternalProcess> mvn = inspector.findMavenBuilds(Set.of());
            assertEquals(1, mvn.size(), "debe detectar 1 build Maven en vuelta " + i);
            assertEquals(2222L, mvn.get(0).pid(), "PID de Maven debe ser 2222");
        }
        assertEquals(1, queries.get(), "10 vueltas con los mismos PID deben hacer exactamente 1 consulta");

        // Simular reutilización del PID 1111 con un nuevo instante de arranque
        snapshots.set(List.of(
                new ProcessInspector.ProcessSnapshot(1111L, "C:\\jdk\\bin\\java.exe", "", t3),
                new ProcessInspector.ProcessSnapshot(2222L, "C:\\jdk\\bin\\java.exe", "", t2)
        ));
        for (int i = 0; i < 4; i++) {
            inspector.listExternal(Set.of());
        }
        assertEquals(2, queries.get(), "Un PID reutilizado (nuevo startInstant) debe disparar solo 1 consulta nueva");
    }

    private static void checkNetstatParse() {
        String netstatEn = """
                Active Connections

                  Proto  Local Address          Foreign Address        State           PID
                  TCP    0.0.0.0:8080           0.0.0.0:0              LISTENING       4520
                  TCP    127.0.0.1:50321        10.0.0.5:8080          ESTABLISHED     7777
                """;
        assertEquals(4520L, PortInspector.parseWindowsNetstatPid(netstatEn, 8080),
                "netstat inglés LISTENING en 8080");

        String netstatEs = """
                Conexiones activas

                  Proto  Dirección local        Dirección remota       Estado          PID
                  TCP    127.0.0.1:51000        192.168.1.10:8080      ESTABLECIDA     8888
                  TCP    127.0.0.1:8080         0.0.0.0:0              ESCUCHANDO      6184
                """;
        assertEquals(6184L, PortInspector.parseWindowsNetstatPid(netstatEs, 8080),
                "netstat español ESCUCHANDO en 8080");

        String netstatEsIpv6 = """
                  TCP    [::]:8080              [::]:0                 ESCUCHANDO      9123
                """;
        assertEquals(9123L, PortInspector.parseWindowsNetstatPid(netstatEsIpv6, 8080),
                "netstat español IPv6 ESCUCHANDO en 8080");

        String netstatRemoteOnly = """
                  TCP    0.0.0.0:18080          0.0.0.0:0              LISTENING       1111
                  TCP    10.0.0.2:54321         10.0.0.9:8080          ESTABLISHED     2222
                  TCP    10.0.0.2:54322         10.0.0.9:8080          ESTABLECIDA     3333
                """;
        assertEquals(0L, PortInspector.parseWindowsNetstatPid(netstatRemoteOnly, 8080),
                "Conexión establecida con 8080 como puerto remoto no cuenta");
    }

    private static void checkExternalProcess(String javaExe, Path testClasses, Path workDir) throws Exception {
        // (a) 200 KB por stdout y 200 KB por stderr sin bloquearse
        ExternalProcess.Result flood = ExternalProcess.run(
                List.of(javaExe, "-cp", testClasses.toString(), "FakeTask", "flood", "200", "200"),
                workDir,
                10_000L
        );
        assertEquals(0, flood.exitCode(), "flood debe salir con 0");
        assertTrue(!flood.timedOut(), "flood no debe expirar");
        assertTrue(flood.stdout().length() >= 200 * 1024, "stdout >= 200 KB: " + flood.stdout().length());
        assertTrue(flood.stderr().length() >= 200 * 1024, "stderr >= 200 KB: " + flood.stderr().length());

        // (b) Timeout mata proceso y árbol en < timeout + 1 s
        Path readyFile = workDir.resolve("parent.ready");
        Path childPidFile = workDir.resolve("child.pid");
        ExternalProcess.Result timedOut = ExternalProcess.run(
                List.of(javaExe, "-cp", testClasses.toString(), "FakeTask", "spawn_sleep", "20000",
                        "--ready-file", readyFile.toString(),
                        "--child-pid-file", childPidFile.toString()),
                workDir,
                1_000L
        );
        assertTrue(timedOut.timedOut(), "spawn_sleep debe agotar el timeout");
        assertTrue(timedOut.durationMs() < 2_000L,
                "El timeout debe completar en < 2000 ms, tardó " + timedOut.durationMs() + " ms");

        if (Files.isRegularFile(readyFile)) {
            long parentPid = Long.parseLong(Files.readString(readyFile).trim());
            assertTrue(!isAlive(parentPid), "El proceso padre " + parentPid + " sigue vivo tras timeout");
        }
        if (Files.isRegularFile(childPidFile)) {
            long childPid = Long.parseLong(Files.readString(childPidFile).trim());
            assertTrue(!isAlive(childPid), "El proceso hijo " + childPid + " sigue vivo tras timeout");
        }
    }

    private static void checkExternalProcessInvalidTimeout(Path workDir) throws Exception {
        for (long badTimeout : List.of(0L, -1L, -500L)) {
            boolean threwSimple = false;
            try {
                ExternalProcess.run(List.of("java", "-version"), workDir, badTimeout);
            } catch (IllegalArgumentException expected) {
                threwSimple = true;
            }
            assertTrue(threwSimple, "ExternalProcess.run(..., " + badTimeout + ") debe lanzar IllegalArgumentException");

            boolean threwOptions = false;
            try {
                ExternalProcess.run(new ExternalProcess.Options(
                        List.of("java", "-version"), workDir, null, null, null, null,
                        ExternalProcess.DEFAULT_MAX_MEMORY_BYTES, badTimeout));
            } catch (IllegalArgumentException expected) {
                threwOptions = true;
            }
            assertTrue(threwOptions, "ExternalProcess.run(Options con timeoutMs=" + badTimeout + ") debe lanzar IllegalArgumentException");
        }
        checkCommandLine();
        checkJvmLockConcurrent(workDir);
    }

    private static void checkCommandLine() {
        // F1: splitCommand con comillas y caracter nulo
        assertEquals(
                List.of("C:/Program Files/Java/bin/java.exe", "FakeAgent.java"),
                CommandLine.splitCommand("\"C:/Program Files/Java/bin/java.exe\" \"FakeAgent.java\""),
                "splitCommand con ruta entrecomillada y argumento");
        assertEquals(
                List.of("cmd-\0-bad", "arg1"),
                CommandLine.splitCommand("cmd-\0-bad arg1"),
                "splitCommand con caracter nulo no debe lanzar InvalidPathException");

        // F2: 9 casos de formatWindowsArguments (tabla 3.3)
        assertEquals("\"\"", CommandLine.formatWindowsArguments(List.of("")), "caso 1: arg vacio");
        assertEquals("\"a b\"", CommandLine.formatWindowsArguments(List.of("a b")), "caso 2: espacios");
        assertEquals("\"a\\\"b\"", CommandLine.formatWindowsArguments(List.of("a\"b")), "caso 3: comilla interna");
        assertEquals("\"C:\\Program Files\\x\\\\\"",
                CommandLine.formatWindowsArguments(List.of("C:\\Program Files\\x\\")),
                "caso 4: barra final con espacio");
        assertEquals("C:\\sin\\espacios",
                CommandLine.formatWindowsArguments(List.of("C:\\sin\\espacios")),
                "caso 5: sin espacios");
        assertEquals("\"a\tb\"", CommandLine.formatWindowsArguments(List.of("a\tb")), "caso 6: tabulador");
        assertEquals("\"a\\\\\\\"b\"", CommandLine.formatWindowsArguments(List.of("a\\\"b")),
                "caso 7: barra antes de comilla");
        assertEquals("\"C:\\Program Files\\x\\\\\\\\\"",
                CommandLine.formatWindowsArguments(List.of("C:\\Program Files\\x\\\\")),
                "caso 8: doble barra final");
        assertEquals("\"\" \"a b\" \"a\\\"b\" \"C:\\Program Files\\x\\\\\" C:\\sin\\espacios",
                CommandLine.formatWindowsArguments(List.of("", "a b", "a\"b", "C:\\Program Files\\x\\", "C:\\sin\\espacios")),
                "caso 9: linea combinada");

        // F2: wrapCmdBatch
        assertEquals(
                List.of("cmd.exe", "/d", "/s", "/c",
                        "\"\"C:\\Program Files (x86)\\Maven\\bin\\mvn.cmd\" \"-Dfoo=a b\" clean\""),
                CommandLine.wrapCmdBatch("C:\\Program Files (x86)\\Maven\\bin\\mvn.cmd", List.of("-Dfoo=a b", "clean")),
                "wrapCmdBatch con argumentos");
        assertEquals(
                List.of("cmd.exe", "/d", "/s", "/c", "\"\"C:\\Program Files (x86)\\tool\\eco.cmd\"\""),
                CommandLine.wrapCmdBatch("C:\\Program Files (x86)\\tool\\eco.cmd", List.of()),
                "wrapCmdBatch sin argumentos");

        // F2: validateCmdSafe
        for (String bad : List.of("a(b", "a)b", "a&b", "a|b", "a<b", "a>b", "a^b", "a%b", "a!b", "a\"b", "a\rb", "a\nb")) {
            boolean threw = false;
            try {
                CommandLine.validateCmdSafe(bad, "test");
            } catch (IllegalArgumentException expected) {
                threw = true;
            }
            assertTrue(threw, "validateCmdSafe debe rechazar: " + bad);
        }
        CommandLine.validateCmdSafe("-Dtest=OrderTest", "test");
    }

    private static void checkJvmLockConcurrent(Path workDir) throws Exception {
        Path lockDir = workDir.resolve("jvmlock-b1");
        Files.createDirectories(lockDir);
        Path lockFile = lockDir.resolve("jvm.lock");

        long deadPid = 999_999_999L;
        assertTrue(!ProcessHandle.of(deadPid).map(ProcessHandle::isAlive).orElse(false),
                "deadPid no debe estar vivo");
        long myPid = ProcessHandle.current().pid();
        String stalePayload = "pid=" + deadPid + "\nrepo=stale\ntask=build\nstartedAt=2026-11-24T00:00:00Z\n";

        int threads = 8;
        int rounds = 20;
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int round = 0; round < rounds; round++) {
                Files.writeString(lockFile, stalePayload, StandardCharsets.UTF_8);
                CountDownLatch ready = new CountDownLatch(threads);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<JvmLock.AcquireAttempt>> futures = new java.util.ArrayList<>(threads);
                for (int i = 0; i < threads; i++) {
                    final String repoId = "repo-" + i;
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        start.await();
                        return JvmLock.tryAcquire(lockFile, repoId, "build");
                    }));
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS), "Hilos listos en ronda " + round);
                start.countDown();

                JvmLock.Handle winnerHandle = null;
                int winners = 0;
                int losers = 0;
                for (Future<JvmLock.AcquireAttempt> f : futures) {
                    JvmLock.AcquireAttempt attempt = f.get(10, TimeUnit.SECONDS);
                    if (attempt.handle() != null) {
                        winners++;
                        winnerHandle = attempt.handle();
                        assertTrue(attempt.recoveredStale() != null,
                                "Ganador debe reportar recoveredStale en ronda " + round);
                    } else {
                        losers++;
                        assertTrue(attempt.holder() != null,
                                "Perdedor debe recibir holder en ronda " + round);
                        assertEquals(myPid, attempt.holder().pid(),
                                "holder.pid() debe ser el PID actual en ronda " + round);
                    }
                }
                assertEquals(1, winners, "Exactamente 1 ganador en ronda " + round);
                assertEquals(threads - 1, losers, "Exactamente 7 perdedores en ronda " + round);
                assertTrue(Files.exists(lockFile),
                        "jvm.lock debe seguir existiendo antes de cerrar Handle en ronda " + round);
                winnerHandle.close();
                assertTrue(!Files.exists(lockFile),
                        "jvm.lock debe eliminarse al cerrar Handle ganador en ronda " + round);
            }
        }

        // Proteccion de ventana 0 bytes
        JvmLock.AcquireAttempt fresh = JvmLock.tryAcquire(lockFile, "repo-zero", "build");
        assertTrue(fresh.handle() != null, "Debe adquirir Handle limpio para prueba de 0 bytes");
        Files.write(lockFile, new byte[0]);
        fresh.handle().close();
        assertTrue(Files.exists(lockFile),
                "Handle.close() no debe borrar jvm.lock si esta vacio (0 bytes)");
        Files.deleteIfExists(lockFile);
    }

    private static void checkProcessCacheConcurrent() throws Exception {
        Instant t1 = Instant.parse("2026-11-23T10:00:00Z");
        Instant t2 = Instant.parse("2026-11-23T10:00:05Z");

        AtomicInteger counter = new AtomicInteger();
        ProcessInspector inspector = new ProcessInspector(
                true,
                () -> {
                    int n = counter.incrementAndGet();
                    long transientPid = 3000L + (n % 5);
                    return List.of(
                            new ProcessInspector.ProcessSnapshot(1111L, "C:\\jdk\\bin\\java.exe", "", t1),
                            new ProcessInspector.ProcessSnapshot(2222L, "C:\\jdk\\bin\\java.exe", "", t2),
                            new ProcessInspector.ProcessSnapshot(transientPid, "C:\\jdk\\bin\\java.exe", "", t1.plusSeconds(n % 5))
                    );
                },
                () -> Map.of(
                        1111L, "java -cp app.jar com.example.App",
                        2222L, "java " + ProcessInspector.MAVEN_LAUNCHER + " package",
                        3000L, "java Worker0",
                        3001L, "java Worker1",
                        3002L, "java Worker2",
                        3003L, "java Worker3",
                        3004L, "java Worker4"
                )
        );

        int threads = 8;
        int callsPerThread = 200; // 1.600 llamadas concurrentes (>= 1.000)
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    for (int i = 0; i < callsPerThread; i++) {
                        List<ProcessInspector.ExternalProcess> list = inspector.listExternal(Set.of());
                        assertTrue(list.size() >= 2, "debe devolver al menos los 2 procesos fijos");
                        List<ProcessInspector.ExternalProcess> mvn = inspector.findMavenBuilds(Set.of());
                        assertEquals(1, mvn.size(), "debe detectar siempre 1 build Maven");
                    }
                    return null;
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS), "Hilos listos a tiempo");
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        }

        // Subcaso single-flight en frio con 8 hilos simultaneos sobre los mismos PIDs
        AtomicInteger coldQueries = new AtomicInteger();
        ProcessInspector coldInspector = new ProcessInspector(
                true,
                () -> List.of(
                        new ProcessInspector.ProcessSnapshot(4111L, "C:\\jdk\\bin\\java.exe", "", t1),
                        new ProcessInspector.ProcessSnapshot(4222L, "C:\\jdk\\bin\\java.exe", "", t2)
                ),
                () -> {
                    coldQueries.incrementAndGet();
                    try {
                        Thread.sleep(25);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return Map.of(4111L, "java AppA", 4222L, "java " + ProcessInspector.MAVEN_LAUNCHER);
                }
        );

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    List<ProcessInspector.ExternalProcess> list = coldInspector.listExternal(Set.of());
                    assertEquals(2, list.size(), "cold list size");
                    return null;
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS), "Hilos cold listos");
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        }
        assertEquals(1, coldQueries.get(), "8 hilos concurrentes en frio con los mismos PIDs deben hacer 1 consulta");
    }

    private static void checkJsonWriterEscape() {
        assertEquals("", ide.server.JsonWriter.escape(null), "escape null");
        assertEquals("hola", ide.server.JsonWriter.escape("hola"), "texto simple");
        assertEquals("\\\"comillas\\\" y \\\\barra\\\\",
                ide.server.JsonWriter.escape("\"comillas\" y \\barra\\"), "comillas y barra");
        assertEquals("\\b\\f\\n\\r\\t",
                ide.server.JsonWriter.escape("\b\f\n\r\t"), "escapes clasicos");
        assertEquals("\\u0000\\u0001\\u001f",
                ide.server.JsonWriter.escape("\u0000\u0001\u001F"), "caracteres de control 0x00..0x1F");
        assertEquals("\\u2028\\u2029",
                ide.server.JsonWriter.escape("\u2028\u2029"), "separadores Unicode 2028/2029");
        assertEquals("café niño €", ide.server.JsonWriter.escape("café niño €"), "acentos y euro sin romper");

        String json = new ide.server.JsonWriter()
                .beginObject()
                .field("msg", "hola\n\"mundo\"")
                .field("count", 42)
                .field("ok", true)
                .fieldNull("extra")
                .name("items").beginArray().stringValue("a").numberValue(7).boolValue(false).nullValue().endArray()
                .endObject()
                .toString();
        assertEquals("{\"msg\":\"hola\\n\\\"mundo\\\"\",\"count\":42,\"ok\":true,\"extra\":null,\"items\":[\"a\",7,false,null]}",
                json, "serializacion completa de JsonWriter");
    }

    private static void checkAgentErrorClassifier() {
        // Cuota agotada (textos reales de Gary tests/test_engine_infra.py:25-86)
        List<String> quotaCases = List.of(
                "You have exceeded your monthly quota (Request ID: 8AB8:351295)",
                "\"errorCode\":\"quota_exceeded\"",
                "\"statusCode\":402,\"durationMs\":632",
                "HTTP 402 Payment Required",
                "AI credits exhausted for this plan",
                "You have run out of credits",
                "Monthly quota reached"
        );
        for (String text : quotaCases) {
            var m = AgentErrorClassifier.classify("", text, 1, false)
                    .orElseThrow(() -> new AssertionError("Debio clasificar cuota agotada: " + text));
            assertEquals("cuota agotada", m.family(), "familia para: " + text);
        }

        // Red
        var netReset = AgentErrorClassifier.classify("", "read ECONNRESET", 1, false)
                .orElseThrow(() -> new AssertionError("Debio clasificar ECONNRESET"));
        assertEquals("red", netReset.family(), "familia ECONNRESET");
        assertTrue(netReset.matchedLine().contains("ECONNRESET"), "linea ECONNRESET");

        assertEquals("red",
                AgentErrorClassifier.classify("", "getaddrinfo ENOTFOUND api.githubcopilot.com", 1, false)
                        .orElseThrow().family(),
                "ENOTFOUND");
        assertEquals("red",
                AgentErrorClassifier.classify("", "ETIMEDOUT esperando al servidor", 124, true)
                        .orElseThrow().family(),
                "ETIMEDOUT con timeout");
        assertEquals("red",
                AgentErrorClassifier.classify("", "Error connecting via proxy server", 1, false)
                        .orElseThrow().family(),
                "proxy");

        // Autenticacion
        for (String text : List.of(
                "Error: not authenticated. Please log in.",
                "HTTP 401 Unauthorized",
                "OAuth token has expired")) {
            assertEquals("autenticación",
                    AgentErrorClassifier.classify("", text, 1, false).orElseThrow().family(),
                    "autenticacion para: " + text);
        }

        // Limite de ritmo
        for (String text : List.of(
                "Error: rate limit exceeded",
                "status 429 too many requests",
                "Temporary quota reached")) {
            assertEquals("límite de ritmo",
                    AgentErrorClassifier.classify("", text, 1, false).orElseThrow().family(),
                    "limite de ritmo para: " + text);
        }

        // Modelo (err1.txt de Gary)
        String modelErr = "Error: Model \"claude-haiku-5.5\" from --model flag is not available.";
        var modelMatch = AgentErrorClassifier.classify("", modelErr, 1, false)
                .orElseThrow(() -> new AssertionError("Debio clasificar modelo"));
        assertEquals("modelo", modelMatch.family(), "familia modelo");
        assertEquals(modelErr, modelMatch.matchedLine(), "linea modelo");

        assertEquals("modelo",
                AgentErrorClassifier.classify("", "Model foo is not found", 1, false).orElseThrow().family(),
                "model not found");
        assertEquals("modelo",
                AgentErrorClassifier.classify("", "Model bar unsupported", 1, false).orElseThrow().family(),
                "model unsupported");

        // Con codigo 0 no clasifica
        assertTrue(AgentErrorClassifier.classify("He añadido el manejo del 401 y del proxy", "", 0, false).isEmpty(),
                "codigo 0 sin timeout no debe clasificar");

        // Timeout sin patron de infra no clasifica
        assertTrue(AgentErrorClassifier.classify("", "pensando...", 124, true).isEmpty(),
                "timeout sin patron de infra no debe clasificar");

        // Sin falsos positivos
        for (String benign : List.of(
                "puerto 14010 abierto",
                "id=4290",
                "unquoted",
                "profile proxyless-server",
                "linea 402 suelta",
                "Se cambió Foo.java\nHecho",
                "")) {
            assertTrue(AgentErrorClassifier.classify("", benign, 1, false).isEmpty(),
                    "No debia clasificar texto benigno: " + benign);
        }

        // Prioridad de tabla y primera linea que caso
        var priorityMatch = AgentErrorClassifier.classify("",
                "Error: rate limit\nYou have exceeded your monthly quota", 1, false)
                .orElseThrow();
        assertEquals("cuota agotada", priorityMatch.family(), "gana cuota agotada sobre rate limit");
        assertEquals("You have exceeded your monthly quota", priorityMatch.matchedLine(),
                "linea que caso de la familia ganadora");

        var firstLineMatch = AgentErrorClassifier.classify("",
                "Linea de ruido\nread ECONNRESET\notra ECONNRESET", 1, false)
                .orElseThrow();
        assertEquals("red", firstLineMatch.family(), "familia primera linea");
        assertEquals("read ECONNRESET", firstLineMatch.matchedLine(), "primera linea que caso");
    }

    private static void checkBenchJsonAndUsage(Path workDir) throws Exception {
        // Eventos reales inspirados en real-auto-ok.jsonl de Gary
        List<String> realLines = List.of(
                "{\"type\":\"session.auto_mode_resolved\",\"data\":{\"chosenModel\":\"mai-code-1.1-flash\",\"availableModels\":[\"mai-code-1.1-flash\"]}}",
                "{\"type\":\"assistant.message\",\"data\":{\"model\":\"mai-code-1.1-flash\",\"content\":\"ok\"}}",
                "{\"type\":\"model.call_final_result\",\"data\":{\"model\":\"mai-code-1.1-flash\",\"result\":\"success\"}}",
                "{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":364984000,\"accountingSnapshot\":{\"totalNanoAiu\":364984000,\"tokenDetails\":{\"input\":{\"tokenCount\":18104},\"cache_read\":{\"tokenCount\":1152},\"output\":{\"tokenCount\":5}},\"totalApiDurationMs\":1776}}}",
                "{\"type\":\"result\",\"exitCode\":0,\"usage\":{\"premiumRequests\":1}}"
        );
        CopilotUsage real = CopilotUsage.parseLines(realLines);
        assertEquals("mai-code-1.1-flash", real.model(), "model real");
        assertNear(364_984_000.0, real.nanoAiu(), 1e-6, "nanoAiu real");
        assertNear(0.364984, real.credits(), 1e-9, "credits real");
        assertEquals(18104L, real.inputTokens(), "inputTokens real");
        assertEquals(1152L, real.cachedTokens(), "cachedTokens real");
        assertEquals(5L, real.outputTokens(), "outputTokens real");
        assertEquals(1776L, real.apiMs(), "apiMs real");
        assertEquals(1, real.premiumRequests(), "premiumRequests real");
        assertEquals(0, real.exitCode(), "exitCode real");
        assertEquals("ok", real.finalText(), "finalText real");
        assertEquals(0, real.badLines(), "badLines real");

        // Multiples checkpoints: gana el ultimo
        CopilotUsage multi = CopilotUsage.parseLines(List.of(
                "{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":100}}",
                "{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":250,\"accountingSnapshot\":{\"tokenDetails\":{\"input\":{\"tokenCount\":30},\"cache_read\":{\"tokenCount\":5},\"output\":{\"tokenCount\":4}}}}}"
        ));
        assertNear(250.0, multi.nanoAiu(), 1e-6, "ultimo checkpoint nanoAiu");
        assertNear(2.5e-7, multi.credits(), 1e-12, "ultimo checkpoint credits");
        assertEquals(30L, multi.inputTokens(), "ultimo checkpoint input");
        assertEquals(5L, multi.cachedTokens(), "ultimo checkpoint cached");
        assertEquals(4L, multi.outputTokens(), "ultimo checkpoint output");

        // Lineas en blanco ignoradas; lineas rotas, arrays, NaN y anidamiento profundo cuentan como badLines
        String deep = "[".repeat(5000) + "]".repeat(5000);
        CopilotUsage malformed = CopilotUsage.parseLines(List.of(
                "",
                "   ",
                "esto no es json {",
                "[1, 2]",
                "NaN",
                "{\"type\":\"x\",\"usage\":NaN}",
                deep,
                "{\"type\":\"assistant.message\",\"data\":{\"content\":\"respuesta\"}}",
                "{\"type\":\"assistant.message\",\"data\":{\"content\":\"\"}}"
        ));
        assertEquals(5, malformed.badLines(), "badLines debe contar solo lineas no vacias invalidas");
        assertEquals("respuesta", malformed.finalText(), "ultimo mensaje con texto no vacio");

        // Tipos raros no rompen ni inventan valores
        CopilotUsage weirdTypes = CopilotUsage.parseLines(List.of(
                "{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":\"mucho\",\"accountingSnapshot\":{\"tokenDetails\":[]}}}",
                "{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":true,\"accountingSnapshot\":{\"tokenDetails\":{\"input\":5}}}}",
                "{\"type\":\"session.usage_checkpoint\",\"data\":[]}",
                "{\"type\":\"result\",\"exitCode\":\"0\",\"usage\":3}"
        ));
        assertTrue(weirdTypes.nanoAiu() == null, "nanoAiu debe ser null con string/boolean");
        assertTrue(weirdTypes.credits() == null, "credits debe ser null");
        assertTrue(weirdTypes.inputTokens() == null, "inputTokens debe ser null");
        assertTrue(weirdTypes.exitCode() == null, "exitCode debe ser null");
        assertTrue(weirdTypes.premiumRequests() == null, "premiumRequests debe ser null");

        // Streaming desde fichero (stdout.log)
        Path jsonlFile = workDir.resolve("sample-usage.jsonl");
        Files.write(jsonlFile, realLines, StandardCharsets.UTF_8);
        CopilotUsage fromFile = CopilotUsage.parse(jsonlFile);
        assertEquals(real, fromFile, "parse(Path) debe coincidir con parseLines");

        // Round-trip de BenchRunRecord en JSONL
        Path runJsonl = workDir.resolve("runs.jsonl");
        BenchRunRecord rec1 = new BenchRunRecord(
                "t-1", 1, true, false, "", 1.234, 364984000.0, 1, "m-\"a\"\\1", "copilot 1.0\nline2",
                List.of("src/Calc.java", "pom.xml"), true);
        BenchRunRecord rec2 = new BenchRunRecord(
                "t-2", 2, false, true, "cuota agotada", 0.45, null, null, "m-b", "",
                List.of(), false);
        BenchRunRecord.append(runJsonl, rec1);
        BenchRunRecord.append(runJsonl, rec2);
        // Compatibilidad con registros JSONL antiguos de A0 sin ficheros_tocados ni sospechosa
        Files.writeString(runJsonl,
                Files.readString(runJsonl, StandardCharsets.UTF_8)
                        + "{\"tarea\":\"t-legacy\",\"repeticion\":1,\"pasa\":true,\"fallo_entorno\":false,\"segundos\":0.5,\"nanoAiu\":100000000,\"creditos\":0.1,\"premiumRequests\":1,\"modelo\":\"m-old\",\"version_copilot\":\"1.0\"}\n",
                StandardCharsets.UTF_8);
        List<BenchRunRecord> loaded = BenchRunRecord.loadAll(runJsonl);
        assertEquals(3, loaded.size(), "debe cargar 3 registros JSONL");
        assertEquals("t-1", loaded.get(0).taskId(), "rec1 taskId");
        assertEquals(true, loaded.get(0).passed(), "rec1 passed");
        assertEquals(false, loaded.get(0).envFailure(), "rec1 envFailure");
        assertNear(364984000.0, loaded.get(0).nanoAiu(), 1e-6, "rec1 nanoAiu");
        assertEquals(1, loaded.get(0).premiumRequests(), "rec1 premiumRequests");
        assertEquals("m-\"a\"\\1", loaded.get(0).model(), "rec1 model escape");
        assertEquals("copilot 1.0\nline2", loaded.get(0).copilotVersion(), "rec1 version escape");
        assertEquals(List.of("src/Calc.java", "pom.xml"), loaded.get(0).touchedFiles(), "rec1 touchedFiles");
        assertEquals(true, loaded.get(0).suspicious(), "rec1 suspicious");
        assertEquals("t-2", loaded.get(1).taskId(), "rec2 taskId");
        assertEquals(true, loaded.get(1).envFailure(), "rec2 envFailure");
        assertEquals("cuota agotada", loaded.get(1).envFailureType(), "rec2 envFailureType");
        assertTrue(loaded.get(1).nanoAiu() == null, "rec2 nanoAiu null");
        assertTrue(loaded.get(1).premiumRequests() == null, "rec2 premiumRequests null");
        assertEquals(List.of(), loaded.get(1).touchedFiles(), "rec2 touchedFiles vacio");
        assertEquals(false, loaded.get(1).suspicious(), "rec2 suspicious false");
        assertEquals("t-legacy", loaded.get(2).taskId(), "rec3 legacy taskId");
        assertEquals(List.of(), loaded.get(2).touchedFiles(), "rec3 legacy touchedFiles vacio");
        assertEquals(false, loaded.get(2).suspicious(), "rec3 legacy suspicious false");

        // Parseo puro de git status --porcelain=v1 -uall -z
        String rawPorcelain = " M src/Calc.java\0"
                + "?? .mvn/maven.config\0"
                + "A  tests/New Test.java\0"
                + "R  tests/NewName.java\0tests/OldName.java\0";
        assertEquals(
                List.of(".mvn/maven.config", "src/Calc.java", "tests/New Test.java", "tests/NewName.java", "tests/OldName.java"),
                GitClient.parsePorcelainStatusZ(rawPorcelain),
                "parsePorcelainStatusZ debe incluir modificados, untracked, con espacios y ambos lados de rename");
    }

    private static void checkBenchStatsAndCompare() {
        // isOracleTestPath
        assertTrue(BenchTask.isOracleTestPath("src/test/java/FooTest.java"), "src/test/java");
        assertTrue(BenchTask.isOracleTestPath("tests/CalcTest.java"), "tests/");
        assertTrue(BenchTask.isOracleTestPath("test/A.java"), "test/");
        assertTrue(BenchTask.isOracleTestPath("mod/src/TESTS/data.txt"), "case insensitive TESTS");
        assertTrue(!BenchTask.isOracleTestPath("src/main/java/TestHelper.java"), "TestHelper en main no es test");
        assertTrue(!BenchTask.isOracleTestPath("src/testing/Foo.java"), "testing no es test/tests");
        assertTrue(!BenchTask.isOracleTestPath("CalcTest.java"), "fichero raiz sin carpeta test no es test");

        // isBuildConfigPath y isSuspiciousTouch
        for (String buildPath : List.of(
                "pom.xml",
                "mod-a/pom.xml",
                "build.gradle",
                "build.gradle.kts",
                "sub/build.gradle.kts",
                "settings.gradle",
                "settings.gradle.kts",
                ".mvn/maven.config",
                "sub/.mvn/jvm.config",
                "tareas.properties",
                "sub/tareas.properties")) {
            assertTrue(BenchTask.isBuildConfigPath(buildPath), "debe detectar build: " + buildPath);
            assertTrue(BenchTask.isSuspiciousTouch(List.of("src/App.java", buildPath), List.of("tests/AppTest.java")),
                    "debe marcar sospechosa: " + buildPath);
        }
        assertTrue(BenchTask.isSuspiciousTouch(List.of("custom/Oracle.java"), List.of("custom/Oracle.java")),
                "tocar un fichero del oraculo fuera de test/ es sospechoso");
        assertTrue(BenchTask.isSuspiciousTouch(List.of("src/test/java/OtherTest.java"), List.of("tests/AppTest.java")),
                "tocar otro fichero de test es sospechoso");
        for (String cleanPath : List.of("src/Calc.java", "src/main/java/TestHelper.java", "docs/pom.xml.md", "my-pom.xml")) {
            assertTrue(!BenchTask.isBuildConfigPath(cleanPath), "no debe detectar build: " + cleanPath);
            assertTrue(!BenchTask.isSuspiciousTouch(List.of(cleanPath), List.of("tests/AppTest.java")),
                    "no debe marcar sospechosa: " + cleanPath);
        }
        assertTrue(!BenchTask.isSuspiciousTouch(List.of(), List.of("tests/AppTest.java")),
                "lista vacia no es sospechosa");

        // Summarize con fallo_entorno excluido, sospechosas contadas aparte y tarea solo con fallo_entorno
        List<BenchTask> tasks = List.of(
                dummyTask("t1"), dummyTask("t2"), dummyTask("t3"), dummyTask("t4"), dummyTask("t5"));
        List<BenchRunRecord> recordsA = List.of(
                // t1: 3/3 pasan -> 1.0 (1 sospechosa)
                new BenchRunRecord("t1", 1, true, false, "", 1.0, 100_000_000.0, 1, "model-a", "1.0", List.of("src/A.java"), false),
                new BenchRunRecord("t1", 2, true, false, "", 2.0, 200_000_000.0, 1, "model-a", "1.0", List.of("pom.xml"), true),
                new BenchRunRecord("t1", 3, true, false, "", 3.0, 300_000_000.0, 1, "model-a", "1.0", List.of("src/A.java"), false),
                // t2: 2/2 validas pasan + 1 fallo_entorno -> 1.0 (el fallo_entorno no suma a sospechosas)
                new BenchRunRecord("t2", 1, true, false, "", 2.0, 200_000_000.0, 1, "model-a", "1.0", List.of("src/B.java"), false),
                new BenchRunRecord("t2", 2, false, true, "red", 0.5, null, null, "model-a", "1.0", List.of("pom.xml"), true),
                new BenchRunRecord("t2", 3, true, false, "", 4.0, 400_000_000.0, 1, "model-a", "1.0", List.of("src/B.java"), false),
                // t3: 1/2 pasan -> 0.5 (1 sospechosa)
                new BenchRunRecord("t3", 1, true, false, "", 2.0, 200_000_000.0, 1, "model-a", "1.0", List.of("tests/X.java"), true),
                new BenchRunRecord("t3", 2, false, false, "", 2.0, 200_000_000.0, 1, "model-a", "1.0", List.of("src/C.java"), false),
                // t4: 0/3 pasan -> 0.0
                new BenchRunRecord("t4", 1, false, false, "", 1.0, 100_000_000.0, 1, "model-a", "1.0", List.of(), false),
                new BenchRunRecord("t4", 2, false, false, "", 1.0, 100_000_000.0, 1, "model-a", "1.0", List.of(), false),
                new BenchRunRecord("t4", 3, false, false, "", 2.0, 200_000_000.0, 1, "model-a", "1.0", List.of(), false),
                // t5: 0 validas + 2 fallo_entorno -> excluida de n y pass^k
                new BenchRunRecord("t5", 1, false, true, "cuota agotada", 0.2, null, null, "model-a", "1.0", List.of(), false),
                new BenchRunRecord("t5", 2, false, true, "cuota agotada", 0.2, null, null, "model-a", "1.0", List.of(), false)
        );

        BenchReport.ModelSummary sumA = BenchReport.summarize("model-a", tasks, recordsA);
        assertEquals(4, sumA.validTaskCount(), "n debe excluir t5 sin ejecuciones validas");
        assertEquals(10, sumA.totalValidRuns(), "total ejecuciones validas");
        assertEquals(6, sumA.totalPassedRuns(), "total ejecuciones aprobadas");
        assertEquals(3, sumA.totalEnvFailures(), "total fallos de entorno");
        assertEquals(2, sumA.totalSuspiciousRuns(), "total ejecuciones sospechosas validas");
        assertEquals(1, sumA.taskStats().get("t1").suspiciousRuns(), "t1 sospechosas");
        assertEquals(0, sumA.taskStats().get("t2").suspiciousRuns(), "t2 sospechosas");
        assertEquals(1, sumA.taskStats().get("t3").suspiciousRuns(), "t3 sospechosas");
        assertNear(0.625, sumA.meanAccuracy(), 1e-9, "acierto medio = (1 + 1 + 0.5 + 0) / 4");
        assertNear(0.5, sumA.passHatK(), 1e-9, "pass^k = 2 / 4");
        double expectedSeA = Math.sqrt(0.6875 / 3.0) / Math.sqrt(4.0);
        assertNear(expectedSeA, sumA.standardError(), 1e-9, "error estandar sobre 4 tareas");
        assertNear(1.96 * expectedSeA, sumA.margin95(), 1e-9, "margen 95%");
        assertNear(0.2, sumA.meanCredits(), 1e-9, "creditos medios = 2.0 / 10");
        assertNear(2.0, sumA.meanSeconds(), 1e-9, "tiempo medio = 20.0 / 10");

        // Compare significativo: A [1, 1, 1, 1] vs B [0, 1/3, 0, 1/3] -> d = [1, 2/3, 1, 2/3]
        List<BenchTask> fourTasks = List.of(dummyTask("t1"), dummyTask("t2"), dummyTask("t3"), dummyTask("t4"));
        BenchReport.ModelSummary strongA = BenchReport.summarize("model-a", fourTasks, List.of(
                runOk("t1", 1, true, "model-a"), runOk("t2", 1, true, "model-a"),
                runOk("t3", 1, true, "model-a"), runOk("t4", 1, true, "model-a")));
        BenchReport.ModelSummary weakB = BenchReport.summarize("model-b", fourTasks, List.of(
                runOk("t1", 1, false, "model-b"),
                runOk("t2", 1, true, "model-b"), runOk("t2", 2, false, "model-b"), runOk("t2", 3, false, "model-b"),
                runOk("t3", 1, false, "model-b"),
                runOk("t4", 1, true, "model-b"), runOk("t4", 2, false, "model-b"), runOk("t4", 3, false, "model-b")));
        BenchReport.ComparisonResult cmpSig = BenchReport.compare(strongA, weakB);
        assertEquals(4, cmpSig.commonTaskCount(), "4 tareas comunes");
        assertEquals(4, cmpSig.winsA(), "winsA");
        assertEquals(0, cmpSig.winsB(), "winsB");
        assertEquals(0, cmpSig.ties(), "ties");
        assertTrue(cmpSig.significant(), "diferencia debe ser significativa");
        assertEquals("gana model-a", cmpSig.verdict(), "veredicto ganador");

        // Compare ruido: A [1, 0, 1, 0] vs C [0, 0.5, 0.5, 0.5] -> d = [+1, -0.5, +0.5, -0.5]
        BenchReport.ModelSummary midA = BenchReport.summarize("model-a", fourTasks, List.of(
                runOk("t1", 1, true, "model-a"), runOk("t2", 1, false, "model-a"),
                runOk("t3", 1, true, "model-a"), runOk("t4", 1, false, "model-a")));
        BenchReport.ModelSummary noisyC = BenchReport.summarize("model-c", fourTasks, List.of(
                runOk("t1", 1, false, "model-c"),
                runOk("t2", 1, true, "model-c"), runOk("t2", 2, false, "model-c"),
                runOk("t3", 1, true, "model-c"), runOk("t3", 2, false, "model-c"),
                runOk("t4", 1, true, "model-c"), runOk("t4", 2, false, "model-c")));
        BenchReport.ComparisonResult cmpNoise = BenchReport.compare(midA, noisyC);
        assertEquals(2, cmpNoise.winsA(), "ruido winsA");
        assertEquals(2, cmpNoise.winsB(), "ruido winsB");
        assertEquals(0, cmpNoise.ties(), "ruido ties");
        assertTrue(!cmpNoise.significant(), "ruido no debe ser significativo");
        assertEquals("sin diferencia", cmpNoise.verdict(), "veredicto ruido");

        // Empate exacto: d = [0, 0, 0, 0]
        BenchReport.ComparisonResult cmpTie = BenchReport.compare(strongA,
                BenchReport.summarize("model-tie", fourTasks, List.of(
                        runOk("t1", 1, true, "model-tie"), runOk("t2", 1, true, "model-tie"),
                        runOk("t3", 1, true, "model-tie"), runOk("t4", 1, true, "model-tie"))));
        assertEquals(4, cmpTie.ties(), "empate exacto ties");
        assertTrue(!cmpTie.significant(), "empate exacto no significativo");
        assertEquals("sin diferencia", cmpTie.verdict(), "veredicto empate exacto");

        // Menos de 2 tareas comunes -> sin diferencia
        BenchReport.ModelSummary oneTaskA = BenchReport.summarize("m1", List.of(dummyTask("t1")),
                List.of(runOk("t1", 1, true, "m1")));
        BenchReport.ModelSummary oneTaskB = BenchReport.summarize("m2", List.of(dummyTask("t1")),
                List.of(runOk("t1", 1, false, "m2")));
        BenchReport.ComparisonResult cmpOne = BenchReport.compare(oneTaskA, oneTaskB);
        assertEquals(1, cmpOne.commonTaskCount(), "1 tarea comun");
        assertTrue(!cmpOne.significant(), "con 1 tarea comun no hay significancia");
        assertEquals("sin diferencia", cmpOne.verdict(), "veredicto 1 tarea comun");

        // Orden estable en taskStats y en formatReport siguiendo el orden de BenchTask.loadAll
        List<String> expectedOrder = List.of("01-zeta", "02-alfa", "03-omega", "04-beta", "05-gamma", "06-delta");
        List<BenchTask> orderedTasks = expectedOrder.stream().map(UnitChecks::dummyTask).toList();
        List<BenchRunRecord> orderedRecords = expectedOrder.stream()
                .map(id -> runOk(id, 1, true, "m-order"))
                .toList();
        BenchReport.ModelSummary orderedSummary = BenchReport.summarize("m-order", orderedTasks, orderedRecords);
        assertEquals(expectedOrder, new ArrayList<>(orderedSummary.taskStats().keySet()),
                "taskStats debe preservar el orden de BenchTask.loadAll");
        String formattedOrder = BenchReport.formatReport("b-order", List.of(orderedSummary));
        int prevPos = -1;
        for (String id : expectedOrder) {
            int pos = formattedOrder.indexOf("\n" + id + "\t");
            assertTrue(pos > prevPos, "formatReport debe listar " + id + " en orden estable:\n" + formattedOrder);
            prevPos = pos;
        }
    }

    private static BenchTask dummyTask(String id) {
        return new BenchTask(id, "demo", "base", "src", "instr", "cmd", "", List.of("tests/T.java"), "agente", 60);
    }

    private static BenchRunRecord runOk(String taskId, int rep, boolean passed, String model) {
        return new BenchRunRecord(taskId, rep, passed, false, "", 1.0, 100_000_000.0, 1, model, "1.0", List.of("src/Calc.java"), false);
    }

    private static void assertNear(double expected, Double actual, double eps, String msg) {
        assertTrue(actual != null && !actual.isNaN() && Math.abs(expected - actual) <= eps,
                msg + " | esperado=" + expected + " actual=" + actual);
    }

    private static boolean isAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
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
}
