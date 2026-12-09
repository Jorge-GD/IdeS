package ide;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public record AgentProfile(
        String command,
        String baseArgs,
        String readonlyArgs,
        String writeArgs,
        String modelFlag,
        String effortFlag,
        String agentFlag,
        String promptFlag) {

    public static final int MAX_PROMPT_ARG_BYTES = 100 * 1024;
    public static final String CLAUDE_SANDBOX_SETTINGS_JSON =
            "{\"sandbox\":{\"enabled\":true,\"autoAllowBashIfSandboxed\":true}}\n";
    public static final String DEFAULT_COMMAND = "copilot";
    public static final String DEFAULT_BASE_ARGS = "-s --no-ask-user --no-auto-update";
    public static final String DEFAULT_READONLY_ARGS =
            "--deny-tool=write --deny-tool=shell --deny-tool=memory --deny-tool=url --disable-builtin-mcps";
    public static final List<String> DENIED_AGENT_COMMANDS = List.of(
            "git push",
            "ide commit",
            "ide push",
            "ide pr"
    );
    public static final String DEFAULT_WRITE_ARGS =
            "--allow-tool=write --disable-builtin-mcps"
                    + " \"--deny-tool=shell(git push)\""
                    + " \"--deny-tool=shell(ide commit)\""
                    + " \"--deny-tool=shell(ide push)\""
                    + " \"--deny-tool=shell(ide pr)\"";
    public static final String DEFAULT_MODEL_FLAG = "--model";
    public static final String DEFAULT_EFFORT_FLAG = "--reasoning-effort";
    public static final String DEFAULT_AGENT_FLAG = "--agent";

    public AgentProfile {
        promptFlag = promptFlag == null ? "" : promptFlag.trim();
    }

    public AgentProfile(
            String command,
            String baseArgs,
            String readonlyArgs,
            String writeArgs,
            String modelFlag,
            String effortFlag,
            String agentFlag) {
        this(command, baseArgs, readonlyArgs, writeArgs, modelFlag, effortFlag, agentFlag, "");
    }

    public static AgentProfile named(String name) {
        return named(name, null);
    }

    public static AgentProfile named(String name, Path claudeSettingsFile) {
        String norm = name == null ? "" : name.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (norm) {
            case "", "copilot" -> new AgentProfile(
                    DEFAULT_COMMAND,
                    DEFAULT_BASE_ARGS,
                    DEFAULT_READONLY_ARGS,
                    DEFAULT_WRITE_ARGS,
                    DEFAULT_MODEL_FLAG,
                    DEFAULT_EFFORT_FLAG,
                    DEFAULT_AGENT_FLAG,
                    ""
            );
            case "claude" -> {
                Path effectiveSettings = claudeSettingsFile != null
                        ? claudeSettingsFile.toAbsolutePath().normalize()
                        : AppConfig.resolveHomeDir().resolve("claude-sandbox.json").toAbsolutePath().normalize();
                String settingsPath = effectiveSettings.toString();
                if (settingsPath.indexOf('"') >= 0) {
                    throw new IllegalArgumentException(
                            "La ruta de settings de claude no puede contener comillas: " + settingsPath);
                }
                yield new AgentProfile(
                        "claude",
                        "-p --safe-mode --output-format json --no-session-persistence",
                        "--permission-mode plan",
                        "--permission-prompts none --settings \"" + settingsPath + "\"",
                        "--model",
                        "",
                        "",
                        ""
                );
            }
            case "agy" -> new AgentProfile(
                    "agy",
                    "--disable-slash-commands --output-format json",
                    "--mode plan",
                    "--dangerously-skip-permissions --sandbox",
                    "--model",
                    "",
                    "",
                    "-p"
            );
            default -> throw new IllegalArgumentException(
                    "Agente desconocido (use copilot|claude|agy): " + name);
        };
    }

    public boolean usesPromptArg() {
        return promptFlag != null && !promptFlag.isBlank();
    }

    public AgentProfile withCommand(String newCommand) {
        return new AgentProfile(newCommand, baseArgs, readonlyArgs, writeArgs,
                modelFlag, effortFlag, agentFlag, promptFlag);
    }

    public AgentProfile withCopilotOptions(boolean noCustomInstructions, List<String> writeShellTools) {
        String nextBase = baseArgs == null ? "" : baseArgs;
        if (noCustomInstructions && !CommandLine.splitArgs(nextBase).contains("--no-custom-instructions")) {
            nextBase = nextBase.isBlank() ? "--no-custom-instructions" : nextBase + " --no-custom-instructions";
        }
        String nextWrite = writeArgs == null ? "" : writeArgs;
        if (writeShellTools != null && !writeShellTools.isEmpty()) {
            List<String> existing = CommandLine.splitArgs(nextWrite);
            StringBuilder sb = new StringBuilder(nextWrite);
            for (String rawTool : writeShellTools) {
                if (rawTool == null || rawTool.isBlank()) {
                    continue;
                }
                String tool = rawTool.trim();
                if (!tool.matches("[a-zA-Z0-9._-]+")) {
                    throw new IllegalArgumentException("Herramienta shell invalida en agent.writeShellTools: '" + rawTool + "'");
                }
                String flag = "--allow-tool=shell(" + tool + ")";
                if (!existing.contains(flag)) {
                    if (!sb.isEmpty()) {
                        sb.append(' ');
                    }
                    sb.append(flag);
                }
            }
            nextWrite = sb.toString();
        }
        return new AgentProfile(command, nextBase, readonlyArgs, nextWrite,
                modelFlag, effortFlag, agentFlag, promptFlag);
    }

    public static final List<String> DROPPED_ENV_VARS = List.of(
            "COPILOT_ALLOW_ALL",
            "COPILOT_SKILLS_DIRS",
            "COPILOT_CUSTOM_INSTRUCTIONS_DIRS",
            "IDEFALSO_TOKEN"
    );
    public static final Map<String, String> FORCED_ENV_VARS = Map.of(
            "COPILOT_AUTO_UPDATE", "false",
            "IDEFALSO_AGENTE", "1"
    );

    /**
     * Devuelve una copia del perfil sustituyendo el modo silencioso (-s) por salida JSONL
     * (--output-format json) cuando el perfil aun no declara --output-format.
     */
    public AgentProfile withJsonOutput() {
        List<String> tokens = CommandLine.splitArgs(baseArgs);
        for (String tok : tokens) {
            if ("--output-format".equals(tok) || tok.startsWith("--output-format=")) {
                return this;
            }
        }
        List<String> out = new ArrayList<>(tokens.size() + 2);
        for (String tok : tokens) {
            if ("-s".equals(tok) || "--silent".equals(tok)) {
                continue;
            }
            out.add(tok);
        }
        out.add("--output-format");
        out.add("json");
        return new AgentProfile(command, String.join(" ", out), readonlyArgs, writeArgs,
                modelFlag, effortFlag, agentFlag, promptFlag);
    }

    /**
     * Limpia variables del entorno padre que ampliarian permisos o cambiarian instrucciones/actualizaciones
     * de Copilot sin pasar por config.properties.
     */
    public static void sanitizeEnvironment(Map<String, String> env) {
        if (env == null) {
            return;
        }
        List<String> keys = new ArrayList<>(env.keySet());
        for (String key : keys) {
            for (String dropped : DROPPED_ENV_VARS) {
                if (key.equalsIgnoreCase(dropped)) {
                    env.remove(key);
                }
            }
            for (String forced : FORCED_ENV_VARS.keySet()) {
                if (key.equalsIgnoreCase(forced)) {
                    env.remove(key);
                }
            }
        }
        env.putAll(FORCED_ENV_VARS);
    }
}
