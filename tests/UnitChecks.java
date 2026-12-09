import ide.AgentErrorClassifier;
import ide.AgentInvocation;
import ide.AgentProfile;
import ide.AppConfig;
import ide.CommandLine;
import ide.ExternalProcess;
import ide.GitClient;
import ide.JvmLock;
import ide.PortInspector;
import ide.ToolLauncher;
import ide.ProcessInspector;
import ide.bench.AgentUsage;
import ide.bench.BenchArm;
import ide.bench.BenchFicha;
import ide.bench.BenchReport;
import ide.bench.BenchRunRecord;
import ide.bench.BenchTask;
import ide.bench.OracleOutcome;
import ide.bench.SuiteRun;
import ide.bench.SuiteSpec;
import ide.bench.CopilotUsage;
import ide.bench.MapaUsage;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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
            case "bounded_capture" -> checkBoundedCapture();
            case "log_lineas_largas" -> checkLogLineasLargas(Path.of(args[1]));
            case "pr_log_lineas_largas" -> checkPrLogLineasLargas();
            case "escritura_en_curso" -> checkEscrituraEnCurso(Path.of(args[1]));
            case "surefire_sin_salida" -> checkSurefireSinSalida(Path.of(args[1]));
            case "surefire_entidades" -> checkSurefireEntidades(Path.of(args[1]));
            case "surefire_etiqueta_grande" -> checkSurefireEtiquetaGrande(Path.of(args[1]));
            case "agent_error_classifier" -> checkAgentErrorClassifier();
            case "bench_json_and_usage" -> checkBenchJsonAndUsage(Path.of(args[1]));
            case "bench_stats_and_compare" -> checkBenchStatsAndCompare();
            case "bench_a0c_profiles_and_usage" -> checkBenchA0cProfilesAndUsage(Path.of(args[1]));
            case "bench_m0_record_and_report" -> checkBenchM0RecordAndReport(Path.of(args[1]));
            case "bench_m0_task_and_suite" -> checkBenchM0TaskAndSuite(Path.of(args[1]));
            case "bench_m0_arms_ficha_tool" -> checkBenchM0ArmsFichaTool(Path.of(args[1]));
            case "fase1_debt_and_gains" -> checkFase1DebtAndGains(Path.of(args[1]));
            case "fase2_git_and_mapa" -> checkFase2GitAndMapa(Path.of(args[1]));
            case "secret_redactor_51" -> checkSecretRedactor51();
            case "correcciones_52" -> checkCorrecciones52(Path.of(args[1]));
            case "ventana_w" -> checkVentanaW(Path.of(args[1]));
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

    private static void escribirInforme(Path file, String cabecera, long bytesSystemOut, long bytesSystemErr, String cola) throws Exception {
        Files.createDirectories(file.getParent());
        String linea = "x".repeat(199) + "\n";
        try (var w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            w.write(cabecera);
            w.write("<system-out><![CDATA[\n");
            for (long i = 0; i < bytesSystemOut; i += linea.length()) {
                w.write(linea);
            }
            w.write("]]></system-out><system-err><![CDATA[\n");
            for (long i = 0; i < bytesSystemErr; i += linea.length()) {
                w.write(linea);
            }
            w.write("]]></system-err>");
            w.write(cola);
        }
    }

    /** C3: el informe de surefire se lee en flujo: la salida (system-out, system-err) no se guarda, ni el texto entero del fallo. Se corre con -Xmx96m. */
    /**
     * R5-4: 15.000 casos con 4 &quot; cada uno pasan de las 100.000 entidades que el JDK 25 deja leer por defecto
     * (jdk.xml.maxGeneralEntitySizeLimit): se leen todos. Un DOCTYPE sigue siendo un informe ilegible.
     */
    private static void checkSurefireEntidades(Path dir) throws Exception {
        Path f = dir.resolve("target/surefire-reports/TEST-EntidadesTest.xml");
        Files.createDirectories(f.getParent());
        try (var w = Files.newBufferedWriter(f, StandardCharsets.UTF_8)) {
            w.write("<testsuite name=\"EntidadesTest\">");
            for (int i = 0; i < 15_000; i++) {
                w.write("<testcase classname=\"EntidadesTest\" name=\"caso" + i + " &quot;a&quot; y &quot;b&quot;\"/>");
            }
            w.write("<testcase classname=\"EntidadesTest\" name=\"rojo\"><failure message=\"esperaba &quot;a&quot; &lt;b&gt; &amp; c\">"
                    + "java.lang.AssertionError\n\tat EntidadesTest.rojo(EntidadesTest.java:7)</failure></testcase></testsuite>");
        }
        ide.SurefireReportReader.Summary s = ide.SurefireReportReader.readFiles(List.of(f));
        assertEquals(15_001, s.totalTests(), "15.001 casos");
        assertEquals(15_001, s.executedTests(), "todos ejecutados");
        assertEquals(1, s.failures(), "un fallo");
        assertEquals("esperaba \"a\" <b> & c", s.failureDetails().get(0).message(), "las entidades del mensaje se leen");

        Path d = dir.resolve("target/surefire-reports/TEST-ConDoctypeTest.xml");
        Files.writeString(d, "<?xml version=\"1.0\"?><!DOCTYPE testsuite [<!ENTITY x \"y\">]><testsuite><testcase classname=\"C\" name=\"a&x;\"/></testsuite>",
                StandardCharsets.UTF_8);
        try {
            ide.SurefireReportReader.readFiles(List.of(d));
            throw new AssertionError("un informe con DOCTYPE debe ser ilegible");
        } catch (ide.SurefireReportReader.UnreadableReportException e) {
            assertTrue(e.getMessage().contains("TEST-ConDoctypeTest.xml"), "nombra el informe: " + e.getMessage());
        }
    }

    /**
     * R5-3: una etiqueta de mas de 1 MB (un message de 28 MB) corta la lectura con la frase del informe demasiado grande;
     * un message de 900 KB, un '>' suelto dentro de las comillas y las comillas o los '<' dentro de un CDATA no cuentan como etiqueta.
     */
    private static void checkSurefireEtiquetaGrande(Path dir) throws Exception {
        Path reports = dir.resolve("target/surefire-reports");
        Files.createDirectories(reports);
        Path ok = reports.resolve("TEST-OkTest.xml");
        Files.writeString(ok, "<testsuite><testcase classname=\"OkTest\" name=\"a\"><failure message=\"x > y " + "m".repeat(900 * 1024) + "\">"
                + "<![CDATA[ 'comilla \" y <etiqueta sin cerrar " + "z".repeat(600 * 1024) + "]]></failure></testcase></testsuite>", StandardCharsets.UTF_8);
        ide.SurefireReportReader.Summary s = ide.SurefireReportReader.readFiles(List.of(ok));
        assertEquals(1, s.failures(), "un fallo con 900 KB de message se lee");

        Path grande = reports.resolve("TEST-GrandeTest.xml");
        Files.writeString(grande, "<testsuite><testcase classname=\"GrandeTest\" name=\"a\"><failure message=\"x > y " + "m".repeat(28 * 1024 * 1024)
                + "\"/></testcase></testsuite>", StandardCharsets.UTF_8);
        try {
            ide.SurefireReportReader.readFiles(List.of(grande));
            throw new AssertionError("un message de 28 MB debe cortar la lectura");
        } catch (ide.SurefireReportReader.UnreadableReportException e) {
            assertTrue(e.tooBig(), "se dice que es por el tamano");
            assertTrue(e.getMessage().startsWith(ide.SurefireReportReader.INFORME_GRANDE), "la frase: " + e.getMessage());
            assertEquals("TEST-GrandeTest.xml", e.reportName(), "nombra el informe");
        }
    }

    private static void checkSurefireSinSalida(Path dir) throws Exception {
        Path f = dir.resolve("target/surefire-reports/TEST-BarTest.xml");
        String caso = "<testsuite name=\"BarTest\" tests=\"3\" failures=\"1\" errors=\"0\" skipped=\"1\">"
                + "<testcase classname=\"BarTest\" name=\"bien\"/>"
                + "<testcase classname=\"BarTest\" name=\"saltado\"><skipped/></testcase>"
                + "<testcase classname=\"BarTest\" name=\"suma\"><failure message=\"esperaba 3\" type=\"AssertionError\">"
                + "java.lang.AssertionError: esperaba 3\n\tat org.junit.Assert.fail(Assert.java:55)\n\tat BarTest.suma(BarTest.java:42)\n</failure>";
        // 30 MB de system-out y 5 MB de system-err dentro del caso que falla
        escribirInforme(f, caso, 30L * 1024 * 1024, 5L * 1024 * 1024, "</testcase></testsuite>");
        assertTrue(Files.size(f) > 35_000_000L, "el informe de prueba pesa lo que debe: " + Files.size(f));
        ide.SurefireReportReader.Summary s = ide.SurefireReportReader.readFiles(List.of(f));
        assertEquals(3, s.totalTests(), "tres casos");
        assertEquals(2, s.executedTests(), "dos ejecutados");
        assertEquals(1, s.skipped(), "uno saltado");
        assertEquals(1, s.failures(), "un fallo");
        assertEquals(0, s.errors(), "ningun error");
        ide.SurefireReportReader.FailureDetail d = s.failureDetails().get(0);
        assertEquals("BarTest", d.className(), "clase del fallo");
        assertEquals("suma", d.testName(), "nombre del fallo");
        assertEquals("esperaba 3", d.message(), "mensaje del fallo");
        assertEquals(42, d.line(), "la linea sale del primer frame de la clase del test");
        // La foto de los informes y la lectura de los nuevos tampoco guardan el fichero entero
        ide.SurefireReportReader.Snapshot snap = ide.SurefireReportReader.Snapshot.capture(dir);
        Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5_000));
        ide.SurefireReportReader.Summary nuevo = snap.readNewReports();
        assertEquals(1, nuevo.failures(), "el informe cambiado se vuelve a leer (30 MB, sin guardarlos)");

        // El texto del fallo es enorme (150.000 frames de relleno tras 30 utiles): la primera linea y el frame del test salen igual
        Path g = dir.resolve("target/surefire-reports/TEST-GrandeTest.xml");
        Files.createDirectories(g.getParent());
        try (var w = Files.newBufferedWriter(g, StandardCharsets.UTF_8)) {
            w.write("<testsuite name=\"GrandeTest\"><testcase classname=\"GrandeTest\" name=\"traza\"><error><![CDATA[");
            w.write("java.lang.AssertionError: primera linea\n");
            for (int i = 0; i < 30; i++) {
                w.write("\tat org.junit.platform.engine.Util.paso" + i + "(Util.java:" + (i + 1) + ")\n");
            }
            w.write("\tat GrandeTest.traza(GrandeTest.java:77)\n");
            for (int i = 0; i < 150_000; i++) {
                w.write("\tat org.junit.platform.engine.Relleno.paso" + i + "(Relleno.java:" + (i + 1) + ")\n");
            }
            w.write("]]></error></testcase></testsuite>");
        }
        assertTrue(Files.size(g) > 8_000_000L, "la traza de prueba pesa lo que debe: " + Files.size(g));
        ide.SurefireReportReader.Summary grande = ide.SurefireReportReader.readFiles(List.of(g));
        assertEquals(1, grande.errors(), "un error");
        ide.SurefireReportReader.FailureDetail dg = grande.failureDetails().get(0);
        assertEquals("java.lang.AssertionError: primera linea", dg.message(), "mensaje: la primera linea del texto");
        assertTrue(dg.message().split("\\R").length <= 40, "el mensaje no pasa de 40 lineas");
        assertEquals(77, dg.line(), "la linea del test sale aunque la traza sea de 150.000 lineas");

        // Un mensaje de 100 lineas en el atributo: se queda con la primera, recortada a 160 caracteres
        Path h = dir.resolve("target/surefire-reports/TEST-MensajeTest.xml");
        StringBuilder atributo = new StringBuilder();
        for (int i = 1; i <= 100; i++) {
            atributo.append(i == 1 ? "L" + "z".repeat(300) : "L" + i).append("&#10;");
        }
        Files.writeString(h, "<testsuite><testcase classname=\"MensajeTest\" name=\"m\"><failure message=\"" + atributo + "\"/></testcase></testsuite>",
                StandardCharsets.UTF_8);
        ide.SurefireReportReader.FailureDetail dm = ide.SurefireReportReader.readFiles(List.of(h)).failureDetails().get(0);
        assertEquals(160, dm.message().length(), "la primera linea se recorta a 160");
        assertTrue(dm.message().endsWith("..."), "con puntos suspensivos");
        assertEquals(1, dm.line(), "sin frames, la linea es 1");

        // Un fallo sin atributo message: el mensaje es la primera linea del texto; sin texto, vacio
        Path m = dir.resolve("target/surefire-reports/TEST-SinMensajeTest.xml");
        Files.writeString(m, "<testsuite><testcase classname=\"SinMensajeTest\" name=\"a\"><failure>  boom en a\r\n\tat SinMensajeTest.a(SinMensajeTest.java:9)</failure></testcase>"
                + "<testcase classname=\"SinMensajeTest\" name=\"b\"><error/></testcase>"
                + "<testcase classname=\"SinMensajeTest\" name=\"c\"><failure message=\"  \">  texto de c\n</failure><error message=\"otro\"/></testcase></testsuite>",
                StandardCharsets.UTF_8);
        List<ide.SurefireReportReader.FailureDetail> ds = ide.SurefireReportReader.readFiles(List.of(m)).failureDetails();
        assertEquals(3, ds.size(), "tres fallos");
        assertEquals("boom en a", ds.get(0).message(), "sin atributo: primera linea del texto, recortada");
        assertEquals(9, ds.get(0).line(), "linea del frame");
        assertEquals("", ds.get(1).message(), "sin texto ni atributo: vacio");
        assertEquals("texto de c", ds.get(2).message(), "atributo en blanco: el texto");

        // Lo ilegible sigue siendo ilegible, con el nombre del informe
        Path roto = dir.resolve("target/surefire-reports/TEST-RotoTest.xml");
        Files.writeString(roto, "<testsuite><testcase classname=\"R\" name=\"r\"><failure message=\"x\">", StandardCharsets.UTF_8);
        try {
            ide.SurefireReportReader.readFiles(List.of(roto));
            throw new AssertionError("un XML cortado debe ser ilegible");
        } catch (ide.SurefireReportReader.UnreadableReportException e) {
            assertEquals("TEST-RotoTest.xml", e.reportName(), "el informe ilegible se nombra");
        }
        Path doctype = dir.resolve("target/surefire-reports/TEST-DoctypeTest.xml");
        Files.writeString(doctype, "<?xml version=\"1.0\"?><!DOCTYPE testsuite [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                + "<testsuite><testcase classname=\"D\" name=\"d\"><failure message=\"&xxe;\"/></testcase></testsuite>", StandardCharsets.UTF_8);
        try {
            ide.SurefireReportReader.readFiles(List.of(doctype));
            throw new AssertionError("un informe con DOCTYPE no se admite");
        } catch (ide.SurefireReportReader.UnreadableReportException e) {
            assertEquals("TEST-DoctypeTest.xml", e.reportName(), "el informe con DOCTYPE se nombra");
        }
    }

    /** Lo que ve una vista que pide el log a trozos hasta que no queda mas. */
    private static String leerLogComoLaVista(Path log, int maxBytes) throws Exception {
        StringBuilder acc = new StringBuilder();
        long offset = 0;
        for (int i = 0; i < 10_000; i++) {
            ide.server.LogTailReader.Chunk c = ide.server.LogTailReader.read(log, offset, maxBytes, true);
            acc.append(c.text());
            assertTrue(c.nextOffset() >= offset, "el desplazamiento no retrocede");
            if (!c.hasMore()) {
                return acc.toString();
            }
            assertTrue(c.nextOffset() > offset, "cada lectura avanza (maxBytes=" + maxBytes + ")");
            offset = c.nextOffset();
        }
        throw new AssertionError("el log no acaba de leerse con maxBytes=" + maxBytes);
    }

    /** C2: cada linea del log que se enseña se corta a 2.000 caracteres con «… (N caracteres más)»; el log guardado queda entero. */
    private static void checkLogLineasLargas(Path dir) throws Exception {
        Files.createDirectories(dir);
        Path log = dir.resolve("stdout.log");
        String larga = "x".repeat(200_000);
        StringBuilder sb = new StringBuilder("inicio\n");
        for (int i = 0; i < 30; i++) {
            sb.append(larga).append('\n');
        }
        sb.append("fin\n");
        Files.writeString(log, sb.toString(), StandardCharsets.UTF_8);
        String esperadaLarga = "x".repeat(2000) + "… (198000 caracteres más)";
        for (int maxBytes : new int[] {ide.server.LogTailReader.DEFAULT_MAX_BYTES, ide.server.LogTailReader.MAX_ALLOWED_BYTES, 1000, 7, 1}) {
            String visto = leerLogComoLaVista(log, maxBytes);
            String[] lineas = visto.split("\n", -1);
            assertEquals(33, lineas.length, "maxBytes=" + maxBytes + ": inicio, 30 lineas, fin y el vacio final");
            assertEquals("inicio", lineas[0], "maxBytes=" + maxBytes + ": la primera linea queda igual");
            for (int i = 1; i <= 30; i++) {
                assertEquals(esperadaLarga, lineas[i], "maxBytes=" + maxBytes + ": la linea " + i + " se enseña cortada a 2.000");
            }
            assertEquals("fin", lineas[31], "maxBytes=" + maxBytes + ": la ultima linea queda igual");
            assertTrue(visto.length() < 100_000, "maxBytes=" + maxBytes + ": se enseñan " + visto.length() + " caracteres, no 6 MB");
        }
        assertTrue(Files.size(log) > 6_000_000L, "el log guardado queda entero: " + Files.size(log));
        assertEquals(sb.toString(), Files.readString(log, StandardCharsets.UTF_8), "el fichero del log no se toca");

        // El borde: 2.000 caracteres pasan enteros; con 2.001 se corta y dice cuantos faltan
        Files.writeString(log, "a".repeat(2000) + "\n" + "b".repeat(2001) + "\r\n" + "c".repeat(2002) + "\n", StandardCharsets.UTF_8);
        assertEquals("a".repeat(2000) + "\n" + "b".repeat(2000) + "… (2 caracteres más)\n" + "c".repeat(2000) + "… (2 caracteres más)\n",
                leerLogComoLaVista(log, 65_536), "el borde de 2.000 caracteres");
        // Los caracteres fuera del BMP no se parten por la mitad: 1.500 emojis son 3.000 caracteres de Java
        String emoji = "\uD83D\uDE00";
        Files.writeString(log, emoji.repeat(1500) + "\n", StandardCharsets.UTF_8);
        String vistoEmoji = leerLogComoLaVista(log, 65_536);
        assertEquals(emoji.repeat(1000) + "… (1000 caracteres más)\n", vistoEmoji, "un emoji no se parte al cortar");
        // Lo mismo con una linea que no cabe en un trozo y esta llena de tildes (dos bytes cada una)
        Files.writeString(log, "é".repeat(100_000) + "\nfin\n", StandardCharsets.UTF_8);
        assertEquals("é".repeat(2000) + "… (98000 caracteres más)\nfin\n", leerLogComoLaVista(log, 1000), "tildes en trozos de 1.000 bytes");

        // La ultima linea sin salto de linea (todavia se esta escribiendo, o no lleva): se enseña igual, cortada si pasa de 2.000
        Files.writeString(log, "abc", StandardCharsets.UTF_8);
        assertEquals("abc", leerLogComoLaVista(log, 65_536), "una linea corta sin salto de linea se enseña tal cual");
        Files.writeString(log, "x".repeat(5000), StandardCharsets.UTF_8);
        assertEquals("x".repeat(2000) + "… (3000 caracteres más)", leerLogComoLaVista(log, 65_536), "una linea larga sin salto de linea");
        // Un log que crece: lo que ya se leyo no se repite
        Files.writeString(log, "uno\npar", StandardCharsets.UTF_8);
        ide.server.LogTailReader.Chunk a = ide.server.LogTailReader.read(log, 0, 65_536, false);
        assertEquals("uno\npar", a.text(), "lo escrito hasta ahora");
        Files.writeString(log, "uno\npare\n", StandardCharsets.UTF_8);
        ide.server.LogTailReader.Chunk b = ide.server.LogTailReader.read(log, a.nextOffset(), 65_536, false);
        assertEquals("e\n", b.text(), "solo lo nuevo");
        assertTrue(!b.hasMore(), "no queda mas");
        // Un log que no existe sigue dando un trozo vacio
        assertEquals("", ide.server.LogTailReader.read(dir.resolve("no-existe.log"), 0, 65_536, true).text(), "sin fichero, vacio");
    }

    /** X1: el log de un check fallido de la PR corta cada linea que enseña igual que el log de las tareas (una sola funcion de corte). */
    private static void checkPrLogLineasLargas() {
        String larga = "[ERROR] " + "x".repeat(199_992);
        StringBuilder sb = new StringBuilder("inicio\n");
        for (int i = 0; i < 30; i++) {
            sb.append(larga).append('\n');
        }
        sb.append("[ERROR] corto\n[INFO] BUILD FAILURE\n");
        ide.pr.PrLogFilter.Result r = ide.pr.PrLogFilter.filter(sb.toString(), "", "/guardado/run.log");
        String esperada = "[ERROR] " + "x".repeat(1992) + "… (198000 caracteres más)";
        for (List<String> lineas : List.of(r.keyLines(), r.tailLines(), r.combinedLines())) {
            long cortadas = 0;
            long chars = 0;
            for (String l : lineas) {
                assertTrue(l.length() <= esperada.length(), "ninguna linea enseñada pasa de 2.000 + el aviso: " + l.length());
                cortadas += l.equals(esperada) ? 1 : 0;
                chars += l.length();
            }
            assertTrue(cortadas >= 23, "las lineas largas salen cortadas con su aviso: " + cortadas);
            assertTrue(chars < 100_000, "se enseñan " + chars + " caracteres, no 6 MB");
        }
        assertTrue(r.keyLines().contains("[ERROR] corto") && r.keyLines().contains("[INFO] BUILD FAILURE"), "las cortas salen tal cual");
        assertEquals(33, r.totalLines(), "el total cuenta las lineas del log entero");
        // El borde: 2.000 caracteres pasan enteros; con 2.001 se corta y dice cuantos faltan; un emoji no se parte
        String justa = "[ERROR] " + "a".repeat(1992);
        String unaMas = "[ERROR] " + "b".repeat(1993);
        String emoji = "[ERROR] z" + "\uD83D\uDE00".repeat(1000);
        ide.pr.PrLogFilter.Result borde = ide.pr.PrLogFilter.filter(justa + "\r\n" + unaMas + "\n" + emoji, "", "/g.log");
        assertEquals(List.of(justa, "[ERROR] " + "b".repeat(1992) + "… (1 caracteres más)",
                "[ERROR] z" + "\uD83D\uDE00".repeat(995) + "… (10 caracteres más)"), borde.keyLines(), "el borde de 2.000 caracteres");
    }

    /** X5: EscrituraLock.enCurso lee el cerrojo real: sin cerrojo o soltado es false; tomado, true; y mirarlo no lo toma. */
    private static void checkEscrituraEnCurso(Path dir) throws Exception {
        Path file = dir.resolve("repos/demo/escritura.lock");
        assertTrue(!ide.EscrituraLock.enCurso(file), "sin fichero de cerrojo no hay tarea en curso");
        try (ide.EscrituraLock lock = ide.EscrituraLock.acquire(file, "demo")) {
            assertTrue(ide.EscrituraLock.enCurso(file), "con el cerrojo tomado hay una tarea en curso");
            assertTrue(ide.EscrituraLock.enCurso(file), "y mirarlo no lo suelta");
            boolean ocupado = false;
            try {
                ide.EscrituraLock.acquire(file, "demo").close();
            } catch (ide.EscrituraLock.BusyException e) {
                ocupado = true;
            }
            assertTrue(ocupado, "el cerrojo sigue siendo de quien lo tomo");
        }
        assertTrue(!ide.EscrituraLock.enCurso(file), "soltado el cerrojo ya no hay tarea en curso");
        try (ide.EscrituraLock otra = ide.EscrituraLock.acquire(file, "demo")) {
            assertTrue(ide.EscrituraLock.enCurso(file), "y se puede volver a tomar y a mirar");
        }
        assertTrue(!ide.EscrituraLock.enCurso(file), "mirar no deja el cerrojo tomado");
    }

    private static void checkBoundedCapture() {
        // Debajo del tope no se pierde nada
        ide.BoundedCapture small = new ide.BoundedCapture(8, 8);
        byte[] hola = "hola mundo".getBytes(StandardCharsets.UTF_8);
        small.write(hola, 0, hola.length);
        assertEquals("hola mundo", small.text(), "10 bytes caben en 8 + 8");
        assertEquals(10L, small.totalBytes(), "cuenta los bytes");

        // Pasado el tope: principio, aviso con lo omitido y final, escrito de golpe, de a uno y a trozos
        String digits = "0123456789".repeat(10);
        for (int trozo : new int[] {100, 1, 7, 33}) {
            ide.BoundedCapture cap = new ide.BoundedCapture(8, 16);
            byte[] all = digits.getBytes(StandardCharsets.UTF_8);
            for (int off = 0; off < all.length; off += trozo) {
                cap.write(all, off, Math.min(trozo, all.length - off));
            }
            String text = cap.text();
            assertTrue(text.startsWith("01234567\n[... salida recortada: 76 bytes omitidos ...]\n"),
                    "trozo " + trozo + ": principio y aviso: " + text);
            assertTrue(text.endsWith("\n4567890123456789"), "trozo " + trozo + ": el final son los ultimos 16 bytes: " + text);
            assertEquals(100L, cap.totalBytes(), "trozo " + trozo + ": cuenta todo lo escrito");
        }

        // Un solo write mayor que todo el tope, y un byte suelto con write(int)
        ide.BoundedCapture big = new ide.BoundedCapture(4, 4);
        big.write("abcdefghijkl".getBytes(StandardCharsets.UTF_8), 0, 12);
        big.write('!');
        assertEquals("abcd\n[... salida recortada: 5 bytes omitidos ...]\njkl!", big.text(),
                "un write mayor que el tope y un byte suelto");

        // Con 150 MB por la salida, lo retenido sigue siendo el tope
        ide.BoundedCapture flood = new ide.BoundedCapture();
        byte[] line = ("x".repeat(199) + "\n").getBytes(StandardCharsets.UTF_8);
        for (long written = 0; written < 150_000_000L; written += line.length) {
            flood.write(line, 0, line.length);
        }
        assertTrue(flood.text().length() < 2_200_000, "lo retenido no pasa del tope: " + flood.text().length());
        assertTrue(flood.totalBytes() >= 150_000_000L, "cuenta los 150 MB");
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
                "OAuth token has expired",
                "Error: authentication failed or timed out")) {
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
                "{\"type\":\"session.auto_mode_resolved\",\"data\":{\"chosenModel\":\"modelo-pequeno-1\",\"availableModels\":[\"modelo-pequeno-1\"]}}",
                "{\"type\":\"assistant.message\",\"data\":{\"model\":\"modelo-pequeno-1\",\"content\":\"ok\"}}",
                "{\"type\":\"model.call_final_result\",\"data\":{\"model\":\"modelo-pequeno-1\",\"result\":\"success\"}}",
                "{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":364984000,\"accountingSnapshot\":{\"totalNanoAiu\":364984000,\"tokenDetails\":{\"input\":{\"tokenCount\":18104},\"cache_read\":{\"tokenCount\":1152},\"output\":{\"tokenCount\":5}},\"totalApiDurationMs\":1776}}}",
                "{\"type\":\"result\",\"exitCode\":0,\"usage\":{\"premiumRequests\":1}}"
        );
        CopilotUsage real = CopilotUsage.parseLines(realLines);
        assertEquals("modelo-pequeno-1", real.model(), "model real");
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
        assertEquals("copilot 1.0\nline2", loaded.get(0).agentVersion(), "rec1 version escape");
        assertEquals("copilot 1.0\nline2", loaded.get(0).copilotVersion(), "rec1 bridge copilotVersion");
        assertEquals("1.0", loaded.get(2).agentVersion(), "rec3 legacy version_copilot fallback");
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

    private static void checkBenchA0cProfilesAndUsage(Path workDir) throws Exception {
        // Perfiles fijos: copilot, claude, agy
        AgentProfile copilot = AgentProfile.named("copilot");
        assertEquals("copilot", copilot.command(), "copilot command");
        assertEquals("", copilot.promptFlag(), "copilot usa stdin");
        assertTrue(!copilot.usesPromptArg(), "copilot usesPromptArg false");
        AgentProfile copilotJson = copilot.withJsonOutput();
        assertTrue(copilotJson.baseArgs().contains("--output-format json"), "copilot withJsonOutput anade json");
        assertTrue(!copilotJson.baseArgs().contains("-s"), "copilot withJsonOutput quita -s");

        Path claudeSettings = workDir.resolve("dir con espacios/claude-sandbox.json");
        AgentProfile claude = AgentProfile.named("claude", claudeSettings);
        assertEquals("claude", claude.command(), "claude command");
        assertEquals("", claude.promptFlag(), "claude usa stdin");
        assertEquals("", claude.effortFlag(), "claude sin --effort");
        assertTrue(claude.baseArgs().contains("--safe-mode"), "claude --safe-mode");
        assertTrue(claude.baseArgs().contains("--output-format json"), "claude json");
        assertTrue(!claude.writeArgs().contains("--allowedTools"), "claude sin --allowedTools");
        assertTrue(!claude.writeArgs().contains("--permission-mode acceptEdits"), "claude sin acceptEdits bajo sandbox");
        assertTrue(claude.writeArgs().contains("--settings"), "claude --settings");
        assertEquals(claude, claude.withJsonOutput(), "withJsonOutput no altera claude");

        AgentInvocation claudeInv = new AgentInvocation(
                "demo", "p0", "prompt claude", workDir, "", claude, "haiku", "", "", true, 60, 0);
        List<String> claudeCmd = claudeInv.buildCommandLine();
        int settingsIdx = claudeCmd.indexOf("--settings");
        assertTrue(settingsIdx >= 0 && settingsIdx + 1 < claudeCmd.size(), "claudeCmd pasa --settings");
        assertEquals(claudeSettings.toAbsolutePath().normalize().toString(),
                claudeCmd.get(settingsIdx + 1), "ruta --settings intacta con espacios");

        AgentProfile agy = AgentProfile.named("agy");
        assertEquals("agy", agy.command(), "agy command");
        assertEquals("-p", agy.promptFlag(), "agy promptFlag -p");
        assertTrue(agy.usesPromptArg(), "agy usesPromptArg true");
        assertEquals("", agy.effortFlag(), "agy sin --effort");
        assertTrue(agy.baseArgs().contains("--disable-slash-commands"), "agy --disable-slash-commands");
        assertTrue(agy.baseArgs().contains("--output-format json"), "agy json");
        assertTrue(agy.writeArgs().contains("--dangerously-skip-permissions"), "agy writeArgs skip-permissions");
        assertTrue(agy.writeArgs().contains("--sandbox"), "agy writeArgs sandbox");
        assertEquals(agy, agy.withJsonOutput(), "withJsonOutput no altera agy");

        // Conservar promptFlag cuando se aplica withJsonOutput a un perfil con promptFlag y sin --output-format
        AgentProfile customArg = new AgentProfile("custom", "-s --flag", "", "", "--model", "", "", "-p");
        assertEquals("-p", customArg.withJsonOutput().promptFlag(), "withJsonOutput conserva promptFlag");

        boolean unknownRejected = false;
        try {
            AgentProfile.named("otro");
        } catch (IllegalArgumentException expected) {
            unknownRejected = true;
        }
        assertTrue(unknownRejected, "agente desconocido debe lanzar IllegalArgumentException");

        // buildCommandLine pone -p <prompt> al final para agy y rechaza > 100 KB
        AgentInvocation agyInv = new AgentInvocation(
                "demo", "p1", "Mi prompt exacto", workDir, "", agy, "gemini-4-hydrogen-medium", "high", "", true, 60, 0);
        List<String> agyCmd = agyInv.buildCommandLine();
        assertTrue(agyCmd.size() >= 4, "agyCmd tiene tokens");
        assertEquals("-p", agyCmd.get(agyCmd.size() - 2), "penultimo arg de agy debe ser -p");
        assertEquals("Mi prompt exacto", agyCmd.get(agyCmd.size() - 1), "ultimo arg de agy debe ser el prompt");
        assertTrue(!agyCmd.contains("high"), "agy no debe pasar --effort");

        String hugePrompt = "x".repeat(AgentProfile.MAX_PROMPT_ARG_BYTES + 1);
        AgentInvocation hugeAgy = new AgentInvocation(
                "demo", "p1", hugePrompt, workDir, "", agy, "gemini-4-hydrogen-medium", "", "", true, 60, 0);
        boolean oversizeRejected = false;
        try {
            hugeAgy.buildCommandLine();
        } catch (IllegalArgumentException expected) {
            oversizeRejected = true;
        }
        assertTrue(oversizeRejected, "prompt > 100 KB con promptFlag debe rechazarse antes de lanzar");

        // Parsers AgentUsage: copilot-jsonl, claude-json, agy-json
        String copilotSample = String.join("\n",
                "{\"type\":\"assistant.message\",\"data\":{\"model\":\"modelo-pequeno-1\",\"content\":\"ok\"}}",
                "{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":364984000,\"accountingSnapshot\":{\"totalNanoAiu\":364984000,\"tokenDetails\":{\"input\":{\"tokenCount\":18104},\"cache_read\":{\"tokenCount\":1152},\"output\":{\"tokenCount\":5}}}}}",
                "{\"type\":\"result\",\"exitCode\":0,\"usage\":{\"premiumRequests\":1}}");
        AgentUsage uCopilot = AgentUsage.parseText("copilot", copilotSample);
        assertEquals("copilot", uCopilot.agent(), "copilot agent");
        assertEquals("modelo-pequeno-1", uCopilot.model(), "copilot model");
        assertEquals(18104L, uCopilot.inputTokens(), "copilot input");
        assertEquals(1152L, uCopilot.cacheReadTokens(), "copilot cacheRead");
        assertTrue(uCopilot.cacheWriteTokens() == null, "copilot cacheWrite null");
        assertEquals(5L, uCopilot.outputTokens(), "copilot output");
        assertTrue(uCopilot.costUsd() == null, "copilot costUsd null");
        assertTrue(uCopilot.nanoAiu() != null, "copilot nanoAiu present");
        assertNear(364984000.0, uCopilot.nanoAiu(), 1e-6, "copilot nanoAiu");
        assertEquals(19261L, uCopilot.totalTokens(), "copilot totalTokens unificado (18104+1152+5)");
        assertEquals(1, uCopilot.premiumRequests(), "copilot premium");
        assertEquals(false, uCopilot.agentError(), "copilot no error");

        String claudeOkJson = """
                {"type":"result","subtype":"success","is_error":false,"num_turns":4,"result":"listo","total_cost_usd":0.02345,"usage":{"input_tokens":15,"cache_creation_input_tokens":500,"cache_read_input_tokens":2200,"output_tokens":120},"modelUsage":{"claude-haiku-5-5":{"costUSD":0.02345}}}
                """;
        AgentUsage uClaude = AgentUsage.parseText("claude", claudeOkJson);
        assertEquals("claude", uClaude.agent(), "claude agent");
        assertEquals("claude-haiku-5-5", uClaude.model(), "claude model");
        assertEquals(15L, uClaude.inputTokens(), "claude input");
        assertEquals(2200L, uClaude.cacheReadTokens(), "claude cacheRead");
        assertEquals(500L, uClaude.cacheWriteTokens(), "claude cacheWrite");
        assertEquals(120L, uClaude.outputTokens(), "claude output");
        assertEquals(4, uClaude.turns(), "claude turns");
        assertNear(0.02345, uClaude.costUsd(), 1e-9, "claude costUsd");
        assertTrue(uClaude.nanoAiu() == null, "claude nanoAiu null");
        assertEquals(2835L, uClaude.totalTokens(), "claude totalTokens");
        assertEquals(false, uClaude.agentError(), "claude no error");
        assertEquals("success", uClaude.agentStatus(), "claude status");

        String claudeErrJson = """
                {"type":"result","subtype":"error_max_turns","is_error":true,"num_turns":10,"total_cost_usd":0.05,"usage":{"input_tokens":10,"cache_creation_input_tokens":0,"cache_read_input_tokens":0,"output_tokens":20}}
                """;
        AgentUsage uClaudeErr = AgentUsage.parseText("claude", claudeErrJson);
        assertEquals(true, uClaudeErr.agentError(), "claude is_error true");
        assertEquals("error_max_turns", uClaudeErr.agentStatus(), "claude error status");

        String agyOkJson = """
                {"conversation_id":"c1","status":"SUCCESS","response":"ok","duration_seconds":2.1,"num_turns":3,"usage":{"input_tokens":10958,"output_tokens":79,"thinking_tokens":74,"cache_read_tokens":3000,"total_tokens":11037}}
                """;
        AgentUsage uAgy = AgentUsage.parseText("agy", agyOkJson);
        assertEquals("agy", uAgy.agent(), "agy agent");
        assertEquals(10958L, uAgy.inputTokens(), "agy input");
        assertEquals(3000L, uAgy.cacheReadTokens(), "agy cacheRead");
        assertTrue(uAgy.cacheWriteTokens() == null, "agy cacheWrite null");
        assertEquals(79L, uAgy.outputTokens(), "agy output");
        assertTrue(uAgy.turns() == null, "agy turns debe ser null (num_turns es siempre 1)");
        assertTrue(uAgy.costUsd() == null, "agy costUsd null");
        assertEquals(14037L, uAgy.totalTokens(), "agy totalTokens unificado (10958+3000+79)");
        assertEquals(false, uAgy.agentError(), "agy SUCCESS no error");
        assertEquals("SUCCESS", uAgy.agentStatus(), "agy status SUCCESS");

        String agyErrJson = """
                {"conversation_id":"c2","status":"ERROR","response":"","num_turns":1,"usage":{"input_tokens":100,"output_tokens":0,"cache_read_tokens":0,"total_tokens":100}}
                """;
        AgentUsage uAgyErr = AgentUsage.parseText("agy", agyErrJson);
        assertEquals(true, uAgyErr.agentError(), "agy status ERROR");
        assertEquals("ERROR", uAgyErr.agentStatus(), "agy status literal");

        // Round-trip BenchRunRecord con campos A0c + lectura de linea antigua + Report con tokens y $
        Path a0cJsonl = workDir.resolve("a0c-runs.jsonl");
        BenchRunRecord rClaude = new BenchRunRecord(
                "t1", 1, true, false, "", 2.5, null, null, "haiku", "",
                List.of("src/Calc.java"), false,
                "claude", 15L, 2200L, 500L, 120L, 4, 0.02345, "success", "java-arreglar.md", "0123456789ab");
        BenchRunRecord.append(a0cJsonl, rClaude);
        // Linea legacy A0c (version_copilot + agente=agy + total antigo)
        Files.writeString(a0cJsonl,
                Files.readString(a0cJsonl, StandardCharsets.UTF_8)
                        + "{\"tarea\":\"t2\",\"repeticion\":1,\"pasa\":false,\"fallo_entorno\":false,\"segundos\":1.0,\"nanoAiu\":100000000,\"creditos\":0.1,\"premiumRequests\":1,\"modelo\":\"m-old\",\"version_copilot\":\"1.0\",\"agente\":\"agy\",\"tokens_entrada\":1000,\"tokens_cache_lectura\":500,\"tokens_salida\":50,\"turnos\":1}\n",
                StandardCharsets.UTF_8);
        List<BenchRunRecord> loadedA0c = BenchRunRecord.loadAll(a0cJsonl);
        assertEquals(2, loadedA0c.size(), "carga nuevo y legacy");
        assertEquals("claude", loadedA0c.get(0).agent(), "agente round-trip");
        assertEquals(15L, loadedA0c.get(0).inputTokens(), "tokens_entrada");
        assertEquals(2200L, loadedA0c.get(0).cacheReadTokens(), "tokens_cache_lectura");
        assertEquals(500L, loadedA0c.get(0).cacheWriteTokens(), "tokens_cache_escritura");
        assertEquals(120L, loadedA0c.get(0).outputTokens(), "tokens_salida");
        assertEquals(4, loadedA0c.get(0).turns(), "turnos");
        assertNear(0.02345, loadedA0c.get(0).costUsd(), 1e-9, "coste_usd");
        assertEquals("success", loadedA0c.get(0).agentStatus(), "estado_agente");
        assertEquals("java-arreglar.md", loadedA0c.get(0).preamble(), "preambulo");
        assertEquals("0123456789ab", loadedA0c.get(0).preambleSha(), "preambulo_sha");
        assertEquals("agy", loadedA0c.get(1).agent(), "legacy A0c agente");
        assertEquals("1.0", loadedA0c.get(1).agentVersion(), "legacy version_copilot");
        assertEquals(1550L, loadedA0c.get(1).totalTokens(), "legacy agy totalTokens con formula unificada");
        assertTrue(loadedA0c.get(1).costUsd() == null, "legacy costUsd null");

        List<BenchTask> twoTasks = List.of(dummyTask("t1"), dummyTask("t2"));
        BenchReport.ModelSummary sClaude = BenchReport.summarize("haiku-base", twoTasks, List.of(
                rClaude,
                new BenchRunRecord("t2", 1, false, false, "", 1.5, null, null, "haiku", "",
                        List.of(), false, "claude", 10L, 1000L, 0L, 50L, 2, 0.0100, "success", "", "")));
        BenchReport.ModelSummary sAgy = BenchReport.summarize("hydrogen-base", twoTasks, List.of(
                new BenchRunRecord("t1", 1, false, false, "", 2.0, null, null, "gemini-4-hydrogen-medium", "",
                        List.of(), false, "agy", 9500L, 3000L, null, 250L, 1, null, "SUCCESS", "", ""),
                new BenchRunRecord("t2", 1, false, false, "", 2.0, null, null, "gemini-4-hydrogen-medium", "",
                        List.of(), false, "agy", 8000L, 2000L, null, 200L, 1, null, "SUCCESS", "", "")));
        assertNear(1947.5, sClaude.meanTokens(), 1e-9, "meanTokens claude");
        assertNear(3.0, sClaude.meanTurns(), 1e-9, "meanTurns claude");
        assertNear(0.016725, sClaude.meanCostUsd(), 1e-9, "meanCostUsd claude");
        assertNear(0.03345, sClaude.totalCostUsd(), 1e-9, "totalCostUsd claude");
        assertNear(11475.0, sAgy.meanTokens(), 1e-9, "meanTokens agy unificado");
        assertTrue(sAgy.meanTurns() == null, "meanTurns agy debe ser null aunque registro antiguo traiga 1");
        assertTrue(sAgy.meanCostUsd() == null, "agy meanCostUsd null");

        String formatted = BenchReport.formatReport("a0c-unit", List.of(sClaude, sAgy));
        assertTrue(formatted.contains("Ent.\tCacheL\tCacheE\tSal.\tTokens\tTurnos\tUSD\tTiempo(s)\tSuite\tEntorno\tSospech."),
                "cabecera con 4 columnas de tokens, Tokens, Turnos y USD");
        assertTrue(formatted.contains("\t—\t-\t2.00\t-\t0\t0\n"), "agy muestra em-dash en Turnos");
        assertTrue(formatted.contains("turnos medios=—"), "TOTAL de agy muestra turnos medios=—");
        assertTrue(formatted.contains("$0.0167"), "report muestra coste medio $");
        assertTrue(formatted.contains("tokens medios=1948"), "report muestra tokens medios redondeados");

        BenchReport.ComparisonResult crossCmp = BenchReport.compare(sClaude, sAgy);
        assertEquals(2, crossCmp.commonTaskCount(), "compare cruza claude vs agy");
        assertEquals(1, crossCmp.winsA(), "crossCmp winsA");
        assertEquals(1, crossCmp.ties(), "crossCmp ties");
        assertTrue(crossCmp.costUsdDiff() == null, "sin USD cuando un lado es agy");

        // Compare con cifras exactas en segundos, tokens y $ (significativo vs sin diferencia)
        BenchTask tk1 = dummyTask("t1");
        BenchTask tk2 = dummyTask("t2");
        BenchTask tk3 = dummyTask("t3");
        List<BenchTask> threeTasks = List.of(tk1, tk2, tk3);
        BenchReport.ModelSummary baseC = BenchReport.summarize("base-c", threeTasks, List.of(
                new BenchRunRecord("t1", 1, true, false, "", 10.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 10L, 1000L, 100L, 90L, 5, 0.10, "success", "", ""),
                new BenchRunRecord("t2", 1, true, false, "", 20.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 20L, 2000L, 200L, 180L, 5, 0.20, "success", "", ""),
                new BenchRunRecord("t3", 1, true, false, "", 40.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 40L, 4000L, 400L, 360L, 5, 0.40, "success", "", "")));
        // En skill-c baja exactamente un 50% en segundos, tokens y $ en las 3 tareas (std=0, EE=0, significativo)
        BenchReport.ModelSummary skillC = BenchReport.summarize("skill-c", threeTasks, List.of(
                new BenchRunRecord("t1", 1, true, false, "", 5.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 5L, 500L, 50L, 45L, 3, 0.05, "success", "s.md", "abc"),
                new BenchRunRecord("t2", 1, true, false, "", 10.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 10L, 1000L, 100L, 90L, 3, 0.10, "success", "s.md", "abc"),
                new BenchRunRecord("t3", 1, true, false, "", 20.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 20L, 2000L, 200L, 180L, 3, 0.20, "success", "s.md", "abc")));
        BenchReport.ComparisonResult exactCmp = BenchReport.compare(baseC, skillC);
        assertNear(-0.5, exactCmp.secondsDiff().meanRelChange(), 1e-9, "seconds rel -50%");
        assertNear(-0.5, exactCmp.tokensDiff().meanRelChange(), 1e-9, "tokens rel -50%");
        assertNear(-0.5, exactCmp.costUsdDiff().meanRelChange(), 1e-9, "cost rel -50%");
        assertEquals(3, exactCmp.secondsDiff().lowerCount(), "baja en 3/3 tareas");
        assertEquals(true, exactCmp.costUsdDiff().significant(), "costUsdDiff significativo");
        assertEquals("menor en skill-c", exactCmp.costUsdDiff().verdict(), "veredicto menor en skill-c");
        String cmpText = BenchReport.formatComparison("a0d-unit", exactCmp);
        assertTrue(cmpText.contains("Segundos: -50.0% ±0.0%"), "formatComparison Segundos");
        assertTrue(cmpText.contains("Tokens: -50.0% ±0.0%"), "formatComparison Tokens");
        assertTrue(cmpText.contains("USD: -50.0% ±0.0%"), "formatComparison USD");
        assertTrue(cmpText.contains("baja en 3/3 tareas | menor en skill-c"), "formatComparison veredicto coste");

        // Caso sin diferencia en coste: rel = [-0.20, +0.20] -> media 0%
        BenchReport.ModelSummary noisyC = BenchReport.summarize("noisy-c", List.of(tk1, tk2), List.of(
                new BenchRunRecord("t1", 1, true, false, "", 8.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 8L, 800L, 80L, 72L, 4, 0.08, "success", "", ""),
                new BenchRunRecord("t2", 1, true, false, "", 24.0, null, null, "haiku", "2.1", List.of(), false,
                        "claude", 24L, 2400L, 240L, 216L, 4, 0.24, "success", "", "")));
        BenchReport.ComparisonResult noisyCmp = BenchReport.compare(
                BenchReport.summarize("base-2", List.of(tk1, tk2), List.of(
                        new BenchRunRecord("t1", 1, true, false, "", 10.0, null, null, "haiku", "2.1", List.of(), false,
                                "claude", 10L, 1000L, 100L, 90L, 5, 0.10, "success", "", ""),
                        new BenchRunRecord("t2", 1, true, false, "", 20.0, null, null, "haiku", "2.1", List.of(), false,
                                "claude", 20L, 2000L, 200L, 180L, 5, 0.20, "success", "", ""))),
                noisyC);
        assertEquals(false, noisyCmp.costUsdDiff().significant(), "costUsdDiff ruido no significativo");
        assertEquals("sin diferencia", noisyCmp.costUsdDiff().verdict(), "veredicto sin diferencia");
    }

    private static void checkBenchM0RecordAndReport(Path workDir) throws Exception {
        // Linea nueva con brazo, ficha, herramienta y suite_pasa: round-trip exacto
        Path jsonl = workDir.resolve("m0-runs.jsonl");
        Map<String, Integer> tipos = new java.util.LinkedHashMap<>();
        tipos.put("llamadores", 2);
        tipos.put("impacto", 1);
        BenchRunRecord withTool = new BenchRunRecord(
                "t1", 1, true, false, "", 2.5, null, null, "haiku", "",
                List.of("src/main/java/A.java"), false,
                "claude", 15L, 2200L, 500L, 120L, 4, 0.02345, "success", "skill.md", "0123456789ab",
                "mapa-herr", true, 812, 3, tipos, Boolean.TRUE);
        BenchRunRecord noTool = new BenchRunRecord(
                "t2", 1, false, false, "", 1.0, null, null, "haiku", "",
                List.of(), false,
                "claude", 1L, 1L, 1L, 1L, 1, 0.01, "success", "", "",
                "mapa-base", null, null, null, null, null);
        BenchRunRecord.append(jsonl, withTool);
        BenchRunRecord.append(jsonl, noTool);
        String[] lines = Files.readString(jsonl, StandardCharsets.UTF_8).split("\n");
        assertTrue(lines[0].contains("\"brazo\":\"mapa-herr\""), "brazo escrito");
        assertTrue(lines[0].contains("\"ficha_cubre\":true"), "ficha_cubre escrito");
        assertTrue(lines[0].contains("\"ficha_caracteres\":812"), "ficha_caracteres escrito");
        assertTrue(lines[0].contains("\"mapa_consultas\":3"), "mapa_consultas escrito");
        assertTrue(lines[0].contains("\"mapa_tipos\":{\"llamadores\":2,\"impacto\":1}"), "mapa_tipos escrito");
        assertTrue(lines[0].contains("\"suite_pasa\":true"), "suite_pasa escrito");
        assertTrue(lines[1].contains("\"ficha_cubre\":null"), "ficha_cubre null sin ficha");
        assertTrue(lines[1].contains("\"mapa_consultas\":null"), "mapa_consultas null sin herramienta");
        assertTrue(lines[1].contains("\"mapa_tipos\":null"), "mapa_tipos null sin herramienta");
        assertTrue(lines[1].contains("\"suite_pasa\":null"), "suite_pasa null si no se midio");

        // Una linea antigua (sin campos M0) se sigue leyendo con nulos y brazo vacio
        Files.writeString(jsonl, Files.readString(jsonl, StandardCharsets.UTF_8)
                + "{\"tarea\":\"t3\",\"repeticion\":1,\"pasa\":true,\"fallo_entorno\":false,\"segundos\":1.0,\"modelo\":\"m\"}\n",
                StandardCharsets.UTF_8);
        List<BenchRunRecord> loaded = BenchRunRecord.loadAll(jsonl);
        assertEquals(3, loaded.size(), "tres lineas");
        assertEquals(withTool, loaded.get(0), "round-trip de la linea con herramienta");
        assertEquals(noTool, loaded.get(1), "round-trip de la linea sin herramienta");
        assertEquals("", loaded.get(2).arm(), "linea antigua sin brazo");
        assertTrue(loaded.get(2).suitePassed() == null, "linea antigua sin suite_pasa");
        assertTrue(loaded.get(2).mapaTypes() == null, "linea antigua sin mapa_tipos");

        // report: suite_pasa por tarea y total, sin contar los fallos de entorno
        List<BenchTask> tasks = List.of(dummyTask("t1"), dummyTask("t2"));
        BenchReport.ModelSummary suiteSummary = BenchReport.summarize("con-suite", tasks, List.of(
                suiteRun("t1", 1, true, Boolean.TRUE), suiteRun("t1", 2, true, Boolean.FALSE),
                suiteRun("t1", 3, true, null),
                suiteRun("t2", 1, false, Boolean.TRUE)));
        assertEquals(1, suiteSummary.taskStats().get("t1").suitePassedRuns(), "t1 suite true");
        assertEquals(2, suiteSummary.taskStats().get("t1").suiteMeasuredRuns(), "t1 suite medida (null no cuenta)");
        assertEquals(2, suiteSummary.totalSuitePassed(), "total suite true");
        assertEquals(3, suiteSummary.totalSuiteMeasured(), "total suite medida");
        String report = BenchReport.formatReport("m0", List.of(suiteSummary));
        assertTrue(report.contains("Tiempo(s)\tSuite\tEntorno\tSospech."), "cabecera con columna Suite");
        assertTrue(report.contains("suite_pasa=2/3"), "total con suite_pasa");
        String legacyReport = BenchReport.formatReport("m0", List.of(
                BenchReport.summarize("sin-suite", tasks, List.of(suiteRun("t1", 1, true, null)))));
        assertTrue(!legacyReport.contains("suite_pasa="), "sin datos de suite no se muestra el total");

        // compare --z: cifras exactas. A = [1, 1, 1, 1]; B = [1, 2/3, 0, 0] -> d = [0, 1/3, 1, 1], media 7/12, EE 0.25
        List<BenchTask> four = List.of(dummyTask("t1"), dummyTask("t2"), dummyTask("t3"), dummyTask("t4"));
        BenchReport.ModelSummary a = BenchReport.summarize("a", four, List.of(
                runOk("t1", 1, true, "a"), runOk("t2", 1, true, "a"), runOk("t3", 1, true, "a"), runOk("t4", 1, true, "a")));
        BenchReport.ModelSummary b = BenchReport.summarize("b", four, List.of(
                runOk("t1", 1, true, "b"),
                runOk("t2", 1, true, "b"), runOk("t2", 2, true, "b"), runOk("t2", 3, false, "b"),
                runOk("t3", 1, false, "b"), runOk("t4", 1, false, "b")));
        BenchReport.ComparisonResult defaultZ = BenchReport.compare(a, b);
        assertNear(7.0 / 12.0, defaultZ.meanDiff(), 1e-9, "media de la diferencia");
        assertNear(0.25, defaultZ.standardError(), 1e-9, "EE de la diferencia");
        assertNear(1.96, defaultZ.z(), 1e-12, "z por defecto 1,96");
        assertNear(1.96 * 0.25, defaultZ.margin(), 1e-9, "margen con z 1,96");
        assertTrue(defaultZ.significant(), "con z 1,96 la diferencia es significativa (0,5833 >= 0,49)");
        BenchReport.ComparisonResult bonferroni = BenchReport.compare(a, b, 2.5);
        assertNear(2.5, bonferroni.z(), 1e-12, "z 2,5");
        assertNear(2.5 * 0.25, bonferroni.margin(), 1e-9, "margen con z 2,5");
        assertTrue(!bonferroni.significant(), "con z 2,5 ya no (0,5833 < 0,625)");
        assertEquals("sin diferencia", bonferroni.verdict(), "veredicto con z 2,5");
        String zText = BenchReport.formatComparison("m0", bonferroni);
        assertTrue(zText.contains("Intervalo: ±2.5·EE"), "el texto dice el z usado");
        assertTrue(zText.contains("+58.3% ±62.5% (EE=0.2500)"), "diferencia y margen con z 2,5");
        assertTrue(BenchReport.formatComparison("m0", defaultZ).contains("+58.3% ±49.0% (EE=0.2500)"),
                "diferencia y margen con z 1,96");

        // compare muestra suite_pasa: A siempre true; B true, false, false, true -> d = [0, 1, 1, 0]
        List<BenchRunRecord> suiteA = new ArrayList<>();
        List<BenchRunRecord> suiteB = new ArrayList<>();
        Boolean[] bSuite = {Boolean.TRUE, Boolean.FALSE, Boolean.FALSE, Boolean.TRUE};
        for (int i = 0; i < 4; i++) {
            suiteA.add(suiteRun("t" + (i + 1), 1, true, Boolean.TRUE));
            suiteB.add(suiteRun("t" + (i + 1), 1, true, bSuite[i]));
        }
        BenchReport.ComparisonResult suiteCmp = BenchReport.compare(
                BenchReport.summarize("sa", four, suiteA), BenchReport.summarize("sb", four, suiteB));
        assertEquals(4, suiteCmp.suiteDiff().taskCount(), "suite: 4 tareas comunes");
        assertNear(0.5, suiteCmp.suiteDiff().meanDiff(), 1e-9, "suite: media de la diferencia");
        assertNear(Math.sqrt(1.0 / 3.0) / 2.0, suiteCmp.suiteDiff().standardError(), 1e-9, "suite: EE");
        String suiteText = BenchReport.formatComparison("m0", suiteCmp);
        assertTrue(suiteText.contains("suite_pasa (sa - sb): +50.0%"), "formatComparison muestra suite_pasa");
        assertTrue(BenchReport.compare(a, b).suiteDiff() == null, "sin datos de suite no hay suiteDiff");
    }

    private static void checkBenchM0TaskAndSuite(Path workDir) throws Exception {
        // tarea.properties: campos nuevos con round-trip y valores por defecto en tareas antiguas
        Path file = workDir.resolve("tarea.properties");
        BenchTask hidden = new BenchTask("t1", "demo", "base", "src", "instr",
                "mvn -q -o test -Dtest=ATest,BTest -Dsurefire.failIfNoSpecifiedTests=false", "mod",
                List.of("src/test/java/ATest.java"), "agente", 180,
                false, "mvn -q -o verify", "paquetes", List.of("a.B#x", "a.C#y"));
        hidden.save(file);
        BenchTask loaded = BenchTask.load(file, "t1");
        assertEquals(hidden, loaded, "round-trip con oculto y suite");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.contains("oraculo.visible=false"), "se guarda oraculo.visible=false");
        assertTrue(text.contains("suite.modo=paquetes"), "se guarda suite.modo");

        Path legacy = workDir.resolve("legacy.properties");
        Files.writeString(legacy, "id=t0\nrepo=demo\ncommit.base=b\ncommit.origen=s\ninstruccion=i\n"
                + "oraculo.cmd=mvn -q -o test -Dtest\\=A\noraculo.ficheros=src/test/java/A.java\n", StandardCharsets.UTF_8);
        BenchTask old = BenchTask.load(legacy, "t0");
        assertTrue(old.oracleVisible(), "por defecto el oraculo es visible");
        assertEquals("completa", old.suiteMode(), "por defecto suite completa");
        assertEquals("", old.suiteCmd(), "sin suite.cmd explicito");
        assertEquals(List.of(), old.knownFailures(), "sin fallos conocidos");
        Files.writeString(legacy, Files.readString(legacy, StandardCharsets.UTF_8) + "suite.modo=todo\n", StandardCharsets.UTF_8);
        try {
            BenchTask.load(legacy, "t0");
            throw new AssertionError("suite.modo invalido debia fallar");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("completa|paquetes"), "mensaje del modo invalido: " + e.getMessage());
        }

        // SuiteSpec: orden de la suite completa (se quita -Dtest) y por paquetes
        BenchTask mvn = new BenchTask("t1", "demo", "base", "src", "instr",
                "mvn -q -o test -Dtest=ATest,BTest -Dsurefire.failIfNoSpecifiedTests=false", "",
                List.of("src/test/java/ATest.java"), "agente", 180);
        assertEquals(java.util.Optional.of(List.of("mvn", "-q", "-o", "test", "-Dsurefire.failIfNoSpecifiedTests=false")),
                SuiteSpec.command(mvn, List.of()), "suite completa derivada del oraculo");
        List<String> touched = List.of("src/main/java/org/x/a/A.java", "src/main/java/org/x/a/B.java",
                "src/main/java/org/x/b/C.java", "src/test/java/org/x/a/ATest.java", "README.md",
                "src/main/resources/x.properties", "src/main/java/Raiz.java");
        BenchTask pk = new BenchTask("t1", "demo", "base", "src", "instr", mvn.oracleCmd(), "",
                mvn.oracleFiles(), "agente", 180, true, "", "paquetes", List.of());
        assertEquals(java.util.Optional.of(List.of("mvn", "-q", "-o", "test", "-Dsurefire.failIfNoSpecifiedTests=false",
                        "-Dtest=org/x/a/*,org/x/b/*")),
                SuiteSpec.command(pk, touched), "suite por paquetes de lo tocado en src/main");
        assertTrue(SuiteSpec.command(pk, List.of("README.md", "src/test/java/org/x/a/ATest.java")).isEmpty(),
                "por paquetes sin src/main tocado no hay suite");
        BenchTask explicit = new BenchTask("t1", "demo", "base", "src", "instr", "java X", "",
                mvn.oracleFiles(), "agente", 180, true, "mvn -q -o verify", "completa", List.of());
        assertEquals(java.util.Optional.of(List.of("mvn", "-q", "-o", "verify")),
                SuiteSpec.command(explicit, List.of()), "suite.cmd explicito manda");
        BenchTask notDerivable = new BenchTask("t1", "demo", "base", "src", "instr", "java X", "",
                mvn.oracleFiles(), "agente", 180);
        assertTrue(SuiteSpec.command(notDerivable, List.of()).isEmpty(), "sin -Dtest ni suite.cmd no hay suite");

        // SuiteRun: tests fallidos desde los informes surefire y veredicto sin contar los conocidos
        Path reports = workDir.resolve("reports");
        Files.createDirectories(reports);
        Files.writeString(reports.resolve("TEST-a.A.xml"), "<testsuite name=\"a.A\">"
                + "<testcase classname=\"a.A\" name=\"ok\"/>"
                + "<testcase classname=\"a.A\" name=\"rota\"><failure message=\"x\"/></testcase>"
                + "<testcase classname=\"a.A\" name=\"error\"><error message=\"y\"/></testcase>"
                + "<testcase classname=\"a.A\" name=\"omitida\"><skipped/></testcase></testsuite>", StandardCharsets.UTF_8);
        Files.writeString(reports.resolve("otro.txt"), "no es un informe", StandardCharsets.UTF_8);
        assertEquals(java.util.Set.of("a.A#rota", "a.A#error"), SuiteRun.failedTests(reports), "tests fallidos");
        assertEquals(java.util.Set.of(), SuiteRun.failedTests(workDir.resolve("no-existe")), "sin informes");
        ExternalProcess.Result ok = result(0, "", "", false);
        ExternalProcess.Result ko = result(1, "", "", false);
        assertEquals(Boolean.TRUE, SuiteRun.verdict(ok, java.util.Set.of(), List.of()), "exit 0 pasa");
        assertEquals(Boolean.FALSE, SuiteRun.verdict(ko, java.util.Set.of("a.A#rota"), List.of()), "falla un test");
        assertEquals(Boolean.TRUE, SuiteRun.verdict(ko, java.util.Set.of("a.A#rota"), List.of("a.A#rota")),
                "solo falla un test que ya fallaba en el origen");
        assertEquals(Boolean.FALSE, SuiteRun.verdict(ko, java.util.Set.of("a.A#rota", "a.A#error"), List.of("a.A#rota")),
                "falla ademas uno nuevo");
        assertEquals(Boolean.FALSE, SuiteRun.verdict(ko, java.util.Set.of(), List.of("a.A#rota")),
                "no compila o no hay informe: no pasa");
        assertTrue(SuiteRun.verdict(result(1, "", "", true), java.util.Set.of(), List.of()) == null, "tiempo agotado: null");

        // OracleOutcome: compila o no, falla, sin tests o pasa
        var oneTestPassed = new ide.SurefireReportReader.Summary(1, 1, 0, 0, 0, List.of());
        assertEquals(OracleOutcome.PASA, OracleOutcome.of(ok, oneTestPassed), "exit 0 con 1 test pasa");
        assertEquals(OracleOutcome.SIN_TESTS, OracleOutcome.of(ok), "exit 0 sin XML da SIN_TESTS");
        assertEquals(OracleOutcome.FALLA, OracleOutcome.of(result(1, "Tests run: 3, Failures: 1", "", false),
                new ide.SurefireReportReader.Summary(3, 3, 0, 1, 0, List.of())), "falla");
        assertEquals(OracleOutcome.NO_COMPILA, OracleOutcome.of(result(1,
                "[ERROR] COMPILATION ERROR :\n[ERROR] /w/src/test/java/ATest.java:[12,9] cannot find symbol", "", false)),
                "maven no compila");
        assertEquals(OracleOutcome.NO_COMPILA, OracleOutcome.of(result(1, "",
                "tests/T.java:5: error: cannot find symbol", false)), "javac no compila");
        assertEquals(OracleOutcome.TIEMPO, OracleOutcome.of(result(1, "", "", true)), "tiempo");
        assertEquals("ATest.java:[12,9] cannot find symbol", OracleOutcome.firstCompileError(
                result(1, "[ERROR] COMPILATION ERROR :\n[ERROR] /w/src/test/java/ATest.java:[12,9] cannot find symbol\n", "", false)),
                "primera linea de error de maven, sin la ruta");
        assertEquals("T.java:5: error: cannot find symbol", OracleOutcome.firstCompileError(
                result(1, "", "x\ntests/T.java:5: error: cannot find symbol\n", false)), "primera linea de error de javac, sin la ruta");
        assertEquals("", OracleOutcome.firstCompileError(ok), "sin error");
    }

    private static void checkBenchM0ArmsFichaTool(Path workDir) throws Exception {
        // Brazos: parseo de brazos.properties
        Path file = workDir.resolve("brazos.properties");
        Files.writeString(file, String.join("\n",
                "brazo.1.etiqueta=mapa-base",
                "brazo.1.agente=claude",
                "brazo.1.modelo=haiku",
                "brazo.1.preambulo=skills/java-arreglar-v2.md",
                "brazo.2.etiqueta=mapa-prompt",
                "brazo.2.agente=claude",
                "brazo.2.modelo=haiku",
                "brazo.2.preambulo=skills/java-arreglar-v2.md",
                "brazo.2.ficha=si",
                "brazo.2.sufijo=docs/sufijo.md",
                "brazo.10.etiqueta=mapa-herr",
                "brazo.10.agente=agy",
                "brazo.10.herramienta=si",
                ""), StandardCharsets.UTF_8);
        List<BenchArm> arms = BenchArm.load(file);
        assertEquals(3, arms.size(), "tres brazos");
        assertEquals(List.of("mapa-base", "mapa-prompt", "mapa-herr"),
                arms.stream().map(BenchArm::label).toList(), "orden numerico (10 va despues de 2)");
        assertEquals(new BenchArm("mapa-base", "claude", "haiku", Path.of("skills/java-arreglar-v2.md"),
                false, false, null), arms.get(0), "brazo 1");
        assertTrue(arms.get(1).ficha() && !arms.get(1).tool(), "brazo 2: ficha sin herramienta");
        assertEquals(Path.of("docs/sufijo.md"), arms.get(1).suffix(), "brazo 2: sufijo");
        assertTrue(arms.get(2).tool() && !arms.get(2).ficha() && arms.get(2).preamble() == null, "brazo 10");
        assertEquals("", arms.get(2).model(), "sin modelo");
        assertThrowsMessage(() -> BenchArm.load(writeArms(workDir, "brazo.1.etiqueta=a\nbrazo.1.agente=claude\n"
                + "brazo.2.etiqueta=a\nbrazo.2.agente=claude\n")), "repetida", "etiqueta repetida");
        assertThrowsMessage(() -> BenchArm.load(writeArms(workDir, "brazo.1.etiqueta=a\nbrazo.1.agente=gpt\n")),
                "Agente desconocido", "agente invalido");
        assertThrowsMessage(() -> BenchArm.load(writeArms(workDir, "brazo.1.etiqueta=a\nbrazo.1.agente=claude\n"
                + "brazo.1.ficah=si\n")), "brazo.1.ficah", "campo mal escrito");
        assertThrowsMessage(() -> BenchArm.load(writeArms(workDir, "brazo.1.etiqueta=a\nbrazo.1.agente=claude\n"
                + "brazo.1.ficha=quizas\n")), "si|no", "ficha ni si ni no");
        assertThrowsMessage(() -> BenchArm.load(writeArms(workDir, "brazo.1.agente=claude\n")),
                "etiqueta", "falta etiqueta");
        assertThrowsMessage(() -> BenchArm.load(writeArms(workDir, "# vacio\n")), "ningun brazo", "sin brazos");

        // Rotacion: k = tarea*repeat + (rep-1); empieza en k mod n
        List<String> order = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            order.add(BenchArm.rotate(arms, k).stream().map(BenchArm::label).reduce("", (a, b) -> a + b.charAt(5)));
        }
        assertEquals(List.of("bph", "phb", "hbp", "bph"), order, "rotacion de tres brazos");

        // Ficha: lectura del JSON y cobertura de los ficheros de src/main que cambio el origen
        BenchFicha ficha = BenchFicha.parse("{\"texto\":\"Clase A\\nmetodo m()\",\"ficheros\":[\"src/main/java/a/A.java\",\"src/main/java/b/B.java\"]}\n");
        assertEquals("Clase A\nmetodo m()", ficha.text(), "texto de la ficha");
        assertEquals(List.of("src/main/java/a/A.java", "src/main/java/b/B.java"), ficha.files(), "ficheros de la ficha");
        assertTrue(ficha.covers(List.of("src/test/java/a/ATest.java", "src/main/java/b/B.java")), "cubre B");
        assertTrue(!ficha.covers(List.of("src/test/java/a/ATest.java", "src/main/java/c/C.java")), "no cubre C");
        assertTrue(!ficha.covers(List.of("src/test/java/a/ATest.java")), "sin ficheros de src/main no cubre");
        assertTrue(!BenchFicha.parse("{\"texto\":\"\",\"ficheros\":[]}").covers(List.of("src/main/java/b/B.java")),
                "ficha vacia no cubre");
        assertEquals(0, BenchFicha.parse("{\"texto\":\"\",\"ficheros\":[]}").text().length(), "ficha vacia");
        assertThrowsMessage(() -> BenchFicha.parse("no es json"), "JSON", "salida que no es JSON");
        assertThrowsMessage(() -> BenchFicha.parse("{\"ficheros\":[]}"), "texto", "falta texto");

        // Registro de uso de la herramienta: copia a la carpeta de la ejecucion y cuenta por pregunta
        Path wt = workDir.resolve("wt");
        Path runDir = workDir.resolve("run");
        Files.createDirectories(wt.resolve(".idefalso"));
        Files.createDirectories(runDir);
        Files.writeString(wt.resolve(".idefalso/mapa-uso.jsonl"),
                "{\"pregunta\":\"llamadores\",\"resultados\":3,\"caracteres\":120,\"ms\":4}\n"
                + "{\"pregunta\":\"impacto\",\"resultados\":1,\"caracteres\":40,\"ms\":2}\n"
                + "\n"
                + "{\"pregunta\":\"llamadores\",\"resultados\":0,\"caracteres\":10,\"ms\":1}\n", StandardCharsets.UTF_8);
        MapaUsage usage = MapaUsage.collect(wt, runDir);
        assertEquals(3, usage.queries(), "tres consultas (la linea en blanco no cuenta)");
        assertEquals(Map.of("llamadores", 2, "impacto", 1), usage.types(), "tipos de pregunta");
        assertTrue(Files.isRegularFile(runDir.resolve("mapa-uso.jsonl")), "se copia a la carpeta de la ejecucion");
        MapaUsage none = MapaUsage.collect(workDir.resolve("otro-wt"), runDir.resolveSibling("run2"));
        assertEquals(0, none.queries(), "sin registro: cero consultas");
        assertEquals(Map.of(), none.types(), "sin registro: sin tipos");

        // Lanzador de ide para el PATH del agente
        Path launcherDir = workDir.resolve("launcher");
        Path sh = ToolLauncher.install(launcherDir, List.of("/j/bin/java", "-cp", "/a b/c", "ide.Ide"), false);
        assertEquals("ide", sh.getFileName().toString(), "lanzador sh");
        assertEquals("#!/bin/sh\nexec '/j/bin/java' '-cp' '/a b/c' 'ide.Ide' \"$@\"\n",
                Files.readString(sh, StandardCharsets.UTF_8), "contenido sh");
        assertTrue(Files.isExecutable(sh), "el lanzador sh es ejecutable");
        Path cmd = ToolLauncher.install(workDir.resolve("launcher-win"),
                List.of("C:\\j\\bin\\java.exe", "-cp", "C:\\a b\\c", "ide.Ide"), true);
        assertEquals("ide.cmd", cmd.getFileName().toString(), "lanzador cmd");
        assertEquals("@echo off\r\n\"C:\\j\\bin\\java.exe\" \"-cp\" \"C:\\a b\\c\" \"ide.Ide\" %*\r\n",
                Files.readString(cmd, StandardCharsets.UTF_8), "contenido cmd");
        Map<String, String> env = new java.util.HashMap<>(Map.of("PATH", "/usr/bin"));
        ToolLauncher.prependToPath(env, launcherDir);
        assertEquals(launcherDir + java.io.File.pathSeparator + "/usr/bin", env.get("PATH"), "PATH con el lanzador delante");
        List<String> current = ToolLauncher.command(AppConfig.load(workDir.resolve("sin-config")));
        assertEquals(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("java.class.path"), "ide.Ide"), current, "por defecto: java y classpath del proceso");
        Path cfgHome = workDir.resolve("cfg-home");
        Files.createDirectories(cfgHome);
        Files.writeString(cfgHome.resolve("config.properties"), "bench.lanzador=/x/java -cp /y FakeMapa\n", StandardCharsets.UTF_8);
        assertEquals(List.of("/x/java", "-cp", "/y", "FakeMapa"), ToolLauncher.command(AppConfig.load(cfgHome)),
                "bench.lanzador manda sobre el java del proceso");
    }

    private static void checkFase1DebtAndGains(Path workDir) throws Exception {
        // 1. JavaLevelResolver sin AppConfig
        Path pomRepo = workDir.resolve("pom-repo");
        Files.createDirectories(pomRepo);
        Files.writeString(pomRepo.resolve("pom.xml"),
                "<project><properties><maven.compiler.release>17</maven.compiler.release></properties></project>",
                StandardCharsets.UTF_8);
        assertEquals(17, ide.nav.JavaLevelResolver.resolve(pomRepo), "JavaLevelResolver debe leer 17 del pom sin AppConfig");
        Path fakeJdk11 = workDir.resolve("custom-jdk");
        Files.createDirectories(fakeJdk11);
        assertEquals(11, ide.nav.JavaLevelResolver.resolve(pomRepo, fakeJdk11.toString(), Map.of("11", fakeJdk11.toString())),
                "JavaLevelResolver debe resolver desde configuredJdks");

        // 2. HandoffUpdatePolicy
        assertEquals(ide.HandoffUpdatePolicy.AUTO, ide.HandoffUpdatePolicy.parse(""), "vacio -> AUTO");
        assertEquals(ide.HandoffUpdatePolicy.SIEMPRE, ide.HandoffUpdatePolicy.parse("siempre"), "siempre");
        assertEquals(ide.HandoffUpdatePolicy.NUNCA, ide.HandoffUpdatePolicy.parse("nunca"), "nunca");
        assertThrowsMessage(() -> ide.HandoffUpdatePolicy.parse("otra"), "handoff.update invalido", "politica invalida");
        assertTrue(!ide.HandoffUpdatePolicy.AUTO.shouldUpdate(false, false, false), "AUTO sin write ni diff -> false");
        assertTrue(ide.HandoffUpdatePolicy.AUTO.shouldUpdate(false, true, false), "AUTO con write -> true");
        assertTrue(ide.HandoffUpdatePolicy.AUTO.shouldUpdate(false, false, true), "AUTO con diff -> true");
        assertTrue(!ide.HandoffUpdatePolicy.SIEMPRE.shouldUpdate(true, true, true), "noUpdate manda siempre");
        assertTrue(ide.HandoffUpdatePolicy.SIEMPRE.shouldUpdate(false, false, false), "SIEMPRE sin noUpdate -> true");

        // 3. Sealed Proposal
        Path runDir = workDir.resolve("run1");
        ide.HandoffStore.Proposal p1 = new ide.HandoffStore.Proposal.NoChanges(runDir);
        ide.HandoffStore.Proposal p2 = new ide.HandoffStore.Proposal.Unchanged(runDir);
        ide.HandoffStore.Proposal p3 = new ide.HandoffStore.Proposal.Rejected(runDir, "err");
        ide.HandoffStore.Proposal p4 = new ide.HandoffStore.Proposal.Pending(runDir, "c", "d", 1, 2);
        assertEquals("NO_CHANGES", p1.statusName(), "NoChanges");
        assertEquals("UNCHANGED", p2.statusName(), "Unchanged");
        assertEquals("REJECTED", p3.statusName(), "Rejected");
        assertEquals("PENDING", p4.statusName(), "Pending");

        // 4. SkillCatalog (user override + builtin + traversal)
        Path home = workDir.resolve("skill-home");
        Path userSkills = home.resolve("skills");
        Path builtInSkills = workDir.resolve("builtin-skills");
        Files.createDirectories(userSkills);
        Files.createDirectories(builtInSkills);
        Files.writeString(builtInSkills.resolve("java-arreglar-v2.md"), "# Builtin\nRegla base\n", StandardCharsets.UTF_8);
        Files.writeString(builtInSkills.resolve("extra.md"), "# Extra\nTexto\n", StandardCharsets.UTF_8);
        Files.writeString(userSkills.resolve("extra.md"), "# Extra User\nSobrescrito\n", StandardCharsets.UTF_8);

        ide.SkillCatalog catalog = new ide.SkillCatalog(AppConfig.load(home), builtInSkills);
        var list = catalog.listAll();
        assertEquals(2, list.size(), "debe listar 2 skills sin duplicados");
        var extraSel = catalog.resolveById("extra");
        assertTrue(extraSel.content().contains("Sobrescrito"), "skill de usuario debe tener prioridad");
        assertEquals(12, extraSel.sha12().length(), "sha12 de 12 hex");
        assertTrue(catalog.resolveById("none").isEmpty(), "none -> vacio");
        assertThrowsMessage(() -> catalog.resolveById("../secret"), "invalido", "traversal en skill id");

        // 5. AgentProfile endurecido y withCopilotOptions
        assertTrue(AgentProfile.DEFAULT_WRITE_ARGS.contains("--disable-builtin-mcps"),
                "DEFAULT_WRITE_ARGS debe incluir --disable-builtin-mcps");
        AgentProfile hardened = AgentProfile.named("copilot").withCopilotOptions(true, List.of("mvn", "gh"));
        assertTrue(hardened.baseArgs().contains("--no-custom-instructions"), "debe anadir --no-custom-instructions");
        assertTrue(hardened.writeArgs().contains("--allow-tool=shell(mvn)"), "debe anadir shell(mvn)");
        assertTrue(hardened.writeArgs().contains("--allow-tool=shell(gh)"), "debe anadir shell(gh)");
        assertThrowsMessage(() -> AgentProfile.named("copilot").withCopilotOptions(false, List.of("mvn;rm")),
                "invalida", "rechazar shell tool peligrosa");

        // 6. AgentMetrics (Copilot JSONL, Claude JSON, texto plano)
        var runPlain = new ide.AgentRunner.RunResult(runDir, "Respuesta normal", "", 0, 1234L, false, 1, false, 16L);
        var mPlain = ide.AgentMetrics.fromRun(runPlain, "gpt-5", "medium", "java-arreglar-v2");
        assertEquals(1234L, mPlain.durationMs(), "durationMs");
        assertEquals(null, mPlain.totalTokens(), "texto plano sin tokens");

        String claudeOut = "{\"is_error\":false,\"total_cost_usd\":0.0123,\"usage\":{\"input_tokens\":100,\"cache_read_input_tokens\":50,\"output_tokens\":25}}";
        var mClaude = ide.AgentMetrics.fromRun(
                new ide.AgentRunner.RunResult(runDir, claudeOut, "", 0, 500L, false, 1, false, claudeOut.length()),
                "haiku", "", "");
        assertEquals(175L, mClaude.totalTokens(), "totalTokens Claude");
        assertNear(0.0123, mClaude.costUsd(), 1e-6, "costUsd Claude");

        String copilotOut = "{\"type\":\"session.usage_checkpoint\",\"inputTokens\":10,\"cachedTokens\":20,\"outputTokens\":5,\"nanoAiu\":250000000,\"premiumRequests\":1}\n";
        var mCopilot = ide.AgentMetrics.fromRun(
                new ide.AgentRunner.RunResult(runDir, copilotOut, "", 0, 800L, false, 1, false, copilotOut.length()),
                "gpt-5", "low", "");
        assertEquals(35L, mCopilot.totalTokens(), "totalTokens Copilot");
        assertNear(250_000_000.0, mCopilot.nanoAiu(), 1.0, "nanoAiu Copilot");
        assertEquals(1, mCopilot.premiumRequests(), "premiumRequests Copilot");
    }

    private static Path writeArms(Path dir, String content) throws Exception {
        Path f = dir.resolve("brazos-malos.properties");
        Files.writeString(f, content, StandardCharsets.UTF_8);
        return f;
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void assertThrowsMessage(ThrowingRunnable action, String fragment, String label) throws Exception {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains(fragment), label + ": mensaje sin '" + fragment + "': " + e.getMessage());
            return;
        }
        throw new AssertionError(label + ": debia lanzar IllegalArgumentException");
    }

    private static ExternalProcess.Result result(int exit, String out, String err, boolean timedOut) {
        return new ExternalProcess.Result(exit, out, err, 0L, timedOut, false, false, 0L, 0L);
    }

    private static BenchRunRecord suiteRun(String taskId, int rep, boolean passed, Boolean suite) {
        return new BenchRunRecord(taskId, rep, passed, false, "", 1.0, null, null, "m", "",
                List.of(), false, "claude", null, null, null, null, null, null, "", "", "",
                "", null, null, null, null, suite);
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

    private static void checkFase2GitAndMapa(Path workDir) throws Exception {
        Path repoDir = workDir.resolve("git-mapa-repo");
        Files.createDirectories(repoDir.resolve("src/main/java/demo"));
        Files.createDirectories(repoDir.resolve("src/test/java/demo"));
        Files.writeString(repoDir.resolve("README.md"), "v1\n", StandardCharsets.UTF_8);
        Files.writeString(repoDir.resolve("src/main/java/demo/Calc.java"), """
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
        Files.writeString(repoDir.resolve("src/test/java/demo/CalcTest.java"), """
                package demo;
                public class CalcTest {
                    void testAdd() {
                        new Calc().add(1, 2);
                    }
                }
                """, StandardCharsets.UTF_8);

        assertEquals(0, ExternalProcess.run(List.of("git", "init"), repoDir, 10_000).exitCode(), "git init");
        assertEquals(0, ExternalProcess.run(List.of("git", "config", "user.email", "test@example.com"), repoDir, 10_000).exitCode(), "git email");
        assertEquals(0, ExternalProcess.run(List.of("git", "config", "user.name", "Test"), repoDir, 10_000).exitCode(), "git name");
        assertEquals(0, ExternalProcess.run(List.of("git", "add", "."), repoDir, 10_000).exitCode(), "git add");
        assertEquals(0, ExternalProcess.run(List.of("git", "commit", "-m", "init"), repoDir, 10_000).exitCode(), "git commit");

        Files.writeString(repoDir.resolve("README.md"), "v1\ndirty-before\n", StandardCharsets.UTF_8);
        Files.writeString(repoDir.resolve("pre-untracked.txt"), "pre-untracked\n", StandardCharsets.UTF_8);

        GitClient git = new GitClient();
        ide.server.GitWorkspaceService gws = new ide.server.GitWorkspaceService(git);
        ide.RepoConfig repo = new ide.RepoConfig("demo", repoDir, "", "", "", "");

        var snap = gws.captureSnapshot(repo, "snap-1");
        assertTrue(snap.hasSnapshot(), "snapshot debe activarse");

        Files.writeString(repoDir.resolve("README.md"), "v1\ndirty-before\nagent-edit\n", StandardCharsets.UTF_8);
        Files.writeString(repoDir.resolve("pre-untracked.txt"), "modified-untracked\n", StandardCharsets.UTF_8);
        Files.createDirectories(repoDir.resolve("sub"));
        Files.writeString(repoDir.resolve("sub/brand-new.txt"), "brand-new\n", StandardCharsets.UTF_8);

        var status = gws.status(repo);
        assertTrue(status.gitRepo(), "es repo git");
        assertEquals(3, status.snapshot().changedCount(), "3 ficheros en delta de snapshot");
        assertTrue(status.files().stream().anyMatch(f -> f.path().equals("sub/brand-new.txt") && f.inSnapshotDelta()),
                "brand-new.txt debe estar en delta");

        String snapDiff = gws.diff(repo, "README.md", "snapshot").diff();
        assertTrue(snapDiff.contains("+agent-edit"), "diff snapshot debe incluir agent-edit");
        assertTrue(!snapDiff.contains("+dirty-before"), "diff snapshot no debe incluir dirty-before");
        String headDiff = gws.diff(repo, "README.md", "head").diff();
        assertTrue(headDiff.contains("+dirty-before"), "diff head debe incluir dirty-before");

        gws.accept(repo, "pre-untracked.txt");
        assertEquals(2, gws.status(repo).snapshot().changedCount(), "tras aceptar 1 quedan 2");
        gws.discard(repo, "");
        assertEquals("v1\ndirty-before\n", Files.readString(repoDir.resolve("README.md"), StandardCharsets.UTF_8),
                "discard debe restaurar estado dirty pre-snapshot");
        assertTrue(!Files.exists(repoDir.resolve("sub/brand-new.txt")), "discard debe borrar fichero nuevo untracked");
        assertTrue(!Files.exists(repoDir.resolve("sub")), "discard debe podar carpeta vacia");
        assertEquals("modified-untracked\n", Files.readString(repoDir.resolve("pre-untracked.txt"), StandardCharsets.UTF_8),
                "fichero aceptado no debe revertirse");

        Path home = workDir.resolve("nav-home");
        AppConfig cfg = AppConfig.load(home);
        ide.server.NavService nav = new ide.server.NavService(cfg);
        var n1 = nav.mapaNeighborhood(repo, "Calc.helper", "", 0);
        assertTrue(n1.found(), "Calc.helper encontrado");
        assertTrue(n1.callers().stream().anyMatch(m -> m.label().contains("Calc.add")), "caller Calc.add");
        assertTrue(n1.tests().stream().anyMatch(t -> t.name().equals("CalcTest")), "test afectado CalcTest");

        var nByFile = nav.mapaNeighborhood(repo, "", "src/main/java/demo/Calc.java", 3);
        assertTrue(nByFile.found(), "neighborhood por fichero y linea");
        var pathRes = nav.mapaPath(repo, "Calc.add", "Calc.helper");
        assertTrue(pathRes.found() && pathRes.steps().size() >= 2, "camino Calc.add -> Calc.helper");

        Files.writeString(repoDir.resolve("src/main/java/demo/Calc.java"), """
                package demo;
                public class Calc {
                    public int add(int a, int b) {
                        return helper(a + b);
                    }
                    public int extra() {
                        return helper(1);
                    }
                    private int helper(int x) {
                        return x * 2;
                    }
                }
                """, StandardCharsets.UTF_8);
        var n2 = nav.mapaNeighborhood(repo, "Calc.helper", "", 0);
        assertTrue(n2.callers().stream().anyMatch(m -> m.label().contains("Calc.extra")),
                "cache de grafo debe invalidarse al modificar Calc.java");

        ide.server.RepoFileService rfs = new ide.server.RepoFileService();
        Files.writeString(repoDir.resolve("temp.txt"), "hola\n", StandardCharsets.UTF_8);
        assertTrue(rfs.deleteFile(repoDir, "temp.txt"), "deleteFile borra temp.txt");
        assertTrue(!Files.exists(repoDir.resolve("temp.txt")), "temp.txt no debe existir");
        assertThrows(() -> rfs.deleteFile(repoDir, ".git/HEAD"), "deleteFile debe bloquear .git");
        assertThrows(() -> rfs.deleteFile(repoDir, "src"), "deleteFile debe rechazar directorios");

        ide.server.AgentSessionManager asm = new ide.server.AgentSessionManager(
                cfg, new ide.HandoffStore(cfg), new ide.ChatStore(cfg), git, new ide.AgentRunner(cfg), gws);
        var gDoc = asm.saveDoc(repo, "global", "Regla global\n");
        assertEquals("global", gDoc.kind(), "saveDoc global");
        var rDoc = asm.saveDoc(repo, "repo", "Regla repo\n");
        assertEquals("repo", rDoc.kind(), "saveDoc repo");
        var tDoc = asm.saveDoc(repo, "tasks", "build.cmd=echo ok\n");
        assertEquals("tasks", tDoc.kind(), "saveDoc tasks");
        assertThrows(() -> asm.saveDoc(repo, "tasks", "bad.unknown=1\n"), "tasks invalido debe fallar");
        String validHandoff = ide.HandoffTemplate.initialContent("demo", java.time.LocalDate.now());
        var hDoc = asm.saveDoc(repo, "handoff", validHandoff);
        assertEquals("handoff", hDoc.kind(), "saveDoc handoff valido");
        assertThrows(() -> asm.saveDoc(repo, "handoff", "## Solo una seccion\n"), "handoff invalido debe fallar");
    }

    private static void assertThrows(ThrowingRunnable fn, String msg) {
        try {
            fn.run();
        } catch (Exception expected) {
            return;
        }
        throw new AssertionError("Se esperaba excepcion: " + msg);
    }

    private static void checkSecretRedactor51() {
        // P1: cada caso positivo sale tapado con su etiqueta [REDACTED_<TIPO>]
        List<String[]> positives = List.of(
                new String[]{"ghp_A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8", "REDACTED_GITHUB"},
                new String[]{"gho_A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8", "REDACTED_GITHUB"},
                new String[]{"ghu_A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8", "REDACTED_GITHUB"},
                new String[]{"ghs_A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8", "REDACTED_GITHUB"},
                new String[]{"ghr_A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8", "REDACTED_GITHUB"},
                new String[]{"github_pat_11ABCDEFG0123456789_abcdefghijklmnopqrstuvwxyzAB", "REDACTED_GITHUB_PAT"},
                new String[]{"sk-proj-AbCdEfGhIjKlMnOpQrStUvWxYz012345", "REDACTED_SK"},
                new String[]{"AIzaSyA1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q", "REDACTED_GOOGLE"},
                new String[]{"gsk_Ab12Cd34Ef56Gh78Ij90Kl12Mn34Op56", "REDACTED_GROQ"},
                new String[]{"xai-Zy98Xw76Vu54Ts32Rq10Po98Nm76Lk54", "REDACTED_XAI"},
                new String[]{"curl -H 'X: Bearer abc.DEF-123_456~xyz'", "REDACTED_BEARER"},
                new String[]{"header Basic dXNlcjpwYXNzd29yZA== end", "REDACTED_BASIC"},
                new String[]{"postgres://app:s3cr3t-pg-99@db.local:5432/app", "REDACTED_URL"},
                new String[]{"api_key=secreto_muy_largo_1234", "REDACTED_API_KEY"},
                new String[]{"\"client_secret\": \"mi_secreto_cliente_99\"", "REDACTED_CLIENT_SECRET"},
                new String[]{"access_key: \"clave_acceso_123456\"", "REDACTED_ACCESS_KEY"},
                new String[]{"token: valor_secreto_123456", "REDACTED_TOKEN"},
                new String[]{"api-key=abcdef12345678", "REDACTED_API_KEY"},
                new String[]{"secret=\"mi_super_secreto_12\"", "REDACTED_SECRET"},
                // C4: Authorization Bearer y Proxy-Authorization Basic
                new String[]{"Authorization: Bearer abcdefghijklmnop.qrstuvwx", "REDACTED_BEARER"},
                new String[]{"Proxy-Authorization: Basic dXNlcjpwYXNzd29yZDEyMw==", "REDACTED_BASIC"},
                // C5: camelCase
                new String[]{"\"accessToken\": \"abcdefghijklmnop1234\",", "REDACTED_TOKEN"},
                new String[]{"refreshToken=abcdefghijklmnop1234", "REDACTED_TOKEN"},
                new String[]{"String authToken = \"abcdefghijklmnop1234\";", "REDACTED_TOKEN"},
                new String[]{"app.jwtSecret=AbCdEf123456789012", "REDACTED_SECRET"},
                new String[]{"clientSecret: AbCdEf123456789012", "REDACTED_CLIENT_SECRET"},
                new String[]{"npm_config__authToken=npm_AbCdEfGhIjKlMnOpQrStUvWxYz0123456789", "REDACTED_TOKEN"},
                new String[]{"myApiKey=\"AbCdEf123456789012\"", "REDACTED_API_KEY"},
                new String[]{"userAccessKey=AbCdEf123456789012", "REDACTED_ACCESS_KEY"},
                // C6: ${NOMBRE:secreto>=12}
                new String[]{"jwt.secret=${JWT_SECRET:super_secret_default_1234}", "REDACTED_SECRET"},
                new String[]{"password: ${DB_PASSWORD:super_secret_default_1234}", "REDACTED_PASSWORD"},
                new String[]{"password=\"${DB_PASSWORD:super_secret_default_1234}\"", "REDACTED_PASSWORD"}
        );
        for (String[] p : positives) {
            var res = ide.SecretRedactor.redact("antes " + p[0] + " despues");
            assertTrue(res.totalRedactions() >= 1, "P1 debe redactar: " + p[0]);
            assertTrue(res.text().contains("[" + p[1] + "]"),
                    "P1 debe contener [" + p[1] + "] para " + p[0] + " -> " + res.text());
            // P2: idempotencia
            var twice = ide.SecretRedactor.redact(res.text());
            assertEquals(res.text(), twice.text(), "P2 idempotencia texto para: " + p[0]);
            assertEquals(0, twice.totalRedactions(), "P2 idempotencia count=0 para: " + p[0]);
        }

        // C4: no se come el espacio tras Bearer / Basic
        assertEquals("Authorization: Bearer [REDACTED_BEARER]",
                ide.SecretRedactor.redact("Authorization: Bearer abcdefghijklmnop.qrstuvwx").text(),
                "C4 Bearer conserva espacio");
        assertEquals("Proxy-Authorization: Basic [REDACTED_BASIC]",
                ide.SecretRedactor.redact("Proxy-Authorization: Basic dXNlcjpwYXNzd29yZDEyMw==").text(),
                "C4 Basic conserva espacio");

        // C6: no debe dejar '}' suelta en ${NOMBRE:secreto>=12}
        assertEquals("jwt.secret=[REDACTED_SECRET]",
                ide.SecretRedactor.redact("jwt.secret=${JWT_SECRET:super_secret_default_1234}").text(),
                "C6 jwt.secret sin } suelta");
        assertEquals("password: [REDACTED_PASSWORD]",
                ide.SecretRedactor.redact("password: ${DB_PASSWORD:super_secret_default_1234}").text(),
                "C6 password: sin } suelta");
        assertEquals("password=\"[REDACTED_PASSWORD]\"",
                ide.SecretRedactor.redact("password=\"${DB_PASSWORD:super_secret_default_1234}\"").text(),
                "C6 password=\"...\" sin } suelta");

        // P1 URL conserva usuario y host
        var urlRes = ide.SecretRedactor.redact("DATABASE_URL=postgres://app:s3cr3t-pg@db/x");
        assertEquals("DATABASE_URL=postgres://app:[REDACTED_URL]@db/x", urlRes.text(), "P1 URL solo tapa clave");

        // P3: al menos 20 lineas reales de Java y Maven sin cambios
        List<String> cleanLines = List.of(
                "String token = tokenizer.nextToken();",
                "if (secret == null) {",
                "Token token = new Token(type, value);",
                "private final String apiKey;",
                "-Dtest=TokenTest",
                "jdbc:postgresql://host:5432/db",
                "commit 0123456789abcdef0123456789abcdef01234567",
                "id=550e8400-e29b-41d4-a716-446655440000",
                "Basic authentication is disabled in tests",
                "max_tokens=100",
                "this.token = token;",
                "public String getSecretName() { return name; }",
                "mvn -q -o test -Dtest=SecretRedactorTest",
                "import java.security.KeyStore;",
                "logger.info(\"Token refreshed for user {}\", userId);",
                "String bearer = \"Bearer \";",
                "api_key: Optional[str] = None",
                "password = getPassword()",
                "secret = resolveValue(ctx)",
                "https://github.com/org/repo/pull/123",
                // C5 negativo
                "String accessToken = tokenService.refreshAccessToken(refreshToken);",
                // C6 negativos (${NOMBRE}, ${NOMBRE:}, ${NOMBRE:dev})
                "password: ${DB_PASSWORD}",
                "spring.datasource.password=${SPRING_DATASOURCE_PASSWORD}",
                "jwt.secret=${JWT_SECRET}",
                "client-secret: ${OAUTH_CLIENT_SECRET_VALUE}",
                "secret: ${JWT_SECRET:}",
                "app.security.token=${APP_SECURITY_TOKEN_FROM_VAULT}",
                "api.key=${API_KEY}",
                "secret: ${JWT_SECRET:dev}",
                "\"secret\": \"${JWT_SECRET}\""
        );
        assertTrue(cleanLines.size() >= 20, "P3 minimo 20 lineas limpias");
        for (String clean : cleanLines) {
            var r = ide.SecretRedactor.redact(clean);
            assertEquals(0, r.totalRedactions(), "P3 no debe redactar linea limpia: " + clean + " -> " + r.text());
            assertEquals(clean, r.text(), "P3 texto intacto: " + clean);
        }

        // P4: no se come comillas, acento grave, & ni )
        assertEquals("{\"api_key\":\"[REDACTED_API_KEY]\"}",
                ide.SecretRedactor.redact("{\"api_key\":\"mi_clave_secreta_123\"}").text(), "P4 comillas JSON");
        assertEquals("`ghp_x` `Bearer [REDACTED_BEARER]`",
                ide.SecretRedactor.redact("`ghp_x` `Bearer abcDEF123456`").text(), "P4 backtick");
        assertEquals("url=https://u:[REDACTED_URL]@h/x&ok=1",
                ide.SecretRedactor.redact("url=https://u:clave_secreta@h/x&ok=1").text(), "P4 & en query");
        assertEquals("connect(postgres://u:[REDACTED_URL]@h/x)",
                ide.SecretRedactor.redact("connect(postgres://u:clave_secreta@h/x)").text(), "P4 parentesis cierre");
        assertEquals("call(token=[REDACTED_TOKEN])",
                ide.SecretRedactor.redact("call(token=secreto_largo_1234)").text(), "P4 parentesis en asignacion");
        assertEquals("password='[REDACTED_PASSWORD]'",
                ide.SecretRedactor.redact("password='mi_clave_123'").text(), "P4 comilla simple");

        // P5: 200.000 caracteres sin secretos en < 500 ms (incluyendo C3)
        List<String> bigLines = List.of(
                ("x=1 token=short sk-short https://host/path ").repeat(5000),
                "ver https://example.org/x y el volcado " + "0123456789abcdef".repeat(12_500) + " fin",
                "a.b-c_".repeat(33_333) + "token",
                "http://" + "a".repeat(100_000) + ":" + "b".repeat(100_000),
                "token.".repeat(33_333) + "= x"
        );
        for (int i = 0; i < bigLines.size(); i++) {
            String line = bigLines.get(i);
            assertTrue(line.length() >= 199_000, "P5/C3 longitud >= 199.000 caso " + i);
            long t0 = System.nanoTime();
            var bigRes = ide.SecretRedactor.redact(line);
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
            if (i != 3) {
                assertEquals(0, bigRes.totalRedactions(), "P5/C3 sin secretos caso " + i);
            }
            assertTrue(elapsedMs < 500L, "P5/C3 caso " + i + " debe tardar < 500 ms, tardo " + elapsedMs + " ms");
        }

        // P6: casos clasicos siguen pasando
        var classic = ide.SecretRedactor.redact(
                "Authorization: Bearer abc123456789\npassword=MyPass123\nAKIAIOSFODNN7EXAMPLE\n192.168.1.10");
        assertEquals(4, classic.totalRedactions(), "P6 casos clasicos");

        // C8: FotoStore genera fotoId en UTC
        checkFotoStoreUtc51();
    }

    private static void checkFotoStoreUtc51() {
        Path tmp = null;
        try {
            tmp = Files.createTempDirectory("foto-utc-51-");
            Path home = tmp.resolve("home");
            Path repo = tmp.resolve("repo");
            Files.createDirectories(repo);
            Files.writeString(repo.resolve("a.txt"), "hola\n", StandardCharsets.UTF_8);
            assertEquals(0, ExternalProcess.run(List.of("git", "init"), repo, 10_000).exitCode(), "git init");
            assertEquals(0, ExternalProcess.run(List.of("git", "config", "user.email", "u@local"), repo, 10_000).exitCode(), "git email");
            assertEquals(0, ExternalProcess.run(List.of("git", "config", "user.name", "User"), repo, 10_000).exitCode(), "git name");
            assertEquals(0, ExternalProcess.run(List.of("git", "add", "."), repo, 10_000).exitCode(), "git add");
            assertEquals(0, ExternalProcess.run(List.of("git", "commit", "-m", "init"), repo, 10_000).exitCode(), "git commit");

            AppConfig cfg = AppConfig.load(home);
            ide.FotoStore store = new ide.FotoStore(cfg);
            Instant before = Instant.now();
            var outcome = store.capture(new ide.RepoConfig("demo", repo, "", "", "", ""), "run-utc");
            assertTrue(outcome.captured(), "C8 foto debe capturarse");
            String tsPart = outcome.fotoId().substring(0, 15);
            Instant parsed = LocalDateTime.parse(tsPart, DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                    .toInstant(ZoneOffset.UTC);
            long diffSec = Math.abs(Duration.between(before, parsed).toSeconds());
            assertTrue(diffSec <= 5L, "C8 fotoId debe estar en UTC (<= 5s de Instant.now()), diff=" + diffSec
                    + "s fotoId=" + outcome.fotoId());
        } catch (Exception e) {
            throw new AssertionError("C8 fallo: " + e.getMessage(), e);
        } finally {
            if (tmp != null) {
                try (var walk = Files.walk(tmp)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                    });
                } catch (Exception ignored) {}
            }
        }
    }

    private static void checkCorrecciones52(Path workspace) throws Exception {
        // K2: solo BuildVerdictClassifier tiene COMPILATION ERROR
        String veredictoSrc = Files.readString(workspace.resolve("src/ide/VeredictoService.java"), StandardCharsets.UTF_8);
        String oracleSrc = Files.readString(workspace.resolve("src/ide/bench/OracleOutcome.java"), StandardCharsets.UTF_8);
        String classifierSrc = Files.readString(workspace.resolve("src/ide/BuildVerdictClassifier.java"), StandardCharsets.UTF_8);
        assertTrue(!veredictoSrc.contains("COMPILATION ERROR"),
                "K2 VeredictoService.java no debe contener COMPILATION ERROR");
        assertTrue(!oracleSrc.contains("COMPILATION ERROR"),
                "K2 OracleOutcome.java no debe contener COMPILATION ERROR");
        assertTrue(classifierSrc.contains("COMPILATION ERROR"),
                "K2 BuildVerdictClassifier.java debe contener COMPILATION ERROR");

        // K4: GitClient no tiene los 3 metodos sin uso, pero conserva los *OrError
        Set<String> gitMethods = new java.util.HashSet<>();
        for (var m : GitClient.class.getDeclaredMethods()) {
            gitMethods.add(m.getName());
        }
        assertTrue(!gitMethods.contains("restorePathFromRef"), "K4 restorePathFromRef eliminado");
        assertTrue(!gitMethods.contains("updateIndexCacheInfo"), "K4 updateIndexCacheInfo eliminado");
        assertTrue(!gitMethods.contains("removeFromIndex"), "K4 removeFromIndex eliminado");
        assertTrue(gitMethods.contains("restorePathFromRefOrError"), "K4 restorePathFromRefOrError conservado");
        assertTrue(gitMethods.contains("updateIndexCacheInfoOrError"), "K4 updateIndexCacheInfoOrError conservado");
        assertTrue(gitMethods.contains("removeFromIndexOrError"), "K4 removeFromIndexOrError conservado");

        // K1: BuildVerdictClassifier
        var emptySummary = ide.SurefireReportReader.Summary.EMPTY;
        assertEquals(ide.BuildVerdictClassifier.Kind.TIEMPO,
                ide.BuildVerdictClassifier.classify(true, 1, "", "", emptySummary).kind(), "K1 TIEMPO");

        var noCompila = ide.BuildVerdictClassifier.classify(
                false, 1, "[ERROR] /w/src/Foo.java:[12,5] cannot find symbol", "", emptySummary);
        assertEquals(ide.BuildVerdictClassifier.Kind.NO_COMPILA, noCompila.kind(), "K1 NO_COMPILA");
        assertEquals("Foo.java:[12,5] cannot find symbol", noCompila.detail(), "K1 NO_COMPILA detail");

        var rojo = ide.BuildVerdictClassifier.classify(
                false, 1, "", "", new ide.SurefireReportReader.Summary(1, 1, 0, 1, 0, List.of()));
        assertEquals(ide.BuildVerdictClassifier.Kind.ROJO, rojo.kind(), "K1 ROJO");

        var falloBuild = ide.BuildVerdictClassifier.classify(
                false, 1, "\u001B[31m[ERROR] Non-parseable POM pom.xml\u001B[0m\n", "", emptySummary);
        assertEquals(ide.BuildVerdictClassifier.Kind.FALLO_BUILD, falloBuild.kind(), "K1 FALLO_BUILD");
        assertEquals("[ERROR] Non-parseable POM pom.xml", falloBuild.detail(), "K1 FALLO_BUILD detail sin ANSI");

        assertEquals("[FATAL] Non-resolvable parent POM",
                ide.BuildVerdictClassifier.firstBuildError("[INFO] ok\n[ERROR]\n", "[FATAL] Non-resolvable parent POM\n"),
                "K1 firstBuildError fallback FATAL");
        assertEquals("stderr primera linea",
                ide.BuildVerdictClassifier.firstBuildError("stdout primera", "stderr primera linea\nsegunda"),
                "K1 firstBuildError fallback stderr");
        assertEquals("stdout primera linea",
                ide.BuildVerdictClassifier.firstBuildError("stdout primera linea\nsegunda", ""),
                "K1 firstBuildError fallback stdout");
        assertEquals("", ide.BuildVerdictClassifier.firstBuildError("", ""), "K1 firstBuildError vacio");

        String longErr = ide.BuildVerdictClassifier.firstBuildError("[ERROR] " + "x".repeat(200), "");
        assertEquals(160, longErr.length(), "K1 firstBuildError truncado a 160");
        assertTrue(longErr.endsWith("..."), "K1 firstBuildError termina en ...");

        assertEquals(ide.BuildVerdictClassifier.Kind.SIN_TESTS,
                ide.BuildVerdictClassifier.classify(false, 0, "", "", emptySummary).kind(), "K1 SIN_TESTS");
        assertEquals(ide.BuildVerdictClassifier.Kind.VERDE,
                ide.BuildVerdictClassifier.classify(false, 0, "", "",
                        new ide.SurefireReportReader.Summary(2, 2, 0, 0, 0, List.of())).kind(), "K1 VERDE");

        // K1: OracleOutcome.FALLO_BUILD
        OracleOutcome out = OracleOutcome.of(
                new ExternalProcess.Result(1, "[ERROR] Non-parseable POM pom.xml", "", 10L, false, false, false, 0L, 0L),
                emptySummary);
        assertEquals(OracleOutcome.FALLO_BUILD, out, "K1 OracleOutcome.FALLO_BUILD");

        // Entrega 52 ventana: firstBuildError prioriza [FATAL] sobre [ERROR] y elimina prefijo repetido
        assertEquals("[FATAL] Non-resolvable parent POM",
                ide.BuildVerdictClassifier.firstBuildError(
                        "[ERROR] Failed to execute goal\n[FATAL] Non-resolvable parent POM\n", ""),
                "firstBuildError prioriza [FATAL] sobre [ERROR]");
        assertEquals("[ERROR] Failed to resolve artifact",
                ide.BuildVerdictClassifier.firstBuildError("[ERROR] [ERROR] Failed to resolve artifact\n", ""),
                "firstBuildError elimina [ERROR] repetido");
        assertEquals("[FATAL] Malformed POM",
                ide.BuildVerdictClassifier.firstBuildError("[FATAL] [FATAL] Malformed POM\n", ""),
                "firstBuildError elimina [FATAL] repetido");
    }

    private static void checkVentanaW(Path workspace) throws Exception {
        // W1: informe real de jsoup -> linea 5
        Path realFixture = workspace.resolve("tests/fixtures/surefire/TEST-org.jsoup.nodes.ReproFallaTest.xml");
        ide.SurefireReportReader.Summary realSum = ide.SurefireReportReader.readFiles(List.of(realFixture));
        assertEquals(1, realSum.failures(), "W1 fixture jsoup 1 fallo");
        assertEquals(1, realSum.failureDetails().size(), "W1 fixture jsoup 1 detalle");
        ide.SurefireReportReader.FailureDetail realDetail = realSum.failureDetails().get(0);
        assertEquals(5, realDetail.line(), "W1 fixture jsoup debe extraer linea 5");
        assertTrue(!realDetail.message().contains(":5"), "W1 fixture jsoup el mensaje no contiene la linea");

        Path tmp = Files.createTempDirectory("unit-ventana-w-");
        try {
            // W1: variantes de traza (sin marco, sin traza, prefijo clase similar, modulo/loader, clase interna, lambda)
            Path xmlVariants = tmp.resolve("TEST-VariantsTest.xml");
            Files.writeString(xmlVariants, """
                    <testsuite name="VariantsTest" tests="6" failures="6" errors="0" skipped="0">
                      <testcase classname="com.acme.AlphaTest" name="noFrame">
                        <failure message="boom">java.lang.AssertionError: boom
                    \tat com.other.Helper.check(Helper.java:88)</failure>
                      </testcase>
                      <testcase classname="com.acme.AlphaTest" name="noTrace">
                        <failure message="solo mensaje"/>
                      </testcase>
                      <testcase classname="com.acme.AlphaTest" name="similarPrefix">
                        <failure message="boom">java.lang.AssertionError: boom
                    \tat com.acme.AlphaTestHelper.help(AlphaTestHelper.java:99)
                    \tat com.acme.AlphaTest.similarPrefix(AlphaTest.java:42)</failure>
                      </testcase>
                      <testcase classname="com.acme.AlphaTest" name="modulePrefix">
                        <error message="err">java.lang.IllegalStateException: err
                    \tat app//com.acme.AlphaTest.modulePrefix(AlphaTest.java:17)</error>
                      </testcase>
                      <testcase classname="com.acme.DupServiceTest$Nested" name="nested">
                        <failure message="n">java.lang.AssertionError: n
                    \tat com.acme.DupServiceTest$Nested.nested(DupServiceTest.java:29)</failure>
                      </testcase>
                      <testcase classname="com.acme.AlphaTest" name="lambdaCase">
                        <failure message="lam">java.lang.AssertionError: lam
                    \tat com.acme.AlphaTest.lambda$falla$0(AlphaTest.java:63)</failure>
                      </testcase>
                    </testsuite>
                    """, StandardCharsets.UTF_8);
            ide.SurefireReportReader.Summary varSum = ide.SurefireReportReader.readFiles(List.of(xmlVariants));
            assertEquals(6, varSum.failureDetails().size(), "W1 6 variantes");
            assertEquals(1, varSum.failureDetails().get(0).line(), "W1 sin marco -> 1");
            assertEquals(1, varSum.failureDetails().get(1).line(), "W1 sin traza -> 1");
            assertEquals(42, varSum.failureDetails().get(2).line(), "W1 no confunde AlphaTestHelper -> 42");
            assertEquals(17, varSum.failureDetails().get(3).line(), "W1 prefijo app// -> 17");
            assertEquals(29, varSum.failureDetails().get(4).line(), "W1 clase interna -> 29");
            assertEquals(63, varSum.failureDetails().get(5).line(), "W1 lambda -> 63");

            // W3: XML cortado lanza UnreadableReportException con el nombre del informe
            Path brokenXml = tmp.resolve("TEST-BrokenTest.xml");
            Files.writeString(brokenXml, "<testsuite><testcase", StandardCharsets.UTF_8);
            boolean threw = false;
            try {
                ide.SurefireReportReader.readFiles(List.of(brokenXml));
            } catch (ide.SurefireReportReader.UnreadableReportException ex) {
                threw = true;
                assertEquals("TEST-BrokenTest.xml", ex.reportName(), "W3 reportName");
            }
            assertTrue(threw, "W3 debe lanzar UnreadableReportException");
        } finally {
            try (var walk = Files.walk(tmp)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }

        // W5: BuildVerdictClassifier relativiza ruta dentro de repoRoot y preserva @ line 3, column 10 al truncar
        Path repoRoot = Path.of("/abs/repo");
        String longMavenPom = "[FATAL] Non-parseable POM /abs/repo/pom.xml: end tag name </project> must match the start tag name <broken> from line 2 (position: TEXT seen ...<broken>...)  @ line 3, column 10\n";
        String detail = ide.BuildVerdictClassifier.firstBuildError(longMavenPom, "", repoRoot);
        assertTrue(detail.startsWith("[FATAL] Non-parseable POM pom.xml:"), "W5 debe relativizar pom.xml: " + detail);
        assertTrue(detail.endsWith("@ line 3, column 10"), "W5 debe conservar @ line 3, column 10: " + detail);
        assertTrue(detail.length() <= 160, "W5 longitud <= 160: " + detail.length());
        assertTrue(!detail.contains("/abs/repo/"), "W5 no debe contener ruta absoluta: " + detail);

        String outsidePom = "[FATAL] Non-parseable POM /otro/repo/pom.xml: bad @ line 3, column 10\n";
        String outsideDetail = ide.BuildVerdictClassifier.firstBuildError(outsidePom, "", repoRoot);
        assertTrue(outsideDetail.contains("/otro/repo/pom.xml"), "W5 no altera rutas fuera de repoRoot: " + outsideDetail);

        String winPom = "[FATAL] Non-parseable POM C:\\repo\\sub\\pom.xml: bad @ line 3, column 10\n";
        String winDetail = ide.BuildVerdictClassifier.firstBuildError(winPom, "", Path.of("C:\\repo"));
        assertTrue(winDetail.contains("Non-parseable POM sub/pom.xml:"), "W5 relativiza ruta Windows: " + winDetail);
    }
}
