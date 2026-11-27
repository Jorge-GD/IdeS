package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

public final class AppConfig {

    private final Path homeDir;
    private final AgentProfile agentProfile;
    private final String agentModel;
    private final String agentEffort;
    private final int agentTimeoutSec;
    private final int agentRetries;
    private final String handoffModel;
    private final String handoffEffort;
    private final String handoffUpdate;
    private final int handoffMaxBytes;
    private final int chatTurns;
    private final int chatMaxBytes;
    private final Map<String, String> jdks;
    private final Map<String, String> agentCommands;

    private AppConfig(
            Path homeDir,
            AgentProfile agentProfile,
            String agentModel,
            String agentEffort,
            int agentTimeoutSec,
            int agentRetries,
            String handoffModel,
            String handoffEffort,
            String handoffUpdate,
            int handoffMaxBytes,
            int chatTurns,
            int chatMaxBytes,
            Map<String, String> jdks,
            Map<String, String> agentCommands) {
        this.homeDir = homeDir;
        this.agentProfile = agentProfile;
        this.agentModel = agentModel;
        this.agentEffort = agentEffort;
        this.agentTimeoutSec = agentTimeoutSec;
        this.agentRetries = agentRetries;
        this.handoffModel = handoffModel;
        this.handoffEffort = handoffEffort;
        this.handoffUpdate = handoffUpdate;
        this.handoffMaxBytes = handoffMaxBytes;
        this.chatTurns = chatTurns;
        this.chatMaxBytes = chatMaxBytes;
        this.jdks = jdks;
        this.agentCommands = agentCommands;
    }

    public static Path resolveHomeDir() {
        String env = System.getenv("IDEFALSO_HOME");
        if (env != null && !env.isBlank()) {
            return Path.of(env.trim()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".idefalso").toAbsolutePath().normalize();
    }

    public static AppConfig load() throws IOException {
        return load(resolveHomeDir());
    }

    public static AppConfig load(Path homeDir) throws IOException {
        Path normalized = homeDir.toAbsolutePath().normalize();
        Path cfgFile = normalized.resolve("config.properties");
        Properties props = new Properties();
        if (Files.isRegularFile(cfgFile)) {
            try (var reader = Files.newBufferedReader(cfgFile, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        }
        AgentProfile profile = new AgentProfile(
                trimOrDefault(props.getProperty("agent.command"), AgentProfile.DEFAULT_COMMAND),
                trimOrDefault(props.getProperty("agent.args.base"), AgentProfile.DEFAULT_BASE_ARGS),
                trimOrDefault(props.getProperty("agent.args.readonly"), AgentProfile.DEFAULT_READONLY_ARGS),
                trimOrDefault(props.getProperty("agent.args.write"), AgentProfile.DEFAULT_WRITE_ARGS),
                trimOrDefault(props.getProperty("agent.flag.model"), AgentProfile.DEFAULT_MODEL_FLAG),
                trimOrDefault(props.getProperty("agent.flag.effort"), AgentProfile.DEFAULT_EFFORT_FLAG),
                trimOrDefault(props.getProperty("agent.flag.agent"), AgentProfile.DEFAULT_AGENT_FLAG)
        );
        String model = trimOrDefault(props.getProperty("agent.model"), "");
        String effort = trimOrDefault(props.getProperty("agent.effort"), "");
        if (effort.isEmpty()) {
            effort = trimOrDefault(props.getProperty("agent.reasoningEffort"), "");
        }
        int timeoutSec = parsePositiveInt(props.getProperty("agent.timeoutSec"), 300, "agent.timeoutSec");
        int retries = parseNonNegativeInt(props.getProperty("agent.retries"), 1, "agent.retries");
        String hModel = trimOrDefault(props.getProperty("handoff.model"), "");
        String hEffort = trimOrDefault(props.getProperty("handoff.effort"), "");
        String hUpdate = parseHandoffUpdate(props.getProperty("handoff.update"));
        int maxBytes = parsePositiveInt(props.getProperty("handoff.maxBytes"), 12000, "handoff.maxBytes");
        int turns = parsePositiveInt(props.getProperty("chat.turns"), 6, "chat.turns");
        int cMaxBytes = parsePositiveInt(props.getProperty("chat.maxBytes"), 12000, "chat.maxBytes");

        Map<String, String> jdkMap = new LinkedHashMap<>();
        Map<String, String> agentCmdMap = new LinkedHashMap<>();
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith("jdk.") && key.length() > 4) {
                String ver = normalizeJavaVersion(key.substring(4));
                String val = trimOrDefault(props.getProperty(key), "");
                if (!ver.isEmpty() && !val.isEmpty()) {
                    jdkMap.put(ver, val);
                }
            } else if (key.startsWith("agent.command.") && key.length() > "agent.command.".length()) {
                String agentName = key.substring("agent.command.".length()).trim().toLowerCase(java.util.Locale.ROOT);
                String val = trimOrDefault(props.getProperty(key), "");
                if (!agentName.isEmpty() && !val.isEmpty()) {
                    agentCmdMap.put(agentName, val);
                }
            }
        }

        return new AppConfig(normalized, profile, model, effort, timeoutSec, retries,
                hModel, hEffort, hUpdate, maxBytes, turns, cMaxBytes,
                Collections.unmodifiableMap(jdkMap), Collections.unmodifiableMap(agentCmdMap));
    }

    public void ensureInitialized() throws IOException {
        Files.createDirectories(reposDir());
        Path cfgFile = configFile();
        if (!Files.exists(cfgFile)) {
            Properties props = new Properties();
            props.setProperty("agent.command", agentProfile.command());
            props.setProperty("agent.args.base", agentProfile.baseArgs());
            props.setProperty("agent.args.readonly", agentProfile.readonlyArgs());
            props.setProperty("agent.args.write", agentProfile.writeArgs());
            props.setProperty("agent.flag.model", agentProfile.modelFlag());
            props.setProperty("agent.flag.effort", agentProfile.effortFlag());
            props.setProperty("agent.flag.agent", agentProfile.agentFlag());
            props.setProperty("agent.model", agentModel);
            props.setProperty("agent.effort", agentEffort);
            props.setProperty("agent.timeoutSec", Integer.toString(agentTimeoutSec));
            props.setProperty("agent.retries", Integer.toString(agentRetries));
            props.setProperty("handoff.model", handoffModel);
            props.setProperty("handoff.effort", handoffEffort);
            props.setProperty("handoff.update", handoffUpdate);
            props.setProperty("handoff.maxBytes", Integer.toString(handoffMaxBytes));
            props.setProperty("chat.turns", Integer.toString(chatTurns));
            props.setProperty("chat.maxBytes", Integer.toString(chatMaxBytes));
            try (var writer = Files.newBufferedWriter(cfgFile, StandardCharsets.UTF_8)) {
                props.store(writer, "Configuracion por defecto de IdeFalso");
            }
        }
    }

    public Path homeDir() {
        return homeDir;
    }

    public Path configFile() {
        return homeDir.resolve("config.properties");
    }

    public Path claudeSandboxSettingsFile() {
        return homeDir.resolve("claude-sandbox.json");
    }

    public Path globalInstructionsFile() {
        return homeDir.resolve("global.md");
    }

    public Path reposDir() {
        return homeDir.resolve("repos");
    }

    public Path repoDir(String id) {
        RepoConfig.validateId(id);
        return reposDir().resolve(id);
    }

    public Path repoPropertiesFile(String id) {
        return repoDir(id).resolve("repo.properties");
    }

    public Path repoInstructionsFile(String id) {
        return repoDir(id).resolve("instrucciones.md");
    }

    public Path handoffFile(String id) {
        return repoDir(id).resolve("handoff.md");
    }

    public Path chatFile(String id) {
        return repoDir(id).resolve("chat.md");
    }

    public Path historyDir(String id) {
        return repoDir(id).resolve("history");
    }

    public Path runsDir(String id) {
        return repoDir(id).resolve("runs");
    }

    public Path tasksFile(String id) {
        return repoDir(id).resolve("tareas.properties");
    }

    public Path jvmLockFile() {
        return homeDir.resolve("jvm.lock");
    }

    public Path runningTasksDir() {
        return homeDir.resolve("running");
    }

    public Path benchRootDir() {
        return homeDir.resolve("bench");
    }

    public Path benchWorktreesDir() {
        return benchRootDir().resolve(".worktrees");
    }

    public Path benchDir(String benchName) {
        return benchRootDir().resolve(validateBenchSegment(benchName, "banco"));
    }

    public Path benchTaskDir(String benchName, String taskId) {
        String safeTask = validateBenchSegment(taskId, "tarea");
        if ("runs".equalsIgnoreCase(safeTask)) {
            throw new IllegalArgumentException("Identificador de tarea reservado: '" + taskId + "'");
        }
        return benchDir(benchName).resolve(safeTask);
    }

    public Path benchTaskFile(String benchName, String taskId) {
        return benchTaskDir(benchName, taskId).resolve("tarea.properties");
    }

    public Path benchRunsDir(String benchName) {
        return benchDir(benchName).resolve("runs");
    }

    public Path benchRunFile(String benchName, String label) {
        return benchRunsDir(benchName).resolve(validateBenchSegment(label, "etiqueta") + ".jsonl");
    }

    private static String validateBenchSegment(String raw, String kind) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Nombre de " + kind + " vacío");
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith(".") || !trimmed.matches("[a-zA-Z0-9._-]+")) {
            throw new IllegalArgumentException("Nombre de " + kind + " inválido: '" + raw + "'");
        }
        return trimmed;
    }

    public String agentCommandOverride(String agentName) {
        if (agentName == null || agentName.isBlank()) {
            return "";
        }
        return agentCommands.getOrDefault(agentName.trim().toLowerCase(java.util.Locale.ROOT), "");
    }

    public String jdkPath(String version) {
        String normalized = normalizeJavaVersion(version);
        return normalized.isEmpty() ? "" : jdks.getOrDefault(normalized, "");
    }

    public static String normalizeJavaVersion(String raw) {
        if (raw == null) {
            return "";
        }
        String v = raw.trim();
        if (v.isEmpty()) {
            return "";
        }
        if (v.startsWith("1.")) {
            v = v.substring(2);
        }
        int dot = v.indexOf('.');
        if (dot > 0) {
            v = v.substring(0, dot);
        }
        int dash = v.indexOf('-');
        if (dash > 0) {
            v = v.substring(0, dash);
        }
        return v.trim();
    }

    public AgentProfile agentProfile() {
        return agentProfile;
    }

    public String agentCommand() {
        return agentProfile.command();
    }

    public String agentModel() {
        return agentModel;
    }

    public String agentEffort() {
        return agentEffort;
    }

    public int agentTimeoutSec() {
        return agentTimeoutSec;
    }

    public int agentRetries() {
        return agentRetries;
    }

    public String handoffModel() {
        return handoffModel;
    }

    public String handoffEffort() {
        return handoffEffort;
    }

    public String handoffUpdate() {
        return handoffUpdate;
    }

    public int handoffMaxBytes() {
        return handoffMaxBytes;
    }

    public int chatTurns() {
        return chatTurns;
    }

    public int chatMaxBytes() {
        return chatMaxBytes;
    }

    private static String parseHandoffUpdate(String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        String norm = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if ("auto".equals(norm) || "siempre".equals(norm) || "nunca".equals(norm)) {
            return norm;
        }
        throw new IllegalArgumentException("handoff.update invalido (use auto|siempre|nunca): " + raw);
    }

    private static String trimOrDefault(String value, String fallback) {
        return value == null ? fallback : value.trim();
    }

    private static int parsePositiveInt(String raw, int fallback, String key) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        int parsed = Integer.parseInt(raw.trim());
        if (parsed <= 0) {
            throw new IllegalArgumentException(key + " debe ser > 0: " + raw);
        }
        return parsed;
    }

    private static int parseNonNegativeInt(String raw, int fallback, String key) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        int parsed = Integer.parseInt(raw.trim());
        if (parsed < 0) {
            throw new IllegalArgumentException(key + " debe ser >= 0: " + raw);
        }
        return parsed;
    }
}
