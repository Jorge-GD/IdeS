package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class AgentRunner {

    private static final DateTimeFormatter RUN_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    public record RunResult(
            Path runDir,
            String stdout,
            String stderr,
            int exitCode,
            long durationMs,
            boolean timedOut,
            int attempts,
            boolean stdoutTruncated,
            long stdoutBytes) {}

    private final AppConfig config;

    public AgentRunner(AppConfig config) {
        this.config = config;
    }

    public RunResult execute(AgentInvocation invocation) throws IOException, InterruptedException {
        return execute(invocation, null, null, null);
    }

    public RunResult execute(AgentInvocation invocation, Consumer<Path> onRunDirAllocated)
            throws IOException, InterruptedException {
        return execute(invocation, onRunDirAllocated, null, null);
    }

    public RunResult execute(
            AgentInvocation invocation,
            Consumer<Path> onRunDirAllocated,
            Consumer<Process> onProcessStart,
            BooleanSupplier isCancelled)
            throws IOException, InterruptedException {
        List<String> command = invocation.buildCommandLine();
        int maxAttempts = 1 + Math.max(0, invocation.retries());
        RunResult lastResult = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (isCancelled != null && isCancelled.getAsBoolean()) {
                throw new InterruptedException("Ejecucion cancelada por el usuario");
            }
            lastResult = runOnce(invocation, command, attempt, maxAttempts, onRunDirAllocated, onProcessStart);
            if (!lastResult.timedOut() || (isCancelled != null && isCancelled.getAsBoolean())) {
                return lastResult;
            }
        }
        return lastResult;
    }

    private RunResult runOnce(
            AgentInvocation invocation,
            List<String> command,
            int attempt,
            int maxAttempts,
            Consumer<Path> onRunDirAllocated,
            Consumer<Process> onProcessStart) throws IOException, InterruptedException {
        Path runDir = allocateRunDir(invocation.repoId(), invocation.purpose(), attempt);
        Files.writeString(runDir.resolve("prompt.md"), invocation.prompt(), StandardCharsets.UTF_8);

        Path stdoutLog = runDir.resolve("stdout.log");
        if (!Files.exists(stdoutLog)) {
            Files.writeString(stdoutLog, "", StandardCharsets.UTF_8);
        }
        if (onRunDirAllocated != null) {
            onRunDirAllocated.accept(runDir);
        }

        if (invocation.ideOnPath()) {
            ToolLauncher.install(runDir, ToolLauncher.command(config), CommandLine.isWindows());
        }

        Path errorLog = runDir.resolve("error.txt");
        byte[] stdinBytes = invocation.profile().usesPromptArg()
                ? null
                : invocation.prompt().getBytes(StandardCharsets.UTF_8);
        ExternalProcess.Result res = ExternalProcess.run(new ExternalProcess.Options(
                command,
                invocation.workingDir(),
                env -> {
                    RepoConfig.applyJavaHome(env, invocation.javaHome());
                    AgentProfile.sanitizeEnvironment(env);
                    applyExtraEnv(env, invocation.extraEnv());
                    if (invocation.ideOnPath()) {
                        ToolLauncher.prependToPath(env, runDir);
                    }
                },
                stdinBytes,
                stdoutLog,
                errorLog,
                ExternalProcess.DEFAULT_MAX_MEMORY_BYTES,
                invocation.timeoutSec() * 1000L
        ), onProcessStart);

        String stderr = res.stderr();
        if (res.timedOut()) {
            String timeoutNote = "Tiempo limite vencido (" + invocation.timeoutSec() + " s) en intento "
                    + attempt + "/" + maxAttempts + ".";
            stderr = stderr.isBlank() ? timeoutNote : stderr + System.lineSeparator() + timeoutNote;
            String prefix = Files.exists(errorLog) && Files.size(errorLog) > 0 ? System.lineSeparator() : "";
            Files.writeString(errorLog, prefix + timeoutNote + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }

        if (Files.isRegularFile(stdoutLog)) {
            Files.copy(stdoutLog, runDir.resolve("salida.txt"), StandardCopyOption.REPLACE_EXISTING);
        } else {
            Files.writeString(runDir.resolve("salida.txt"), "", StandardCharsets.UTF_8);
        }
        if (!Files.exists(errorLog)) {
            Files.writeString(errorLog, "", StandardCharsets.UTF_8);
        }

        writeMeta(runDir.resolve("meta.properties"), command, res.exitCode(), res.durationMs(),
                res.timedOut(), attempt, invocation, res.stdoutBytes(), res.stdoutTruncated());

        return new RunResult(
                runDir,
                res.stdout(),
                stderr,
                res.exitCode(),
                res.durationMs(),
                res.timedOut(),
                attempt,
                res.stdoutTruncated(),
                res.stdoutBytes()
        );
    }

    public static void applyExtraEnv(Map<String, String> env, Map<String, String> extraEnv) {
        if (extraEnv == null || extraEnv.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> entry : extraEnv.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || value == null) {
                continue;
            }
            if ("JAVA_TOOL_OPTIONS".equals(key)) {
                String existing = env.get("JAVA_TOOL_OPTIONS");
                if (existing != null && !existing.isBlank()) {
                    env.put(key, existing.trim() + " " + value);
                    continue;
                }
            }
            env.put(key, value);
        }
    }

    private Path allocateRunDir(String repoId, String purpose, int attempt) throws IOException {
        return config.allocateRunDir(repoId, purpose + (attempt > 1 ? "-r" + attempt : ""));
    }

    private static void writeMeta(
            Path metaFile,
            List<String> command,
            int exitCode,
            long durationMs,
            boolean timedOut,
            int attempt,
            AgentInvocation invocation,
            long stdoutBytes,
            boolean stdoutTruncated) throws IOException {
        Properties meta = new Properties();
        meta.setProperty("command", String.join(" ", command));
        meta.setProperty("exitCode", Integer.toString(exitCode));
        meta.setProperty("durationMs", Long.toString(durationMs));
        meta.setProperty("timedOut", Boolean.toString(timedOut));
        meta.setProperty("attempt", Integer.toString(attempt));
        meta.setProperty("purpose", invocation.purpose());
        meta.setProperty("workingDir", invocation.workingDir().toString());
        meta.setProperty("stdoutBytes", Long.toString(stdoutBytes));
        meta.setProperty("stdoutTruncated", Boolean.toString(stdoutTruncated));
        try (var writer = Files.newBufferedWriter(metaFile, StandardCharsets.UTF_8)) {
            meta.store(writer, null);
        }
    }
}
