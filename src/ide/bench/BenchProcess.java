package ide.bench;

import ide.AgentRunner;
import ide.CommandLine;
import ide.ExternalProcess;
import ide.RepoConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Corre un comando (oraculo o suite) dentro de un worktree del banco, con el JAVA_HOME del repo.
 */
final class BenchProcess {

    private BenchProcess() {}

    static Path execDir(Path worktreeDir, String dir) {
        Path execDir = (dir == null || dir.isBlank())
                ? worktreeDir
                : worktreeDir.resolve(dir).toAbsolutePath().normalize();
        if (!Files.isDirectory(execDir)) {
            throw new IllegalArgumentException("El directorio del oráculo no existe en el worktree: " + dir);
        }
        return execDir;
    }

    static ExternalProcess.Result run(
            Path worktreeDir, String javaHome, String dir, List<String> tokens, int timeoutSec)
            throws IOException, InterruptedException {
        return run(worktreeDir, javaHome, dir, tokens, timeoutSec, Map.of());
    }

    static ExternalProcess.Result run(
            Path worktreeDir,
            String javaHome,
            String dir,
            List<String> tokens,
            int timeoutSec,
            Map<String, String> extraEnv)
            throws IOException, InterruptedException {
        List<String> finalCmd = CommandLine.prepareForExecution(tokens, List.of());
        return ExternalProcess.run(new ExternalProcess.Options(
                finalCmd,
                execDir(worktreeDir, dir),
                env -> {
                    RepoConfig.applyJavaHome(env, javaHome);
                    AgentRunner.applyExtraEnv(env, extraEnv);
                },
                null,
                null,
                null,
                ExternalProcess.DEFAULT_MAX_MEMORY_BYTES,
                timeoutSec * 1000L));
    }
}
