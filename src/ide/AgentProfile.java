package ide;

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
        String agentFlag) {

    public static final String DEFAULT_COMMAND = "copilot";
    public static final String DEFAULT_BASE_ARGS = "-s --no-ask-user --no-auto-update";
    public static final String DEFAULT_READONLY_ARGS =
            "--deny-tool=write --deny-tool=shell --deny-tool=memory --deny-tool=url --disable-builtin-mcps";
    public static final String DEFAULT_WRITE_ARGS = "--allow-tool=write";
    public static final String DEFAULT_MODEL_FLAG = "--model";
    public static final String DEFAULT_EFFORT_FLAG = "--reasoning-effort";
    public static final String DEFAULT_AGENT_FLAG = "--agent";

    public static final List<String> DROPPED_ENV_VARS = List.of(
            "COPILOT_ALLOW_ALL",
            "COPILOT_SKILLS_DIRS",
            "COPILOT_CUSTOM_INSTRUCTIONS_DIRS"
    );
    public static final Map<String, String> FORCED_ENV_VARS = Map.of(
            "COPILOT_AUTO_UPDATE", "false"
    );

    public static List<String> splitArgs(String raw) {
        return CommandLine.splitArgs(raw);
    }

    /**
     * Devuelve una copia del perfil sustituyendo el modo silencioso (-s) por salida JSONL
     * (--output-format json) para poder extraer métricas de uso y créditos.
     */
    public AgentProfile withJsonOutput() {
        List<String> tokens = CommandLine.splitArgs(baseArgs);
        List<String> out = new ArrayList<>(tokens.size() + 2);
        boolean hasOutputFormat = false;
        for (int i = 0; i < tokens.size(); i++) {
            String tok = tokens.get(i);
            if ("-s".equals(tok) || "--silent".equals(tok)) {
                continue;
            }
            if ("--output-format".equals(tok)) {
                hasOutputFormat = true;
                out.add(tok);
                if (i + 1 < tokens.size()) {
                    out.add(tokens.get(++i));
                }
                continue;
            }
            if (tok.startsWith("--output-format=")) {
                hasOutputFormat = true;
            }
            out.add(tok);
        }
        if (!hasOutputFormat) {
            out.add("--output-format");
            out.add("json");
        }
        return new AgentProfile(command, String.join(" ", out), readonlyArgs, writeArgs,
                modelFlag, effortFlag, agentFlag);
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
