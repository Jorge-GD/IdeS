package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

public final class AppConfig {

    private static final DateTimeFormatter RUN_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final Path homeDir;
    private final AgentProfile agentProfile;
    private final String agentModel;
    private final String agentEffort;
    private final String agentSkill;
    private final String agentSkillWrite;
    private final List<String> agentModels;
    private final List<String> agentEfforts;
    private final boolean agentNoCustomInstructions;
    private final List<String> agentWriteShellTools;
    private final int agentTimeoutSec;
    private final int agentRetries;
    private final String handoffModel;
    private final String handoffEffort;
    private final HandoffUpdatePolicy handoffUpdatePolicy;
    private final int handoffMaxBytes;
    private final int chatTurns;
    private final int chatMaxBytes;
    private final long fotoMaxBytes;
    private final int verificarTimeoutSec;
    private final Map<String, String> jdks;
    private final Map<String, String> agentCommands;
    private final String benchLauncher;
    private final String ghCommand;
    private final Properties revisionProps;

    private AppConfig(
            Path homeDir,
            AgentProfile agentProfile,
            String agentModel,
            String agentEffort,
            String agentSkill,
            String agentSkillWrite,
            List<String> agentModels,
            List<String> agentEfforts,
            boolean agentNoCustomInstructions,
            List<String> agentWriteShellTools,
            int agentTimeoutSec,
            int agentRetries,
            String handoffModel,
            String handoffEffort,
            HandoffUpdatePolicy handoffUpdatePolicy,
            int handoffMaxBytes,
            int chatTurns,
            int chatMaxBytes,
            long fotoMaxBytes,
            int verificarTimeoutSec,
            Map<String, String> jdks,
            Map<String, String> agentCommands,
            String benchLauncher,
            String ghCommand,
            Properties revisionProps) {
        this.homeDir = homeDir;
        this.agentProfile = agentProfile;
        this.agentModel = agentModel;
        this.agentEffort = agentEffort;
        this.agentSkill = agentSkill;
        this.agentSkillWrite = agentSkillWrite;
        this.agentModels = agentModels;
        this.agentEfforts = agentEfforts;
        this.agentNoCustomInstructions = agentNoCustomInstructions;
        this.agentWriteShellTools = agentWriteShellTools;
        this.agentTimeoutSec = agentTimeoutSec;
        this.agentRetries = agentRetries;
        this.handoffModel = handoffModel;
        this.handoffEffort = handoffEffort;
        this.handoffUpdatePolicy = handoffUpdatePolicy;
        this.handoffMaxBytes = handoffMaxBytes;
        this.chatTurns = chatTurns;
        this.chatMaxBytes = chatMaxBytes;
        this.fotoMaxBytes = fotoMaxBytes;
        this.verificarTimeoutSec = verificarTimeoutSec;
        this.jdks = jdks;
        this.agentCommands = agentCommands;
        this.benchLauncher = benchLauncher;
        this.ghCommand = ghCommand;
        this.revisionProps = revisionProps;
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
        boolean noCustomInstructions = Boolean.parseBoolean(trimOrDefault(props.getProperty("agent.noCustomInstructions"), "false"));
        List<String> writeShellTools = parseCsvList(props.getProperty("agent.writeShellTools"), List.of());
        AgentProfile profile = new AgentProfile(
                trimOrDefault(props.getProperty("agent.command"), AgentProfile.DEFAULT_COMMAND),
                trimOrDefault(props.getProperty("agent.args.base"), AgentProfile.DEFAULT_BASE_ARGS),
                trimOrDefault(props.getProperty("agent.args.readonly"), AgentProfile.DEFAULT_READONLY_ARGS),
                trimOrDefault(props.getProperty("agent.args.write"), AgentProfile.DEFAULT_WRITE_ARGS),
                trimOrDefault(props.getProperty("agent.flag.model"), AgentProfile.DEFAULT_MODEL_FLAG),
                trimOrDefault(props.getProperty("agent.flag.effort"), AgentProfile.DEFAULT_EFFORT_FLAG),
                trimOrDefault(props.getProperty("agent.flag.agent"), AgentProfile.DEFAULT_AGENT_FLAG)
        );
        if (noCustomInstructions || !writeShellTools.isEmpty()) {
            profile = profile.withCopilotOptions(noCustomInstructions, writeShellTools);
        }
        String model = trimOrDefault(props.getProperty("agent.model"), "");
        String effort = trimOrDefault(props.getProperty("agent.effort"), "");
        if (effort.isEmpty()) {
            effort = trimOrDefault(props.getProperty("agent.reasoningEffort"), "");
        }
        String skill = trimOrDefault(props.getProperty("agent.skill"), "");
        String skillWrite = trimOrDefault(props.getProperty("agent.skill.write"), "java-arreglar-v2");
        List<String> models = parseCsvList(props.getProperty("agent.models"), List.of());
        List<String> efforts = parseCsvList(props.getProperty("agent.efforts"), List.of("low", "medium", "high", "xhigh"));
        int timeoutSec = parsePositiveInt(props.getProperty("agent.timeoutSec"), 300, "agent.timeoutSec");
        int retries = parseNonNegativeInt(props.getProperty("agent.retries"), 1, "agent.retries");
        String hModel = trimOrDefault(props.getProperty("handoff.model"), "");
        String hEffort = trimOrDefault(props.getProperty("handoff.effort"), "");
        HandoffUpdatePolicy hUpdate = HandoffUpdatePolicy.parse(props.getProperty("handoff.update"));
        int maxBytes = parsePositiveInt(props.getProperty("handoff.maxBytes"), 12000, "handoff.maxBytes");
        int turns = parsePositiveInt(props.getProperty("chat.turns"), 6, "chat.turns");
        int cMaxBytes = parsePositiveInt(props.getProperty("chat.maxBytes"), 12000, "chat.maxBytes");
        long fotoMax = parsePositiveLong(props.getProperty("foto.maxBytes"), 200L * 1024L * 1024L, "foto.maxBytes");
        int verificarTimeout = parsePositiveInt(props.getProperty("verificar.timeoutSeg"), 600, "verificar.timeoutSeg");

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

        return new AppConfig(normalized, profile, model, effort, skill, skillWrite,
                models, efforts, noCustomInstructions, writeShellTools,
                timeoutSec, retries,
                hModel, hEffort, hUpdate, maxBytes, turns, cMaxBytes, fotoMax, verificarTimeout,
                Collections.unmodifiableMap(jdkMap), Collections.unmodifiableMap(agentCmdMap),
                trimOrDefault(props.getProperty("bench.lanzador"), ""),
                trimOrDefault(props.getProperty("gh.command"), "gh"),
                revisionProps(props));
    }

    /** Solo las claves revision.*: se leen al usarlas, y una mala solo molesta a la revisión, no al resto de las órdenes. */
    private static Properties revisionProps(Properties props) {
        Properties out = new Properties();
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith("revision.")) {
                out.setProperty(key, props.getProperty(key));
            }
        }
        return out;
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
            props.setProperty("handoff.update", handoffUpdatePolicy.wireName());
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

    public Path skillsDir() {
        return homeDir.resolve("skills");
    }

    public Path allocateRunDir(String repoId, String label) throws IOException {
        Path runsDir = runsDir(repoId);
        Files.createDirectories(runsDir);
        String safeLabel = (label == null || label.isBlank())
                ? "run"
                : label.replaceAll("[^a-zA-Z0-9._-]", "_");
        String base = RUN_TS.format(LocalDateTime.now()) + "-" + safeLabel;
        Path candidate = runsDir.resolve(base);
        int seq = 1;
        while (Files.exists(candidate)) {
            candidate = runsDir.resolve(base + "-" + seq);
            seq++;
        }
        Files.createDirectories(candidate);
        return candidate;
    }

    public static void writeStringAtomically(Path target, String content) throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String prefix = target.getFileName().toString() + "." + ProcessHandle.current().pid() + ".";
        Path tmp = Files.createTempFile(parent, prefix, ".tmp");
        try {
            Files.writeString(tmp, content == null ? "" : content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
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

    public Path arregloFile(String id) {
        return repoDir(id).resolve("arreglo.properties");
    }

    public Path ultimoFile(String id) {
        return repoDir(id).resolve("ultimo.json");
    }

    public Path revisionFile(String id) {
        return repoDir(id).resolve("revision.json");
    }

    /** Lanza IllegalArgumentException si alguna clave revision.* está mal escrita. */
    public RevisionSettings revision() {
        return RevisionSettings.from(revisionProps);
    }

    public Path escrituraLockFile(String id) {
        return repoDir(id).resolve("escritura.lock");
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

    public Path fotosDir(String id) {
        return repoDir(id).resolve("fotos");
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

    /** Los tests que escribio el modelo fuerte (A2a), una carpeta por tarea. */
    public Path benchStrongTestsDir(String benchName) {
        return benchDir(benchName).resolve("test-fuerte");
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

    /** Comando que arranca Ide para el banco (ficha y herramienta); vacio = el java y classpath del proceso. */
    public String benchLauncher() {
        return benchLauncher;
    }

    public String ghCommand() {
        return ghCommand == null || ghCommand.isBlank() ? "gh" : ghCommand;
    }

    public String agentCommandOverride(String agentName) {
        if (agentName == null || agentName.isBlank()) {
            return "";
        }
        return agentCommands.getOrDefault(agentName.trim().toLowerCase(java.util.Locale.ROOT), "");
    }

    public Map<String, String> jdks() {
        return jdks;
    }

    public String jdkPath(String version) {
        String normalized = normalizeJavaVersion(version);
        return normalized.isEmpty() ? "" : jdks.getOrDefault(normalized, "");
    }

    public static String normalizeJavaVersion(String raw) {
        return ide.nav.JavaLevelResolver.normalizeJavaVersion(raw);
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

    public String agentSkill() {
        return agentSkill;
    }

    public String agentSkillWrite() {
        return agentSkillWrite;
    }

    public List<String> agentModels() {
        return agentModels;
    }

    public List<String> agentEfforts() {
        return agentEfforts;
    }

    public boolean agentNoCustomInstructions() {
        return agentNoCustomInstructions;
    }

    public List<String> agentWriteShellTools() {
        return agentWriteShellTools;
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

    public HandoffUpdatePolicy handoffUpdatePolicy() {
        return handoffUpdatePolicy;
    }

    public String handoffUpdate() {
        return handoffUpdatePolicy.wireName();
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

    public long fotoMaxBytes() {
        return fotoMaxBytes;
    }

    public int verificarTimeoutSec() {
        return verificarTimeoutSec;
    }

    private static long parsePositiveLong(String raw, long fallback, String key) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        long parsed = Long.parseLong(raw.trim());
        if (parsed <= 0L) {
            throw new IllegalArgumentException(key + " debe ser > 0: " + raw);
        }
        return parsed;
    }

    private static List<String> parseCsvList(String raw, List<String> fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String t = part.trim();
            if (!t.isEmpty() && !out.contains(t)) {
                out.add(t);
            }
        }
        return out.isEmpty() ? fallback : Collections.unmodifiableList(out);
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
