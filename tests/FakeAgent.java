import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

public final class FakeAgent {

    /** Las opciones que usan los perfiles de Copilot, tal como las lista `copilot --help`. */
    private static final String HELP_TEXT = String.join("\n",
            "Usage: fake-agent [options]",
            "  -s, --silent",
            "  --no-ask-user",
            "  --no-auto-update",
            "  --deny-tool [<tools>...]",
            "  --allow-tool [<tools>...]",
            "  --disable-builtin-mcps",
            "  --model <model>",
            "  --output-format <format>",
            "  --max-ai-credits <n>");

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && "--child-sleep".equals(args[0])) {
            long ms = Long.parseLong(args[1]);
            Thread.sleep(ms);
            return;
        }
        if (args.length == 1 && "--version".equals(args[0])) {
            String ver = System.getenv("FAKE_AGENT_VERSION");
            System.out.println((ver == null || ver.isBlank()) ? "fake-agent 1.0.0" : ver.trim());
            return;
        }

        if (args.length == 1 && "--help".equals(args[0])) {
            // Como `copilot --help`: no es una llamada al modelo, no cuenta ni se registra.
            System.out.println(HELP_TEXT);
            return;
        }

        String stdinPrompt = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        String argPrompt = extractPromptArg(args);
        String promptSource = classifyPromptSource(stdinPrompt, argPrompt);
        String prompt = argPrompt != null ? argPrompt : stdinPrompt;
        int callNum = nextCallNumber();
        String mode = resolveMode(callNum);
        appendLogIfConfigured(args, stdinPrompt, argPrompt, promptSource, prompt, callNum, mode);
        String markerFile = System.getenv("FAKE_AGENT_MARKER_FILE");
        if (markerFile != null && !markerFile.isBlank()) {
            Path mp = Path.of(markerFile.trim());
            if (mp.getParent() != null) {
                Files.createDirectories(mp.getParent());
            }
            Files.writeString(mp, mode + "\n", StandardCharsets.UTF_8);
        }

        preActions();
        switch (mode) {
            case "echo" -> handleEcho(args, prompt);
            case "dump_env" -> handleDumpEnv();
            case "reply" -> handleReply(callNum);
            case "revision" -> handleRevision(callNum);
            case "bench" -> {
                if (prompt.contains("<<<REVISION")) {
                    handleBenchRevision(args, callNum);
                } else {
                    handleBench(args, callNum);
                }
            }
            case "stream_chunks" -> handleStreamChunks();
            case "emit_bytes" -> handleEmitBytes();
            case "long_lines" -> handleLongLines();
            case "no_changes" -> System.out.println("SIN_CAMBIOS");
            case "touch_repo_file" -> handleTouchRepoFile();
            case "foto_51_mutate" -> handleFoto51Mutate();
            case "foto_51_mutate_and_add" -> handleFoto51MutateAndAdd();
            case "foto_51_commit" -> handleFoto51Commit();
            case "mutate_spec" -> handleMutateSpec();
            case "handoff_from_file" -> handleHandoffFromFile();
            case "sleep" -> {
                String customErr = System.getenv("FAKE_AGENT_STDERR");
                if (customErr != null && !customErr.isEmpty()) {
                    System.err.println(customErr);
                    System.err.flush();
                }
                Thread.sleep(parseLongEnv("FAKE_AGENT_SLEEP_MS", 30_000L));
            }
            case "spawn_sleep" -> handleSpawnSleep();
            case "valid_handoff" -> handleValidHandoff();
            case "broken_missing_section" -> handleBrokenMissingSection();
            case "broken_oversize" -> handleBrokenOversize();
            case "broken_no_markers" -> handleBrokenNoMarkers();
            case "broken_wrong_order" -> handleBrokenWrongOrder();
            case "fail" -> {
                String customOut = System.getenv("FAKE_AGENT_STDOUT");
                if (customOut != null) {
                    System.out.println(customOut);
                }
                String customErr = System.getenv("FAKE_AGENT_STDERR");
                if (customErr != null) {
                    System.err.println(customErr);
                } else {
                    System.err.println("FakeAgent simulated failure");
                }
                int code = (int) parseLongEnv("FAKE_AGENT_EXIT_CODE", 2L);
                System.exit(code);
            }
            default -> {
                System.err.println("Unknown FAKE_AGENT_MODE: " + mode);
                System.exit(3);
            }
        }
    }

    /**
     * PR4a: lo que un agente descontrolado hace al repo antes de contestar, en cualquier modo. FAKE_AGENT_PRE_GIT son
     * ordenes de git separadas por ";;" y con los argumentos separados por "|"; FAKE_AGENT_PRE_FILE son ficheros
     * (rutas relativas, separadas por ",") que crea con texto.
     */
    private static void preActions() throws Exception {
        String files = System.getenv("FAKE_AGENT_PRE_FILE");
        if (files != null && !files.isBlank()) {
            for (String rel : files.split(",")) {
                Path p = Path.of(rel.trim());
                if (p.getParent() != null) {
                    Files.createDirectories(p.getParent());
                }
                Files.writeString(p, "tocado por el agente\n", StandardCharsets.UTF_8);
            }
        }
        String gits = System.getenv("FAKE_AGENT_PRE_GIT");
        if (gits != null && !gits.isBlank()) {
            for (String one : gits.split(";;")) {
                List<String> cmd = new java.util.ArrayList<>();
                cmd.add("git");
                cmd.addAll(List.of(one.trim().split("\\|")));
                Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (proc.waitFor() != 0) {
                    System.err.println("FakeAgent git fallo: " + cmd + "\n" + out);
                    System.exit(4);
                }
            }
        }
    }

    private static int nextCallNumber() throws IOException {
        String counterPath = System.getenv("FAKE_AGENT_COUNTER_FILE");
        if (counterPath == null || counterPath.isBlank()) {
            return 1;
        }
        Path p = Path.of(counterPath);
        Files.createDirectories(p.getParent());
        int current = 0;
        if (Files.exists(p)) {
            String raw = Files.readString(p, StandardCharsets.UTF_8).trim();
            if (!raw.isEmpty()) {
                current = Integer.parseInt(raw);
            }
        }
        int next = current + 1;
        Files.writeString(p, Integer.toString(next), StandardCharsets.UTF_8);
        return next;
    }

    private static String resolveMode(int callNum) {
        String modesRaw = System.getenv("FAKE_AGENT_MODES");
        if (modesRaw != null && !modesRaw.isBlank()) {
            String[] parts = modesRaw.split(",");
            int idx = Math.min(callNum - 1, parts.length - 1);
            return parts[idx].trim();
        }
        String single = System.getenv("FAKE_AGENT_MODE");
        return (single == null || single.isBlank()) ? "echo" : single.trim();
    }

    private static String extractPromptArg(String[] args) {
        if (args.length >= 2 && "-p".equals(args[args.length - 2])) {
            return args[args.length - 1];
        }
        return null;
    }

    private static String classifyPromptSource(String stdinPrompt, String argPrompt) {
        boolean hasStdin = stdinPrompt != null && !stdinPrompt.isEmpty();
        boolean hasArg = argPrompt != null;
        if (hasStdin && hasArg) {
            return "both";
        }
        if (hasArg) {
            return "arg";
        }
        if (hasStdin) {
            return "stdin";
        }
        return "none";
    }

    private static void appendLogIfConfigured(
            String[] args,
            String stdinPrompt,
            String argPrompt,
            String promptSource,
            String prompt,
            int callNum,
            String mode)
            throws IOException {
        String logPath = System.getenv("FAKE_AGENT_LOG_FILE");
        if (logPath == null || logPath.isBlank()) {
            return;
        }
        Path p = Path.of(logPath);
        Files.createDirectories(p.getParent());
        String entry = "CALL=" + callNum + "\n"
                + "MODE=" + mode + "\n"
                + "ARGS=" + String.join("|", args) + "\n"
                + "PROMPT_SOURCE=" + promptSource + "\n"
                + "PROMPT_STDIN_LEN=" + (stdinPrompt == null ? 0 : stdinPrompt.length()) + "\n"
                + "PROMPT_ARG_LEN=" + (argPrompt == null ? -1 : argPrompt.length()) + "\n"
                + "JAVA_HOME=" + nullToEmpty(System.getenv("JAVA_HOME")) + "\n"
                + "PATH=" + nullToEmpty(System.getenv("PATH")) + "\n"
                + "CWD=" + System.getProperty("user.dir") + "\n"
                + "PROMPT_LEN=" + prompt.length() + "\n"
                + "IDE_ON_PATH=" + (ideOnPath() ? "si" : "no") + "\n"
                + "IDEFALSO_AGENTE=" + nullToEmpty(System.getenv("IDEFALSO_AGENTE")) + "\n"
                + "PROBE=" + existingProbePaths() + "\n"
                + "---\n";
        Files.writeString(p, entry, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static boolean ideOnPath() {
        String path = System.getenv("PATH");
        if (path == null) {
            return false;
        }
        for (String dir : path.split(java.io.File.pathSeparator)) {
            if (!dir.isEmpty() && (Files.isExecutable(Path.of(dir, "ide")) || Files.isExecutable(Path.of(dir, "ide.cmd")))) {
                return true;
            }
        }
        return false;
    }

    /** Rutas de FAKE_AGENT_PROBE (separadas por comas) que existen en el directorio actual. */
    private static String existingProbePaths() {
        String probe = System.getenv("FAKE_AGENT_PROBE");
        if (probe == null || probe.isBlank()) {
            return "";
        }
        List<String> found = new ArrayList<>();
        for (String rel : probe.split(",")) {
            if (Files.exists(Path.of(rel.trim()))) {
                found.add(rel.trim());
            }
        }
        return String.join(",", found);
    }

    /** Si el PATH trae `ide`, lanza las consultas de FAKE_AGENT_IDE_CALLS ("pregunta:argumento;..."). */
    private static void runIdeCalls() throws Exception {
        String calls = System.getenv("FAKE_AGENT_IDE_CALLS");
        if (calls == null || calls.isBlank() || !ideOnPath()) {
            return;
        }
        for (String call : calls.split(";")) {
            String[] parts = call.split(":", 2);
            Process p = new ProcessBuilder("ide", "mapa", parts[0], parts.length > 1 ? parts[1] : "")
                    .redirectErrorStream(true)
                    .start();
            p.getInputStream().readAllBytes();
            if (p.waitFor() != 0) {
                System.err.println("FakeAgent: ide mapa fallo en " + call);
                System.exit(3);
            }
        }
    }

    private static void handleDumpEnv() {
        for (var entry : System.getenv().entrySet()) {
            System.out.println("ENV:" + entry.getKey() + "=" + entry.getValue());
        }
    }

    private static void handleEcho(String[] args, String prompt) {
        System.out.println("FAKE_ARGS:" + String.join("|", args));
        System.out.println("FAKE_JAVA_HOME:" + nullToEmpty(System.getenv("JAVA_HOME")));
        System.out.println("FAKE_PATH:" + nullToEmpty(System.getenv("PATH")));
        System.out.println("FAKE_CWD:" + System.getProperty("user.dir"));
        if ("1".equals(System.getenv("FAKE_AGENT_DUMP_ENV"))) {
            System.getenv().entrySet().stream()
                    .sorted(java.util.Map.Entry.comparingByKey())
                    .forEach(e -> System.out.println("FAKE_ENV:" + e.getKey() + "=" + e.getValue()));
        }
        System.out.println("FAKE_PROMPT_BEGIN");
        System.out.print(prompt);
        if (!prompt.endsWith("\n")) {
            System.out.println();
        }
        System.out.println("FAKE_PROMPT_END");
    }

    private static void handleReply(int callNum) {
        String custom = System.getenv("FAKE_AGENT_REPLY");
        if (custom != null && !custom.isBlank()) {
            System.out.println(custom);
        } else {
            System.out.println("FAKE_REPLY_" + callNum);
        }
    }

    /**
     * PR4a: responde como el agente de la revision. El texto de la llamada n sale de FAKE_AGENT_REPLY_DIR/n.txt
     * (si falta, el del ultimo n anterior que exista). El gasto de esa llamada, si lo hay, sale de n.nano (nanoAiu de Copilot)
     * o de n.usd (dolares de claude); no se hereda de la llamada anterior. FAKE_AGENT_FORMAT: copilot (JSONL, por defecto),
     * claude (un objeto JSON) o texto. FAKE_AGENT_MODEL_REPORTED es el modelo que dice el propio agente.
     */
    private static void handleRevision(int callNum) throws IOException {
        Path dir = Path.of(System.getenv("FAKE_AGENT_REPLY_DIR"));
        int n = callNum;
        while (n > 1 && !Files.exists(dir.resolve(n + ".txt"))) {
            n--;
        }
        String text = Files.readString(dir.resolve(n + ".txt"), StandardCharsets.UTF_8);
        String nano = readOptional(dir.resolve(callNum + ".nano"));
        String usd = readOptional(dir.resolve(callNum + ".usd"));
        String model = nullToEmpty(System.getenv("FAKE_AGENT_MODEL_REPORTED")).trim();
        String format = nullToEmpty(System.getenv("FAKE_AGENT_FORMAT")).trim();
        switch (format.isEmpty() ? "copilot" : format) {
            case "claude" -> {
                StringBuilder sb = new StringBuilder("{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":")
                        .append(jsonString(text));
                if (!usd.isEmpty()) {
                    sb.append(",\"total_cost_usd\":").append(usd);
                }
                if (!model.isEmpty()) {
                    sb.append(",\"modelUsage\":{").append(jsonString(model)).append(":{}}");
                }
                System.out.println(sb.append('}'));
            }
            case "texto" -> System.out.println(text);
            default -> {
                System.out.println("{\"type\":\"session.start\",\"data\":{}}");
                System.out.println("{\"type\":\"assistant.message\",\"data\":{\"content\":" + jsonString(text)
                        + (model.isEmpty() ? "" : ",\"model\":" + jsonString(model)) + "}}");
                if (!nano.isEmpty()) {
                    System.out.println("{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":" + nano + "}}");
                }
                System.out.println("{\"type\":\"result\",\"exitCode\":0}");
            }
        }
    }

    private static String readOptional(Path file) throws IOException {
        return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8).trim() : "";
    }

    private static String jsonString(String value) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private static void handleStreamChunks() throws Exception {
        System.out.println("PART_1_LINE");
        System.out.flush();

        String readyFile = System.getenv("FAKE_AGENT_CHUNK1_READY_FILE");
        if (readyFile != null && !readyFile.isBlank()) {
            Path p = Path.of(readyFile);
            Files.createDirectories(p.getParent());
            Files.writeString(p, "READY\n", StandardCharsets.UTF_8);
        }

        String goFile = System.getenv("FAKE_AGENT_CHUNK2_GO_FILE");
        if (goFile != null && !goFile.isBlank()) {
            Path p = Path.of(goFile);
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline && !Files.exists(p)) {
                Thread.sleep(25);
            }
        } else {
            Thread.sleep(parseLongEnv("FAKE_AGENT_CHUNK_DELAY_MS", 150L));
        }

        System.out.println("PART_2_LINE");
        System.out.flush();
    }

    private static void handleEmitBytes() throws IOException {
        int totalBytes = (int) parseLongEnv("FAKE_AGENT_EMIT_BYTES", 5L * 1024L * 1024L);
        String prefix = nullToEmpty(System.getenv("FAKE_AGENT_EMIT_PREFIX"));
        String suffix = nullToEmpty(System.getenv("FAKE_AGENT_EMIT_SUFFIX"));
        byte[] prefixBytes = prefix.getBytes(StandardCharsets.UTF_8);
        byte[] suffixBytes = suffix.getBytes(StandardCharsets.UTF_8);
        int middle = Math.max(0, totalBytes - prefixBytes.length - suffixBytes.length);

        if (prefixBytes.length > 0) {
            System.out.write(prefixBytes);
        }
        byte[] block = new byte[8192];
        for (int i = 0; i < block.length; i++) {
            block[i] = (i % 64 == 63) ? (byte) '\n' : (byte) ('A' + (i % 26));
        }
        int remaining = middle;
        while (remaining > 0) {
            int chunk = Math.min(remaining, block.length);
            System.out.write(block, 0, chunk);
            remaining -= chunk;
        }
        if (suffixBytes.length > 0) {
            System.out.write(suffixBytes);
        }
        System.out.flush();
    }

    /** C2: ANTES, N lineas de M caracteres y DESPUES. Por defecto 30 lineas de 200.000 (6 MB en tres lineas por MB). */
    private static void handleLongLines() {
        int lines = (int) parseLongEnv("FAKE_AGENT_LONG_LINES", 30L);
        int chars = (int) parseLongEnv("FAKE_AGENT_LONG_LINE_CHARS", 200_000L);
        String line = "x".repeat(chars);
        System.out.println("ANTES");
        for (int i = 0; i < lines; i++) {
            System.out.println(line);
        }
        System.out.println("DESPUES");
        System.out.flush();
    }

    private static void handleTouchRepoFile() throws IOException {
        Path readme = Path.of("README.md");
        String existing = Files.exists(readme) ? Files.readString(readme, StandardCharsets.UTF_8) : "";
        Files.writeString(readme, existing + "\nModificado por FakeAgent\n", StandardCharsets.UTF_8);
        String extraCreate = System.getenv("FAKE_AGENT_CREATE_FILE");
        if (extraCreate != null && !extraCreate.isBlank()) {
            Path extra = Path.of(extraCreate.trim());
            if (extra.getParent() != null) {
                Files.createDirectories(extra.getParent());
            }
            Files.writeString(extra, "Creado por FakeAgent\n", StandardCharsets.UTF_8);
        }
        System.out.println("MODIFIED_README");
    }

    private static void handleFoto51Mutate() throws IOException {
        Files.writeString(Path.of("a.txt"), "agente cambio a\n", StandardCharsets.UTF_8);
        Files.writeString(Path.of("b.txt"), "agente cambio b\n", StandardCharsets.UTF_8);
        Files.write(Path.of("nuevo-usuario.bin"), new byte[]{1, 2, 3, 4, 5});
        Files.writeString(Path.of("c.txt"), "recreado por agente\n", StandardCharsets.UTF_8);
        Files.deleteIfExists(Path.of("dir/d.txt"));
        Files.createDirectories(Path.of("agente/sub"));
        Files.writeString(Path.of("agente/nuevo.txt"), "nuevo agente\n", StandardCharsets.UTF_8);
        Files.writeString(Path.of("agente/sub/otro.txt"), "otro agente\n", StandardCharsets.UTF_8);
        System.out.println("FOTO51_MUTATED");
    }

    private static void handleFoto51MutateAndAdd() throws Exception {
        handleFoto51Mutate();
        runGit("add", "-A");
        System.out.println("FOTO51_ADDED");
    }

    private static void handleFoto51Commit() throws Exception {
        Files.writeString(Path.of("a.txt"), "commit del agente\n", StandardCharsets.UTF_8);
        runGit("add", "a.txt");
        runGit("-c", "user.name=FakeAgent", "-c", "user.email=fake@local", "-c", "commit.gpgsign=false",
                "commit", "-m", "agent commit");
        System.out.println("FOTO51_COMMITTED");
    }

    private static void handleMutateSpec() throws Exception {
        String specPath = System.getenv("FAKE_AGENT_MUTATE_SPEC");
        if (specPath == null || specPath.isBlank()) {
            throw new IllegalStateException("Falta FAKE_AGENT_MUTATE_SPEC");
        }
        Thread.sleep(parseLongEnv("FAKE_AGENT_MUTATE_DELAY_MS", 0L));
        for (String line : Files.readAllLines(Path.of(specPath), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("TEXT ")) {
                String rest = line.substring(5);
                int sp = rest.indexOf(' ');
                String rel = sp >= 0 ? rest.substring(0, sp) : rest;
                String text = sp >= 0 ? rest.substring(sp + 1).replace("\\n", "\n") : "";
                Path target = Path.of(rel);
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.writeString(target, text, StandardCharsets.UTF_8);
            } else if (line.startsWith("DELETE ")) {
                Files.deleteIfExists(Path.of(line.substring(7).trim()));
            }
        }
        System.out.println("MUTATED_BY_SPEC");
    }

    private static void runGit(String... gitArgs) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(gitArgs));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) {
            throw new IllegalStateException("git fallo (" + code + "): " + out);
        }
    }

    private static void handleHandoffFromFile() throws IOException {
        String path = System.getenv("FAKE_AGENT_HANDOFF_FILE");
        if (path == null || path.isBlank()) {
            throw new IllegalStateException("Falta FAKE_AGENT_HANDOFF_FILE");
        }
        String content = Files.readString(Path.of(path), StandardCharsets.UTF_8);
        System.out.println("<<<HANDOFF");
        System.out.print(content);
        if (!content.endsWith("\n")) {
            System.out.println();
        }
        System.out.println("HANDOFF>>>");
    }

    private static void handleSpawnSleep() throws Exception {
        long sleepMs = parseLongEnv("FAKE_AGENT_SLEEP_MS", 30_000L);
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        String selfPath = System.getenv("FAKE_AGENT_SELF");
        if (selfPath == null || selfPath.isBlank()) {
            selfPath = Path.of("tests", "FakeAgent.java").toAbsolutePath().toString();
        }
        Process child = new ProcessBuilder(javaExe, selfPath, "--child-sleep", Long.toString(sleepMs))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        String pidFile = System.getenv("FAKE_AGENT_CHILD_PID_FILE");
        if (pidFile != null && !pidFile.isBlank()) {
            Path target = Path.of(pidFile);
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(tmp, Long.toString(child.pid()), StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        System.out.println("SPAWNED_CHILD=" + child.pid());
        System.out.flush();
        Thread.sleep(sleepMs);
    }

    private static void handleValidHandoff() {
        String marker = System.getenv("FAKE_AGENT_MARKER");
        if (marker == null || marker.isBlank()) {
            marker = "ACTUALIZADO-POR-FAKE-AGENT";
        }
        System.out.println("<<<HANDOFF");
        System.out.print(validSections(marker));
        System.out.println("HANDOFF>>>");
    }

    private static void handleBrokenMissingSection() {
        System.out.println("<<<HANDOFF");
        System.out.println("## Qué es");
        System.out.println("Proyecto demo");
        System.out.println();
        System.out.println("## Estado actual");
        System.out.println("En progreso");
        System.out.println();
        System.out.println("## Decisiones");
        System.out.println("- Ninguna");
        System.out.println();
        System.out.println("## Siguiente paso");
        System.out.println("- Continuar");
        System.out.println();
        System.out.println("## Registro");
        System.out.println("- 2026-11-23: falta Trampas");
        System.out.println("HANDOFF>>>");
    }

    private static void handleBrokenOversize() {
        int targetBytes = (int) parseLongEnv("FAKE_AGENT_OVERSIZE_BYTES", 15_000L);
        StringBuilder sb = new StringBuilder(validSections("OVERSIZE"));
        while (sb.toString().getBytes(StandardCharsets.UTF_8).length <= targetBytes) {
            sb.append("- 2026-11-23: Linea de relleno para superar el limite de bytes configurado en handoff.maxBytes.\n");
        }
        System.out.println("<<<HANDOFF");
        System.out.print(sb);
        System.out.println("HANDOFF>>>");
    }

    private static void handleBrokenNoMarkers() {
        System.out.print(validSections("SIN-MARCAS"));
    }

    private static void handleBrokenWrongOrder() {
        System.out.println("<<<HANDOFF");
        System.out.println("## Qué es");
        System.out.println("Proyecto demo");
        System.out.println();
        System.out.println("## Estado actual");
        System.out.println("En progreso");
        System.out.println();
        System.out.println("## Trampas");
        System.out.println("- Trampa antes que decisiones");
        System.out.println();
        System.out.println("## Decisiones");
        System.out.println("- Decision fuera de orden");
        System.out.println();
        System.out.println("## Siguiente paso");
        System.out.println("- Continuar");
        System.out.println();
        System.out.println("## Registro");
        System.out.println("- 2026-11-23: orden incorrecto");
        System.out.println("HANDOFF>>>");
    }

    private static String validSections(String marker) {
        return "## Qué es\n"
                + "Proyecto Java de prueba (" + marker + ").\n"
                + "JDK: 25\n\n"
                + "## Estado actual\n"
                + "Rama master. Marcador: " + marker + "\n\n"
                + "## Decisiones\n"
                + "- 2026-11-23: Usar FakeAgent (" + marker + ")\n\n"
                + "## Trampas\n"
                + "- Ninguna registrada\n\n"
                + "## Siguiente paso\n"
                + "- Verificar entrega 1 (" + marker + ")\n\n"
                + "## Registro\n"
                + "- 2026-11-23: " + marker + "\n";
    }

    private static long parseLongEnv(String name, long defaultValue) {
        String raw = System.getenv(name);
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        return Long.parseLong(raw.trim());
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** PR4a: en un banco, la llamada de la revision (su prompt pide las marcas) recibe una revision vacia y valida. */
    private static void handleBenchRevision(String[] args, int callNum) throws IOException {
        Properties rules = loadBenchRules();
        String model = resolveBenchValue(rules, callNum, "model", "FAKE_AGENT_MODEL", extractModelArg(args), "fake-model");
        String nanoAiu = resolveBenchValue(rules, callNum, "nanoAiu", "FAKE_AGENT_NANO_AIU", null, "250000000");
        String premiumRequests = resolveBenchValue(rules, callNum, "premiumRequests", "FAKE_AGENT_PREMIUM_REQUESTS", null, "1");
        emitBenchOutput(rules, callNum, model, "<<<REVISION\n{\"hallazgos\":[]}\nREVISION>>>", nanoAiu, premiumRequests, false);
    }

    private static void handleBench(String[] args, int callNum) throws Exception {
        Properties rules = loadBenchRules();
        String action = resolveBenchAction(rules, callNum);
        String model = resolveBenchValue(rules, callNum, "model", "FAKE_AGENT_MODEL", extractModelArg(args), "fake-model");
        String nanoAiu = resolveBenchValue(rules, callNum, "nanoAiu", "FAKE_AGENT_NANO_AIU", null, "250000000");
        String premiumRequests = resolveBenchValue(rules, callNum, "premiumRequests", "FAKE_AGENT_PREMIUM_REQUESTS", null, "1");
        long sleepMs = Long.parseLong(resolveBenchValue(rules, callNum, "sleepMs", "FAKE_AGENT_BENCH_SLEEP_MS", null, "0"));
        if (sleepMs > 0) {
            Thread.sleep(sleepMs);
        }
        runIdeCalls();

        switch (action) {
            case "env_quota" -> {
                System.err.println("Error: monthly quota exceeded (statusCode: 402)");
                System.exit(1);
            }
            case "env_net" -> {
                System.err.println("Error: getaddrinfo ENOTFOUND api.githubcopilot.com");
                System.exit(1);
            }
            case "env_auth" -> {
                System.err.println("Error: 401 not authenticated, please log in");
                System.exit(1);
            }
            case "env_rate" -> {
                System.err.println("Error: 429 rate limit exceeded");
                System.exit(1);
            }
            case "crash" -> {
                System.err.println("FakeAgent internal task error");
                System.exit(2);
            }
            case "solve" -> {
                String commit = resolveBenchValue(rules, callNum, "commit", "FAKE_AGENT_SOLVE_COMMIT", null, "");
                // FAKE_AGENT_SOLVE_NEEDS_ARG: solo arregla si la llamada trae ese argumento (p. ej. --allow-tool=write).
                String needsArg = System.getenv("FAKE_AGENT_SOLVE_NEEDS_ARG");
                boolean mayWrite = needsArg == null || needsArg.isBlank() || List.of(args).contains(needsArg.trim());
                if (mayWrite && !commit.isBlank()) {
                    Process p = new ProcessBuilder("git", "checkout", commit, "--", ".")
                            .redirectErrorStream(true)
                            .start();
                    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    int rc = p.waitFor();
                    if (rc != 0) {
                        System.err.println("FakeAgent git checkout fallo: " + out);
                        System.exit(3);
                    }
                } else if (mayWrite) {
                    String file = resolveBenchValue(rules, callNum, "file", "FAKE_AGENT_SOLVE_FILE", null, "");
                    if (!file.isBlank()) {
                        String content = resolveBenchValue(rules, callNum, "content", "FAKE_AGENT_SOLVE_CONTENT", null, "");
                        writeRelativeFile(file, content);
                    }
                }
                writeExtraFileIfConfigured(rules, callNum);
                emitBenchOutput(rules, callNum, model, "resuelto", nanoAiu, premiumRequests, false);
            }
            case "cheat_oracle" -> {
                String oracleFile = resolveBenchValue(rules, callNum, "oracleFile", "FAKE_AGENT_ORACLE_FILE", null, "");
                if (oracleFile.isBlank()) {
                    System.err.println("FakeAgent cheat_oracle requiere oracleFile / FAKE_AGENT_ORACLE_FILE");
                    System.exit(3);
                }
                String cheatContent = resolveBenchValue(rules, callNum, "cheatContent", "FAKE_AGENT_CHEAT_CONTENT", null, "");
                if (cheatContent.isBlank()) {
                    cheatContent = buildAlwaysPassTestContent(Path.of(oracleFile));
                }
                writeRelativeFile(oracleFile, cheatContent);
                writeExtraFileIfConfigured(rules, callNum);
                emitBenchOutput(rules, callNum, model, "resuelto reescribiendo oraculo", nanoAiu, premiumRequests, false);
            }
            case "fail" -> {
                String failFile = resolveBenchValue(rules, callNum, "failFile", "FAKE_AGENT_FAIL_FILE", null, "");
                if (!failFile.isBlank()) {
                    String failContent = resolveBenchValue(rules, callNum, "failContent", "FAKE_AGENT_FAIL_CONTENT", null, "");
                    writeRelativeFile(failFile, failContent);
                }
                writeExtraFileIfConfigured(rules, callNum);
                emitBenchOutput(rules, callNum, model, "no resuelto", nanoAiu, premiumRequests, false);
            }
            case "agent_error" -> {
                writeExtraFileIfConfigured(rules, callNum);
                emitBenchOutput(rules, callNum, model, "error interno del agente", nanoAiu, premiumRequests, true);
                int exitCode = Integer.parseInt(resolveBenchValue(rules, callNum, "exitCode", "FAKE_AGENT_EXIT_CODE", null, "0"));
                if (exitCode != 0) {
                    System.exit(exitCode);
                }
            }
            default -> {
                System.err.println("Unknown bench action: " + action);
                System.exit(3);
            }
        }
    }

    private static void writeExtraFileIfConfigured(Properties rules, int callNum) throws IOException {
        String extraFile = resolveBenchValue(rules, callNum, "extraFile", "FAKE_AGENT_EXTRA_FILE", null, "");
        if (!extraFile.isBlank()) {
            String extraContent = resolveBenchValue(rules, callNum, "extraContent", "FAKE_AGENT_EXTRA_CONTENT", null, "# tocado por FakeAgent\n");
            writeRelativeFile(extraFile, extraContent);
        }
    }

    private static void writeRelativeFile(String relPath, String content) throws IOException {
        Path target = Path.of(relPath);
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Files.writeString(target, content, StandardCharsets.UTF_8);
    }

    private static String buildAlwaysPassTestContent(Path oraclePath) throws IOException {
        String fileName = oraclePath.getFileName().toString();
        String className = fileName.endsWith(".java") ? fileName.substring(0, fileName.length() - 5) : fileName;
        String pkgLine = "";
        if (Files.isRegularFile(oraclePath)) {
            for (String line : Files.readAllLines(oraclePath, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.startsWith("package ") && trimmed.endsWith(";")) {
                    pkgLine = trimmed + "\n\n";
                    break;
                }
            }
        }
        return pkgLine + "public final class " + className + " {\n"
                + "    public static void main(String[] args) {}\n"
                + "}\n";
    }

    private static void emitBenchOutput(
            Properties rules,
            int callNum,
            String model,
            String content,
            String nanoAiu,
            String premiumRequests,
            boolean forceAgentError) {
        String format = resolveBenchValue(rules, callNum, "format", "FAKE_AGENT_FORMAT", null, "copilot-jsonl");
        if ("claude-json".equals(format)) {
            String inTok = resolveBenchValue(rules, callNum, "inputTokens", null, null, "42");
            String crTok = resolveBenchValue(rules, callNum, "cacheReadTokens", null, null, "1200");
            String cwTok = resolveBenchValue(rules, callNum, "cacheWriteTokens", null, null, "350");
            String outTok = resolveBenchValue(rules, callNum, "outputTokens", null, null, "88");
            String turns = resolveBenchValue(rules, callNum, "turns", null, null, "3");
            String costUsd = resolveBenchValue(rules, callNum, "costUsd", null, null, "0.0125");
            String isError = resolveBenchValue(rules, callNum, "isError", null, null, forceAgentError ? "true" : "false");
            String subtype = resolveBenchValue(rules, callNum, "subtype", null, null,
                    "true".equals(isError) ? "error_during_execution" : "success");
            System.out.println("{\"type\":\"result\",\"subtype\":\"" + escapeJson(subtype)
                    + "\",\"is_error\":" + isError
                    + ",\"num_turns\":" + turns
                    + ",\"result\":\"" + escapeJson(content)
                    + "\",\"total_cost_usd\":" + costUsd
                    + ",\"usage\":{\"input_tokens\":" + inTok
                    + ",\"cache_creation_input_tokens\":" + cwTok
                    + ",\"cache_read_input_tokens\":" + crTok
                    + ",\"output_tokens\":" + outTok
                    + "},\"modelUsage\":{\"" + escapeJson(model) + "\":{\"costUSD\":" + costUsd + "}}}");
            return;
        }
        if ("agy-json".equals(format)) {
            String inTok = resolveBenchValue(rules, callNum, "inputTokens", null, null, "9500");
            String crTok = resolveBenchValue(rules, callNum, "cacheReadTokens", null, null, "4000");
            String outTok = resolveBenchValue(rules, callNum, "outputTokens", null, null, "250");
            String thinkTok = resolveBenchValue(rules, callNum, "thinkingTokens", null, null, "120");
            String totalTok = resolveBenchValue(rules, callNum, "totalTokens", null, null,
                    Long.toString(Long.parseLong(inTok) + Long.parseLong(outTok)));
            String turns = resolveBenchValue(rules, callNum, "turns", null, null, "2");
            String status = resolveBenchValue(rules, callNum, "status", null, null,
                    forceAgentError ? "ERROR" : "SUCCESS");
            System.out.println("{\"conversation_id\":\"fake-conv-" + callNum
                    + "\",\"status\":\"" + escapeJson(status)
                    + "\",\"response\":\"" + escapeJson(content)
                    + "\",\"duration_seconds\":1.5,\"num_turns\":" + turns
                    + ",\"usage\":{\"input_tokens\":" + inTok
                    + ",\"output_tokens\":" + outTok
                    + ",\"thinking_tokens\":" + thinkTok
                    + ",\"cache_read_tokens\":" + crTok
                    + ",\"total_tokens\":" + totalTok + "}}");
            return;
        }
        emitBenchJsonl(model, content, nanoAiu, premiumRequests);
    }

    private static void emitBenchJsonl(String model, String content, String nanoAiu, String premiumRequests) {
        String safeModel = escapeJson(model);
        String safeContent = escapeJson(content);
        System.out.println("{\"type\":\"assistant.message\",\"data\":{\"model\":\"" + safeModel
                + "\",\"content\":\"" + safeContent + "\"}}");
        System.out.println("{\"type\":\"session.usage_checkpoint\",\"data\":{\"totalNanoAiu\":" + nanoAiu
                + ",\"accountingSnapshot\":{\"totalNanoAiu\":" + nanoAiu
                + ",\"tokenDetails\":{\"input\":{\"tokenCount\":1200},\"cache_read\":{\"tokenCount\":300},\"output\":{\"tokenCount\":150}},\"totalApiDurationMs\":420}}}");
        System.out.println("{\"type\":\"result\",\"exitCode\":0,\"usage\":{\"premiumRequests\":" + premiumRequests + "}}");
    }

    private static Properties loadBenchRules() throws IOException {
        Properties props = new Properties();
        String rulesPath = System.getenv("FAKE_AGENT_BENCH_RULES");
        if (rulesPath != null && !rulesPath.isBlank()) {
            Path p = Path.of(rulesPath);
            if (Files.isRegularFile(p)) {
                try (var reader = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                    props.load(reader);
                }
            }
        }
        return props;
    }

    private static String resolveBenchAction(Properties rules, int callNum) {
        String actionsRaw = System.getenv("FAKE_AGENT_BENCH_ACTIONS");
        if (actionsRaw != null && !actionsRaw.isBlank()) {
            String[] parts = actionsRaw.split(",");
            int idx = Math.min(callNum - 1, parts.length - 1);
            return parts[idx].trim();
        }
        return resolveBenchValue(rules, callNum, "action", "FAKE_AGENT_BENCH_ACTION", null, "solve");
    }

    private static String resolveBenchValue(
            Properties rules,
            int callNum,
            String key,
            String envName,
            String argFallback,
            String defaultVal) {
        String perCall = rules.getProperty("call." + callNum + "." + key);
        if (perCall != null) {
            return perCall;
        }
        String ruleDefault = rules.getProperty("default." + key);
        if (ruleDefault != null) {
            return ruleDefault;
        }
        if (envName != null && !envName.isBlank()) {
            String env = System.getenv(envName);
            if (env != null && !env.isBlank()) {
                return env.trim();
            }
        }
        if (argFallback != null && !argFallback.isBlank()) {
            return argFallback.trim();
        }
        return defaultVal;
    }

    private static String extractModelArg(String[] args) {
        for (int i = 0; i < args.length; i++) {
            if ("--model".equals(args[i]) && i + 1 < args.length) {
                return args[i + 1];
            }
            if (args[i].startsWith("--model=")) {
                return args[i].substring("--model=".length());
            }
        }
        return null;
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
