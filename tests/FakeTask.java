import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

public final class FakeTask {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.err.println("Uso: FakeTask <print|sleep|fail|listen|spawn_sleep|filter> ...");
            System.exit(1);
        }
        switch (args[0]) {
            case "print" -> handlePrint(args);
            case "sleep" -> handleSleep(args);
            case "fail" -> handleFail(args);
            case "listen" -> handleListen(args);
            case "spawn_sleep" -> handleSpawnSleep(args);
            case "filter" -> handleFilter(args);
            case "flood" -> handleFlood(args);
            case "surefire" -> handleSurefire(args);
            default -> {
                System.err.println("Subcomando FakeTask desconocido: " + args[0]);
                System.exit(2);
            }
        }
    }

    private static void handlePrint(String[] args) throws IOException {
        List<String> envKeys = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        List<String> errLines = new ArrayList<>();
        String markerFile = null;

        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--env" -> {
                    if (i + 1 < args.length) {
                        envKeys.add(args[++i]);
                    }
                }
                case "--line" -> {
                    if (i + 1 < args.length) {
                        lines.add(args[++i]);
                    }
                }
                case "--err" -> {
                    if (i + 1 < args.length) {
                        errLines.add(args[++i]);
                    }
                }
                case "--marker-file" -> {
                    if (i + 1 < args.length) {
                        markerFile = args[++i];
                    }
                }
                default -> {
                }
            }
        }

        if (markerFile != null && !markerFile.isBlank()) {
            writeAtomic(Path.of(markerFile), "RAN\n");
        }
        System.out.println("ARGS:" + String.join("|", args));
        System.out.println("JAVA_HOME:" + nullToEmpty(System.getenv("JAVA_HOME")));
        System.out.println("PATH:" + nullToEmpty(System.getenv("PATH")));
        System.out.println("CWD:" + System.getProperty("user.dir"));
        for (String key : envKeys) {
            System.out.println("ENV:" + key + "=" + nullToEmpty(System.getenv(key)));
        }
        for (String line : lines) {
            System.out.println(line);
        }
        for (String err : errLines) {
            System.err.println(err);
        }
        System.out.flush();
        System.err.flush();
    }

    private static void handleSleep(String[] args) throws Exception {
        long ms = args.length > 1 ? Long.parseLong(args[1]) : 1000L;
        String startFile = null;
        String endFile = null;
        String logFile = null;
        String readyFile = null;
        String id = "sleep";

        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--start-file" -> startFile = nextArg(args, ++i);
                case "--end-file" -> endFile = nextArg(args, ++i);
                case "--log-file" -> logFile = nextArg(args, ++i);
                case "--ready-file" -> readyFile = nextArg(args, ++i);
                case "--id" -> id = nextArg(args, ++i);
                case "--tag" -> ++i;
                default -> {
                }
            }
        }

        long startMs = System.currentTimeMillis();
        if (logFile != null && !logFile.isBlank()) {
            appendLine(Path.of(logFile), "START " + id + " " + startMs + "\n");
        }
        if (startFile != null && !startFile.isBlank()) {
            writeAtomic(Path.of(startFile), Long.toString(startMs));
        }
        if (readyFile != null && !readyFile.isBlank()) {
            writeAtomic(Path.of(readyFile), Long.toString(ProcessHandle.current().pid()));
        }
        System.out.println("SLEEP_START " + id);
        System.out.flush();

        Thread.sleep(ms);

        long endMs = System.currentTimeMillis();
        if (logFile != null && !logFile.isBlank()) {
            appendLine(Path.of(logFile), "END " + id + " " + endMs + "\n");
        }
        if (endFile != null && !endFile.isBlank()) {
            writeAtomic(Path.of(endFile), Long.toString(endMs));
        }
        System.out.println("SLEEP_END " + id);
        System.out.flush();
    }

    private static void handleFail(String[] args) throws IOException {
        int code = args.length > 1 ? Integer.parseInt(args[1]) : 1;
        String msg = "FakeTask failed with code " + code;
        String markerFile = null;
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--msg" -> msg = nextArg(args, ++i);
                case "--marker-file" -> markerFile = nextArg(args, ++i);
                default -> {
                }
            }
        }
        if (markerFile != null && !markerFile.isBlank()) {
            writeAtomic(Path.of(markerFile), "FAIL " + code + "\n");
        }
        System.err.println(msg);
        System.err.flush();
        System.exit(code);
    }

    private static void handleListen(String[] args) throws Exception {
        int port = Integer.parseInt(args[1]);
        long ms = 30_000L;
        String readyFile = null;
        String pidFile = null;

        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--ms" -> ms = Long.parseLong(nextArg(args, ++i));
                case "--ready-file" -> readyFile = nextArg(args, ++i);
                case "--pid-file" -> pidFile = nextArg(args, ++i);
                default -> {
                }
            }
        }

        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress(port));

            String pidText = Long.toString(ProcessHandle.current().pid());
            if (pidFile != null && !pidFile.isBlank()) {
                writeAtomic(Path.of(pidFile), pidText);
            }
            if (readyFile != null && !readyFile.isBlank()) {
                writeAtomic(Path.of(readyFile), pidText + ":" + port);
            }
            System.out.println("LISTENING:" + port);
            System.out.flush();

            Thread.sleep(ms);
        }
    }

    private static void handleSpawnSleep(String[] args) throws Exception {
        long ms = args.length > 1 ? Long.parseLong(args[1]) : 30_000L;
        String childPidFile = null;
        String readyFile = null;
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--child-pid-file" -> childPidFile = nextArg(args, ++i);
                case "--ready-file" -> readyFile = nextArg(args, ++i);
                default -> {
                }
            }
        }

        List<String> childCmd = buildSelfCommand("sleep", Long.toString(ms));
        Process child = new ProcessBuilder(childCmd)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        if (childPidFile != null && !childPidFile.isBlank()) {
            writeAtomic(Path.of(childPidFile), Long.toString(child.pid()));
        }
        if (readyFile != null && !readyFile.isBlank()) {
            writeAtomic(Path.of(readyFile), Long.toString(ProcessHandle.current().pid()));
        }
        System.out.println("SPAWNED_CHILD=" + child.pid());
        System.out.flush();
        Thread.sleep(ms);
    }

    private static void handleFilter(String[] args) throws IOException {
        String prefix = args.length > 1 ? args[1] : "[FILTER]";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.contains("NOISE")) {
                    continue;
                }
                System.out.println(prefix + " " + line);
                System.out.flush();
            }
        }
    }

    private static void handleFlood(String[] args) {
        int outKb = args.length > 1 ? Integer.parseInt(args[1]) : 200;
        int errKb = args.length > 2 ? Integer.parseInt(args[2]) : 200;
        String chunk = "X".repeat(1023) + "\n";
        for (int i = 0; i < errKb; i++) {
            System.err.print(chunk);
        }
        System.err.flush();
        for (int i = 0; i < outKb; i++) {
            System.out.print(chunk);
        }
        System.out.flush();
    }

    private static void handleSurefire(String[] args) throws Exception {
        String specPath = null;
        String argsOut = null;
        List<String> extraArgs = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            if ("--spec".equals(args[i]) && i + 1 < args.length) {
                specPath = args[++i];
            } else if ("--args-out".equals(args[i]) && i + 1 < args.length) {
                argsOut = args[++i];
            } else {
                extraArgs.add(args[i]);
            }
        }
        java.util.Properties props = new java.util.Properties();
        if (specPath != null && !specPath.isBlank()) {
            try (var reader = Files.newBufferedReader(Path.of(specPath), StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        }
        if (argsOut == null || argsOut.isBlank()) {
            argsOut = props.getProperty("argsOut", "");
        }
        if (!argsOut.isBlank()) {
            writeAtomic(Path.of(argsOut), String.join("\n", extraArgs) + (extraArgs.isEmpty() ? "" : "\n"));
        }
        long sleepMs = Long.parseLong(props.getProperty("sleepMs", "0").trim());
        if (sleepMs > 0) {
            Thread.sleep(sleepMs);
        }
        int callNum = 0;
        String counterFile = props.getProperty("counterFile", "").trim();
        if (!counterFile.isBlank()) {
            Path cp = Path.of(counterFile);
            int prev = 0;
            if (Files.exists(cp)) {
                String raw = Files.readString(cp, StandardCharsets.UTF_8).trim();
                if (!raw.isEmpty()) {
                    prev = Integer.parseInt(raw);
                }
            }
            callNum = prev + 1;
            writeAtomic(cp, Integer.toString(callNum));
        }
        String callPrefix = callNum > 0 ? ("call." + callNum + ".") : "";
        String stdout = (callNum > 0 && props.containsKey(callPrefix + "stdout"))
                ? props.getProperty(callPrefix + "stdout", "")
                : props.getProperty("stdout", "");
        if (!stdout.isEmpty()) {
            System.out.print(stdout.endsWith("\n") ? stdout : stdout + "\n");
            System.out.flush();
        }
        String stderr = (callNum > 0 && props.containsKey(callPrefix + "stderr"))
                ? props.getProperty(callPrefix + "stderr", "")
                : props.getProperty("stderr", "");
        if (!stderr.isEmpty()) {
            System.err.print(stderr.endsWith("\n") ? stderr : stderr + "\n");
            System.err.flush();
        }
        floodStdout(Long.parseLong(props.getProperty(callPrefix + "floodBytes", props.getProperty("floodBytes", "0")).trim()));
        Path reportsDir = Path.of("target", "surefire-reports");
        java.util.Map<String, String> xmlEntries = new java.util.LinkedHashMap<>();
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith("xml.")) {
                xmlEntries.put(key.substring("xml.".length()), props.getProperty(key));
            }
        }
        if (callNum > 0) {
            String callXmlPrefix = callPrefix + "xml.";
            for (String key : props.stringPropertyNames()) {
                if (key.startsWith(callXmlPrefix)) {
                    xmlEntries.put(key.substring(callXmlPrefix.length()), props.getProperty(key));
                }
            }
        }
        long xmlSystemOutBytes = Long.parseLong(
                props.getProperty(callPrefix + "xmlSystemOutBytes", props.getProperty("xmlSystemOutBytes", "0")).trim());
        long xmlMessageBytes = Long.parseLong(
                props.getProperty(callPrefix + "xmlMessageBytes", props.getProperty("xmlMessageBytes", "0")).trim());
        for (var entry : xmlEntries.entrySet()) {
            Files.createDirectories(reportsDir);
            writeReport(reportsDir.resolve(entry.getKey()), inflateMessage(entry.getValue(), xmlMessageBytes), xmlSystemOutBytes);
        }
        // reportsDenied=true: el directorio de informes queda sin permisos (la prueba los devuelve al acabar)
        if (Boolean.parseBoolean(props.getProperty(callPrefix + "reportsDenied", props.getProperty("reportsDenied", "false")).trim())) {
            Files.setPosixFilePermissions(reportsDir, java.util.Set.of());
        }
        long sleepAfterMs = Long.parseLong(props.getProperty("sleepAfterMs", "0").trim());
        if (sleepAfterMs > 0) {
            Thread.sleep(sleepAfterMs);
        }
        String exitRaw = (callNum > 0 && props.containsKey(callPrefix + "exit"))
                ? props.getProperty(callPrefix + "exit", "0")
                : props.getProperty("exit", "0");
        int exitCode = Integer.parseInt(exitRaw.trim());
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    /** Con messageBytes > 0, el primer atributo message="..." del informe pasa a medir justo eso (una 'x' repetida). */
    private static String inflateMessage(String xml, long messageBytes) {
        int open = xml.indexOf("message=\"");
        if (messageBytes <= 0 || open < 0) {
            return xml;
        }
        open += "message=\"".length();
        return xml.substring(0, open) + "x".repeat((int) messageBytes) + xml.substring(xml.indexOf('"', open));
    }

    /** El informe tal cual; con systemOutBytes > 0, ademas un system-out de ese tamano dentro del ultimo testcase. */
    private static void writeReport(Path file, String xml, long systemOutBytes) throws IOException {
        if (systemOutBytes <= 0) {
            Files.writeString(file, xml, StandardCharsets.UTF_8);
            return;
        }
        int at = xml.lastIndexOf("</testcase>");
        if (at < 0) {
            at = xml.lastIndexOf("</testsuite>");
        }
        String line = "x".repeat(199) + "\n";
        try (var w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            w.write(xml, 0, at);
            w.write("<system-out><![CDATA[\n");
            for (long written = 0; written < systemOutBytes; written += line.length()) {
                w.write(line);
            }
            w.write("]]></system-out>");
            w.write(xml, at, xml.length() - at);
        }
    }

    /** Un test que escribe mucho por la salida: lineas de 200 'x' hasta sumar los bytes pedidos. */
    private static void floodStdout(long bytes) {
        byte[] line = ("x".repeat(199) + "\n").getBytes(StandardCharsets.UTF_8);
        for (long written = 0; written < bytes; written += line.length) {
            System.out.write(line, 0, line.length);
        }
        System.out.flush();
    }

    private static List<String> buildSelfCommand(String... subArgs) throws Exception {
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        Path codeLoc = Path.of(FakeTask.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (Files.isDirectory(codeLoc) && Files.isRegularFile(codeLoc.resolve("FakeTask.class"))) {
            cmd.add("-cp");
            cmd.add(codeLoc.toString());
            cmd.add("FakeTask");
        } else {
            String self = System.getenv("FAKE_TASK_SELF");
            if (self == null || self.isBlank()) {
                self = Path.of("tests", "FakeTask.java").toAbsolutePath().toString();
            }
            cmd.add(self);
        }
        cmd.addAll(List.of(subArgs));
        return cmd;
    }

    private static void writeAtomic(Path target, String content) throws IOException {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp." + ProcessHandle.current().pid());
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void appendLine(Path target, String line) throws IOException {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Files.writeString(target, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static String nextArg(String[] args, int idx) {
        return idx < args.length ? args[idx] : "";
    }

    private static String nullToEmpty(String v) {
        return v == null ? "" : v;
    }
}
