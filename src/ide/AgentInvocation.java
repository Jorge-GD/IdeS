package ide;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public record AgentInvocation(
        String repoId,
        String purpose,
        String prompt,
        Path workingDir,
        String javaHome,
        AgentProfile profile,
        String model,
        String effort,
        String agent,
        boolean writeAllowed,
        int timeoutSec,
        int retries,
        boolean ideOnPath,
        Map<String, String> extraEnv) {

    public AgentInvocation {
        extraEnv = extraEnv == null ? Map.of() : Map.copyOf(extraEnv);
    }

    public AgentInvocation(
            String repoId,
            String purpose,
            String prompt,
            Path workingDir,
            String javaHome,
            AgentProfile profile,
            String model,
            String effort,
            String agent,
            boolean writeAllowed,
            int timeoutSec,
            int retries,
            boolean ideOnPath) {
        this(repoId, purpose, prompt, workingDir, javaHome, profile, model, effort, agent,
                writeAllowed, timeoutSec, retries, ideOnPath, Map.of());
    }

    public AgentInvocation(
            String repoId,
            String purpose,
            String prompt,
            Path workingDir,
            String javaHome,
            AgentProfile profile,
            String model,
            String effort,
            String agent,
            boolean writeAllowed,
            int timeoutSec,
            int retries) {
        this(repoId, purpose, prompt, workingDir, javaHome, profile, model, effort, agent,
                writeAllowed, timeoutSec, retries, false, Map.of());
    }

    public List<String> buildCommandLine() {
        List<String> baseTokens = CommandLine.splitCommand(profile.command());
        if (baseTokens.isEmpty()) {
            throw new IllegalArgumentException("agent.command está vacío");
        }

        List<String> rawCmd = new ArrayList<>(baseTokens);
        rawCmd.addAll(CommandLine.splitArgs(profile.baseArgs()));

        String modeArgs = writeAllowed ? profile.writeArgs() : profile.readonlyArgs();
        rawCmd.addAll(CommandLine.splitArgs(modeArgs));

        List<String> userValues = new ArrayList<>();
        appendFlagIfPresent(rawCmd, userValues, profile.modelFlag(), model);
        appendFlagIfPresent(rawCmd, userValues, profile.effortFlag(), effort);
        appendFlagIfPresent(rawCmd, userValues, profile.agentFlag(), agent);
        if (profile.usesPromptArg()) {
            String effectivePrompt = prompt == null ? "" : prompt;
            int promptBytes = effectivePrompt.getBytes(StandardCharsets.UTF_8).length;
            if (promptBytes > AgentProfile.MAX_PROMPT_ARG_BYTES) {
                throw new IllegalArgumentException(
                        "El prompt (" + promptBytes + " B) supera el limite de 100 KB ("
                                + AgentProfile.MAX_PROMPT_ARG_BYTES + " B) para pasarlo por argumento ("
                                + profile.promptFlag() + ")");
            }
            rawCmd.add(profile.promptFlag());
            rawCmd.add(effectivePrompt);
        }
        return CommandLine.prepareForExecution(rawCmd, userValues);
    }

    private static void appendFlagIfPresent(List<String> cmd, List<String> userValues, String flag, String value) {
        if (flag == null || flag.isBlank() || value == null || value.isBlank()) {
            return;
        }
        String trimmedFlag = flag.trim();
        String trimmedValue = value.trim();
        userValues.add(trimmedValue);
        if (trimmedFlag.endsWith("=")) {
            cmd.add(trimmedFlag + trimmedValue);
        } else {
            cmd.add(trimmedFlag);
            cmd.add(trimmedValue);
        }
    }
}
