package ide;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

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
        int retries) {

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
