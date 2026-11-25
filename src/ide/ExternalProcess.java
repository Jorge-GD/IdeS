package ide;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Ejecuta un proceso externo leyendo stdout y stderr en paralelo en hilos virtuales,
 * aplicando timeout real sobre el arbol de procesos y limitando lo retenido en memoria.
 */
public final class ExternalProcess {

    public static final int DEFAULT_MAX_MEMORY_BYTES = 2 * 1024 * 1024;

    public record Result(
            int exitCode,
            String stdout,
            String stderr,
            long durationMs,
            boolean timedOut,
            boolean stdoutTruncated,
            boolean stderrTruncated,
            long stdoutBytes,
            long stderrBytes) {}

    public record Options(
            List<String> command,
            Path workingDir,
            Consumer<Map<String, String>> envCustomizer,
            byte[] stdinBytes,
            Path stdoutFile,
            Path stderrFile,
            int maxMemoryBytes,
            long timeoutMs) {}

    private ExternalProcess() {}

    public static Result run(List<String> command, Path workingDir, long timeoutMs)
            throws IOException, InterruptedException {
        return run(new Options(
                command,
                workingDir,
                null,
                null,
                null,
                null,
                DEFAULT_MAX_MEMORY_BYTES,
                timeoutMs
        ));
    }

    public static Result run(Options opts) throws IOException, InterruptedException {
        return run(opts, null);
    }

    public static Result run(Options opts, Consumer<Process> onStart) throws IOException, InterruptedException {
        if (opts == null) {
            throw new IllegalArgumentException("Las opciones del proceso externo no pueden ser null");
        }
        if (opts.command() == null || opts.command().isEmpty()) {
            throw new IllegalArgumentException("El comando externo está vacío");
        }
        if (opts.timeoutMs() <= 0) {
            throw new IllegalArgumentException("timeoutMs debe ser > 0: " + opts.timeoutMs());
        }
        int memLimit = opts.maxMemoryBytes() > 0 ? opts.maxMemoryBytes() : DEFAULT_MAX_MEMORY_BYTES;

        ProcessBuilder pb = new ProcessBuilder(opts.command());
        if (opts.workingDir() != null && Files.isDirectory(opts.workingDir())) {
            pb.directory(opts.workingDir().toFile());
        }
        if (opts.envCustomizer() != null) {
            opts.envCustomizer().accept(pb.environment());
        }

        long startNs = System.nanoTime();
        Process process = pb.start();
        if (onStart != null) {
            onStart.accept(process);
        }

        Thread stdinWriter = Thread.startVirtualThread(() -> {
            try (OutputStream out = process.getOutputStream()) {
                if (opts.stdinBytes() != null && opts.stdinBytes().length > 0) {
                    out.write(opts.stdinBytes());
                    out.flush();
                }
            } catch (IOException ignored) {
            }
        });

        StreamCollector stdoutCollector = new StreamCollector(process.getInputStream(), opts.stdoutFile(), memLimit);
        StreamCollector stderrCollector = new StreamCollector(process.getErrorStream(), opts.stderrFile(), memLimit);
        Thread stdoutReader = Thread.startVirtualThread(stdoutCollector);
        Thread stderrReader = Thread.startVirtualThread(stderrCollector);

        boolean finished;
        try {
            finished = process.waitFor(opts.timeoutMs(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            ProcessTree.kill(process);
            try {
                stdinWriter.join(1000);
                stdoutReader.join(1000);
                stderrReader.join(1000);
            } catch (InterruptedException ignored) {
            }
            Thread.currentThread().interrupt();
            throw e;
        }
        boolean timedOut = !finished;
        if (timedOut) {
            ProcessTree.kill(process);
        }

        stdinWriter.join(2000);
        stdoutReader.join(2000);
        stderrReader.join(2000);

        long durationMs = (System.nanoTime() - startNs) / 1_000_000L;
        int exitCode = timedOut ? 124 : process.exitValue();
        return new Result(
                exitCode,
                stdoutCollector.text(),
                stderrCollector.text(),
                durationMs,
                timedOut,
                stdoutCollector.truncated(),
                stderrCollector.truncated(),
                stdoutCollector.totalBytes(),
                stderrCollector.totalBytes()
        );
    }

    private static final class StreamCollector implements Runnable {
        private final InputStream in;
        private final Path targetFile;
        private final int maxMemoryBytes;
        private final ByteArrayOutputStream memory = new ByteArrayOutputStream();
        private volatile boolean truncated;
        private volatile long totalBytes;

        StreamCollector(InputStream in, Path targetFile, int maxMemoryBytes) {
            this.in = in;
            this.targetFile = targetFile;
            this.maxMemoryBytes = maxMemoryBytes;
        }

        @Override
        public void run() {
            byte[] buf = new byte[8192];
            try (OutputStream fileOut = openFileOut(targetFile)) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n == 0) {
                        continue;
                    }
                    totalBytes += n;
                    if (fileOut != null) {
                        fileOut.write(buf, 0, n);
                        fileOut.flush();
                    }
                    int remaining = maxMemoryBytes - memory.size();
                    if (remaining > 0) {
                        int toCopy = Math.min(n, remaining);
                        memory.write(buf, 0, toCopy);
                        if (toCopy < n) {
                            truncated = true;
                        }
                    } else {
                        truncated = true;
                    }
                }
            } catch (IOException ignored) {
            }
        }

        String text() {
            return memory.toString(StandardCharsets.UTF_8);
        }

        boolean truncated() {
            return truncated;
        }

        long totalBytes() {
            return totalBytes;
        }

        private static OutputStream openFileOut(Path target) throws IOException {
            if (target == null) {
                return null;
            }
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            return Files.newOutputStream(target);
        }
    }
}
