package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Lanzador `ide` que el banco pone en el PATH del agente para que pueda llamar a `ide mapa`.
 * Arranca el mismo java y classpath del proceso que lo escribe.
 */
public final class ToolLauncher {

    private ToolLauncher() {}

    /** Comando que arranca Ide: bench.lanzador si esta en la config; si no, el java y classpath del proceso. */
    public static List<String> command(AppConfig config) {
        String override = config.benchLauncher();
        if (!override.isBlank()) {
            return CommandLine.splitCommand(override);
        }
        return List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                "ide.Ide");
    }

    public static Path install(Path dir, List<String> command, boolean windows) throws IOException {
        Files.createDirectories(dir);
        if (windows) {
            Path file = dir.resolve("ide.cmd");
            StringBuilder sb = new StringBuilder("@echo off\r\n");
            for (String token : command) {
                sb.append('"').append(token).append("\" ");
            }
            sb.append("%*\r\n");
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
            return file;
        }
        Path file = dir.resolve("ide");
        StringBuilder sb = new StringBuilder("#!/bin/sh\nexec");
        for (String token : command) {
            sb.append(" '").append(token.replace("'", "'\\''")).append('\'');
        }
        sb.append(" \"$@\"\n");
        Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
        if (!file.toFile().setExecutable(true, false)) {
            throw new IOException("No se pudo marcar como ejecutable " + file);
        }
        return file;
    }

    public static void prependToPath(Map<String, String> env, Path dir) {
        String current = env.get("PATH");
        String entry = dir.toString();
        env.put("PATH", current == null || current.isEmpty() ? entry : entry + java.io.File.pathSeparator + current);
    }
}
