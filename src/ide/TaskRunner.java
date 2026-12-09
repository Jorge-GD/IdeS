package ide;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Ejecuta tareas y pasos compuestos aplicando el guardian de JVM, puertos, filtros y registro en runs/.
 */
public final class TaskRunner {

    public record RunHooks(
            Consumer<JvmLock.LockInfo> onLockWaiting,
            Consumer<String> onExternalMavenWaiting,
            Runnable onRunning,
            BiConsumer<Long, Integer> onProcessStarted) {
        public static final RunHooks NONE = new RunHooks(null, null, null, null);
    }

    public record RunOutcome(
            int exitCode,
            boolean timedOut,
            boolean lockRejected,
            String lockMessage,
            String stdout,
            String stderr,
            long durationMs) {}

    private static final DateTimeFormatter RUN_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final AppConfig config;
    private final TaskRegistry registry;

    public TaskRunner(AppConfig config, TaskRegistry registry) {
        this.config = config;
        this.registry = registry;
    }

    public int execute(
            RepoConfig repo,
            Map<String, TaskDefinition> catalog,
            String taskName,
            List<String> cliArgs,
            boolean noWait,
            boolean portAuto,
            BufferedReader in,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        return execute(repo, catalog, taskName, cliArgs, noWait, portAuto, in, out, err, RunHooks.NONE);
    }

    public int execute(
            RepoConfig repo,
            Map<String, TaskDefinition> catalog,
            String taskName,
            List<String> cliArgs,
            boolean noWait,
            boolean portAuto,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            RunHooks hooks) throws IOException, InterruptedException {
        return executeWithOutcome(repo, catalog, taskName, cliArgs, noWait, portAuto, in, out, err, hooks, 0)
                .exitCode();
    }

    public RunOutcome executeWithOutcome(
            RepoConfig repo,
            Map<String, TaskDefinition> catalog,
            String taskName,
            List<String> cliArgs,
            boolean noWait,
            boolean portAuto,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            RunHooks hooks,
            int timeoutSec) throws IOException, InterruptedException {
        RunHooks effectiveHooks = hooks == null ? RunHooks.NONE : hooks;
        return executeRecursive(
                repo, catalog, taskName, cliArgs, noWait, portAuto, in, out, err, effectiveHooks,
                new LinkedHashSet<>(), timeoutSec);
    }

    private RunOutcome executeRecursive(
            RepoConfig repo,
            Map<String, TaskDefinition> catalog,
            String taskName,
            List<String> cliArgs,
            boolean noWait,
            boolean portAuto,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            RunHooks hooks,
            Set<String> stack,
            int timeoutSec) throws IOException, InterruptedException {
        TaskDefinition task = catalog.get(taskName);
        if (task == null) {
            throw new IllegalArgumentException("Tarea desconocida '" + taskName + "' en repo '" + repo.id() + "'");
        }
        if (!stack.add(taskName)) {
            throw new IllegalArgumentException("Ciclo detectado en steps: " + taskName);
        }
        try {
            if (task.hasSteps()) {
                long t0 = System.nanoTime();
                StringBuilder allOut = new StringBuilder();
                StringBuilder allErr = new StringBuilder();
                for (String step : task.steps()) {
                    out.println("==> [" + repo.id() + "] paso: " + step);
                    out.flush();
                    RunOutcome sub = executeRecursive(
                            repo, catalog, step, cliArgs, noWait, portAuto, in, out, err, hooks, stack, timeoutSec);
                    allOut.append(sub.stdout());
                    allErr.append(sub.stderr());
                    if (sub.lockRejected() || sub.timedOut() || sub.exitCode() != 0) {
                        if (!sub.lockRejected() && !sub.timedOut()) {
                            err.println("Paso '" + step + "' falló con código " + sub.exitCode() + "; se detiene '" + taskName + "'.");
                        }
                        long dur = (System.nanoTime() - t0) / 1_000_000L;
                        return new RunOutcome(sub.exitCode(), sub.timedOut(), sub.lockRejected(),
                                sub.lockMessage(), allOut.toString(), allErr.toString(), dur);
                    }
                }
                long dur = (System.nanoTime() - t0) / 1_000_000L;
                return new RunOutcome(0, false, false, "", allOut.toString(), allErr.toString(), dur);
            }
            return executeLeaf(repo, task, cliArgs, noWait, portAuto, in, out, err, hooks, timeoutSec);
        } finally {
            stack.remove(taskName);
        }
    }

    private RunOutcome executeLeaf(
            RepoConfig repo,
            TaskDefinition task,
            List<String> cliArgs,
            boolean noWait,
            boolean portAuto,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            RunHooks hooks,
            int timeoutSec) throws IOException, InterruptedException {
        List<TaskRegistry.RunningTask> activeTasks = registry.listActive();
        Set<Long> managed = registry.managedPids(activeTasks);
        warnExternalJavaProcesses(managed, task.isBuild(), err);

        if (task.isBuild()) {
            StringBuilder lockMsg = new StringBuilder();
            PrintStream errCapture = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
            JvmLock.Handle lockHandle = acquireBuildLock(repo, task, noWait, hooks, new PrintStream(new OutputStream() {
                @Override
                public void write(int b) {
                    err.write(b);
                    lockMsg.append((char) b);
                }
                @Override
                public void write(byte[] b, int off, int len) {
                    err.write(b, off, len);
                    lockMsg.append(new String(b, off, len, StandardCharsets.UTF_8));
                }
            }, true, StandardCharsets.UTF_8));
            if (lockHandle == null) {
                return new RunOutcome(1, false, true, lockMsg.toString().trim(), "", lockMsg.toString(), 0L);
            }
            try (lockHandle) {
                if (!waitForExternalMavenBuilds(noWait, hooks, new PrintStream(new OutputStream() {
                    @Override
                    public void write(int b) {
                        err.write(b);
                        lockMsg.append((char) b);
                    }
                    @Override
                    public void write(byte[] b, int off, int len) {
                        err.write(b, off, len);
                        lockMsg.append(new String(b, off, len, StandardCharsets.UTF_8));
                    }
                }, true, StandardCharsets.UTF_8))) {
                    return new RunOutcome(1, false, true, lockMsg.toString().trim(), "", lockMsg.toString(), 0L);
                }
                if (hooks.onRunning() != null) {
                    hooks.onRunning().run();
                }
                return launchAndStream(repo, task, cliArgs, task.port(), hooks, out, err, timeoutSec);
            }
        }

        int effectivePort = task.port();
        if (task.isService()) {
            warnActiveServices(activeTasks, err);
            if (effectivePort > 0) {
                Integer chosen = resolveServicePort(effectivePort, activeTasks, portAuto, in, out, err);
                if (chosen == null) {
                    return new RunOutcome(1, false, false, "", "", "", 0L);
                }
                effectivePort = chosen;
            }
        }
        if (hooks.onRunning() != null) {
            hooks.onRunning().run();
        }
        return launchAndStream(repo, task, cliArgs, effectivePort, hooks, out, err, timeoutSec);
    }

    private void warnExternalJavaProcesses(Set<Long> managed, boolean isBuild, PrintStream err) {
        List<ProcessInspector.ExternalProcess> externals = ProcessInspector.listExternalJavaProcesses(managed);
        for (ProcessInspector.ExternalProcess proc : externals) {
            if (isBuild && proc.commandLine().contains(ProcessInspector.MAVEN_LAUNCHER)) {
                continue;
            }
            err.println("AVISO: Proceso Java ajeno detectado: PID " + proc.pid() + " — " + proc.commandLine());
        }
    }

    private JvmLock.Handle acquireBuildLock(
            RepoConfig repo,
            TaskDefinition task,
            boolean noWait,
            RunHooks hooks,
            PrintStream err) throws IOException, InterruptedException {
        String lastNotice = "";
        while (true) {
            JvmLock.AcquireAttempt attempt = JvmLock.tryAcquire(config.jvmLockFile(), repo.id(), task.name());
            if (attempt.recoveredStale() != null) {
                JvmLock.LockInfo stale = attempt.recoveredStale();
                err.println("AVISO: Recuperado candado jvm.lock obsoleto de PID muerto "
                        + stale.pid() + " (" + stale.repo() + ":" + stale.task() + ").");
            }
            if (attempt.handle() != null) {
                return attempt.handle();
            }
            JvmLock.LockInfo holder = attempt.holder();
            String holderDesc = holder.repo() + ":" + holder.task() + " (PID " + holder.pid() + ")";
            if (noWait) {
                err.println("Error: El candado de build (jvm.lock) está ocupado por " + holderDesc + ".");
                return null;
            }
            if (hooks.onLockWaiting() != null) {
                hooks.onLockWaiting().accept(holder);
            }
            if (!holderDesc.equals(lastNotice)) {
                err.println("Esperando candado de build (jvm.lock): ocupado por " + holderDesc + "...");
                err.flush();
                lastNotice = holderDesc;
            }
            Thread.sleep(150);
        }
    }

    private boolean waitForExternalMavenBuilds(boolean noWait, RunHooks hooks, PrintStream err)
            throws IOException, InterruptedException {
        Set<Long> warnedPids = new LinkedHashSet<>();
        long pollMs = 1000L;
        while (true) {
            Set<Long> managed = registry.managedPids(registry.listActive());
            List<ProcessInspector.ExternalProcess> builds = ProcessInspector.findExternalMavenBuilds(managed);
            if (builds.isEmpty()) {
                return true;
            }
            if (noWait) {
                ProcessInspector.ExternalProcess first = builds.get(0);
                err.println("Error: Hay un build de Maven externo en curso: PID "
                        + first.pid() + " — " + first.commandLine());
                return false;
            }
            if (hooks.onExternalMavenWaiting() != null) {
                ProcessInspector.ExternalProcess first = builds.get(0);
                hooks.onExternalMavenWaiting().accept(
                        "Build de Maven externo PID " + first.pid() + " — " + first.commandLine());
            }
            for (ProcessInspector.ExternalProcess b : builds) {
                if (warnedPids.add(b.pid())) {
                    err.println("Esperando a que termine build de Maven externo: PID "
                            + b.pid() + " — " + b.commandLine() + "...");
                    err.flush();
                }
            }
            Thread.sleep(pollMs);
            pollMs = 2000L;
        }
    }

    private void warnActiveServices(List<TaskRegistry.RunningTask> activeTasks, PrintStream err) {
        List<TaskRegistry.RunningTask> services = activeTasks.stream()
                .filter(t -> "service".equals(t.kind()))
                .toList();
        if (services.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("AVISO: Hay ").append(services.size()).append(" servicio(s) ya levantado(s): ");
        for (int i = 0; i < services.size(); i++) {
            TaskRegistry.RunningTask s = services.get(i);
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(s.repo()).append(':').append(s.task())
                    .append(" (PID ").append(s.pid())
                    .append(", puerto ").append(s.port() > 0 ? s.port() : "?")
                    .append(')');
        }
        err.println(sb);
    }

    private Integer resolveServicePort(
            int requestedPort,
            List<TaskRegistry.RunningTask> activeTasks,
            boolean portAuto,
            BufferedReader in,
            PrintStream out,
            PrintStream err) throws IOException {
        PortInspector.PortOccupancy occ = PortInspector.inspect(requestedPort, activeTasks);
        if (!occ.occupied()) {
            return requestedPort;
        }
        int nextPort = PortInspector.findNextFreePort(requestedPort, activeTasks);
        String owner;
        if (occ.ideTask() != null) {
            TaskRegistry.RunningTask t = occ.ideTask();
            owner = t.repo() + ":" + t.task() + " (PID " + t.pid() + ")";
        } else if (occ.externalPid() > 0) {
            owner = "proceso externo PID " + occ.externalPid()
                    + (occ.externalCommand().isBlank() ? "" : " (" + occ.externalCommand() + ")");
        } else {
            owner = "otro proceso del sistema";
        }
        err.println("AVISO: El puerto " + requestedPort + " está ocupado por " + owner
                + ". Siguiente puerto libre propuesto: " + nextPort + ".");
        if (portAuto) {
            err.println("Usando automáticamente el puerto " + nextPort + " (--port-auto).");
            return nextPort;
        }
        out.print("¿Usar el puerto " + nextPort + "? [s/N] ");
        out.flush();
        String answer = in.readLine();
        String norm = answer == null ? "" : answer.trim().toLowerCase(Locale.ROOT);
        if ("s".equals(norm) || "si".equals(norm) || "sí".equals(norm)) {
            return nextPort;
        }
        err.println("Ejecución cancelada: puerto " + requestedPort + " ocupado.");
        return null;
    }

    private RunOutcome launchAndStream(
            RepoConfig repo,
            TaskDefinition task,
            List<String> cliArgs,
            int effectivePort,
            RunHooks hooks,
            PrintStream out,
            PrintStream err,
            int timeoutSec) throws IOException, InterruptedException {
        Path workDir = task.dir().isBlank()
                ? repo.path()
                : repo.path().resolve(task.dir()).toAbsolutePath().normalize();
        if (!Files.isDirectory(workDir)) {
            throw new IllegalArgumentException("El directorio de la tarea '" + task.name() + "' no existe: " + workDir);
        }

        List<String> substituted = CommandLine.substitute(
                CommandLine.splitArgs(task.cmd()),
                cliArgs,
                task.defaultArgs(),
                effectivePort
        );
        List<String> finalCommand = CommandLine.prepareForExecution(substituted, cliArgs);

        Path runDir = allocateTaskRunDir(repo.id(), task.name());
        ProcessBuilder pb = new ProcessBuilder(finalCommand);
        pb.directory(workDir.toFile());
        RepoConfig.applyJavaHome(pb.environment(), repo.javaHome());
        pb.environment().putAll(task.env());

        Instant startedAt = Instant.now();
        long startNs = System.nanoTime();
        Process proc = pb.start();
        TaskRegistry.RunningTask registered = registry.register(
                repo.id(),
                task.name(),
                task.kind(),
                proc.pid(),
                ProcessHandle.current().pid(),
                effectivePort,
                startedAt,
                String.join(" ", finalCommand)
        );
        if (hooks.onProcessStarted() != null) {
            hooks.onProcessStarted().accept(proc.pid(), effectivePort);
        }

        Process filterProc = null;
        int exitCode = 1;
        boolean timedOut = false;
        BoundedCapture capOut = new BoundedCapture();
        BoundedCapture capErr = new BoundedCapture();
        PrintStream outTee = new PrintStream(new OutputStream() {
            @Override public void write(int b) { out.write(b); capOut.write(b); }
            @Override public void write(byte[] b, int off, int len) { out.write(b, off, len); capOut.write(b, off, len); }
        }, true, StandardCharsets.UTF_8);
        PrintStream errTee = new PrintStream(new OutputStream() {
            @Override public void write(int b) { err.write(b); capErr.write(b); }
            @Override public void write(byte[] b, int off, int len) { err.write(b, off, len); capErr.write(b, off, len); }
        }, true, StandardCharsets.UTF_8);
        long durationMs = 0L;
        try (OutputStream rawOutFile = Files.newOutputStream(runDir.resolve("salida.txt"));
             OutputStream rawErrFile = Files.newOutputStream(runDir.resolve("error.txt"))) {
            if (task.filter().isBlank()) {
                Thread tOut = Thread.startVirtualThread(() -> teeStream(proc.getInputStream(), rawOutFile, outTee));
                Thread tErr = Thread.startVirtualThread(() -> teeStream(proc.getErrorStream(), rawErrFile, errTee));
                if (timeoutSec > 0) {
                    if (!proc.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                        timedOut = true;
                        ProcessTree.kill(proc);
                        exitCode = 1;
                    } else {
                        exitCode = proc.exitValue();
                    }
                } else {
                    exitCode = proc.waitFor();
                }
                tOut.join(2000);
                tErr.join(2000);
            } else {
                List<String> filterCmd = CommandLine.prepareForExecution(CommandLine.splitArgs(task.filter()), List.of());
                ProcessBuilder fpb = new ProcessBuilder(filterCmd);
                fpb.directory(workDir.toFile());
                RepoConfig.applyJavaHome(fpb.environment(), repo.javaHome());
                filterProc = fpb.start();
                Process activeFilter = filterProc;

                Thread tOut = Thread.startVirtualThread(() ->
                        pipeWithFullLog(proc.getInputStream(), rawOutFile, activeFilter.getOutputStream()));
                Thread tErr = Thread.startVirtualThread(() -> teeStream(proc.getErrorStream(), rawErrFile, errTee));
                Thread tFilterOut = Thread.startVirtualThread(() -> forwardStream(activeFilter.getInputStream(), outTee));
                Thread tFilterErr = Thread.startVirtualThread(() -> forwardStream(activeFilter.getErrorStream(), errTee));

                if (timeoutSec > 0) {
                    if (!proc.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                        timedOut = true;
                        ProcessTree.kill(proc);
                        exitCode = 1;
                    } else {
                        exitCode = proc.exitValue();
                    }
                } else {
                    exitCode = proc.waitFor();
                }
                tOut.join(2000);
                tErr.join(2000);
                filterProc.waitFor(10, TimeUnit.SECONDS);
                tFilterOut.join(2000);
                tFilterErr.join(2000);
            }
        } finally {
            registry.unregister(registered);
            if (proc.isAlive()) {
                ProcessTree.kill(proc);
            }
            if (filterProc != null && filterProc.isAlive()) {
                ProcessTree.kill(filterProc);
            }
            durationMs = (System.nanoTime() - startNs) / 1_000_000L;
            writeTaskMeta(runDir.resolve("meta.properties"), finalCommand, exitCode, durationMs,
                    task, effectivePort, workDir);
        }
        return new RunOutcome(
                exitCode,
                timedOut,
                false,
                "",
                capOut.text(),
                capErr.text(),
                durationMs);
    }

    private Path allocateTaskRunDir(String repoId, String taskName) throws IOException {
        String safeName = taskName.replaceAll("[^a-zA-Z0-9._-]", "_");
        return config.allocateRunDir(repoId, "task-" + safeName);
    }

    private static void teeStream(InputStream src, OutputStream logFile, PrintStream live) {
        byte[] buf = new byte[4096];
        try {
            int n;
            while ((n = src.read(buf)) >= 0) {
                if (n > 0) {
                    logFile.write(buf, 0, n);
                    logFile.flush();
                    live.write(buf, 0, n);
                    live.flush();
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static void pipeWithFullLog(InputStream src, OutputStream logFile, OutputStream filterStdin) {
        byte[] buf = new byte[4096];
        boolean filterAlive = true;
        try {
            int n;
            while ((n = src.read(buf)) >= 0) {
                if (n > 0) {
                    logFile.write(buf, 0, n);
                    logFile.flush();
                    if (filterAlive) {
                        try {
                            filterStdin.write(buf, 0, n);
                            filterStdin.flush();
                        } catch (IOException brokenPipe) {
                            filterAlive = false;
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        } finally {
            try {
                filterStdin.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void forwardStream(InputStream src, PrintStream dst) {
        byte[] buf = new byte[4096];
        try {
            int n;
            while ((n = src.read(buf)) >= 0) {
                if (n > 0) {
                    dst.write(buf, 0, n);
                    dst.flush();
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static void writeTaskMeta(
            Path metaFile,
            List<String> command,
            int exitCode,
            long durationMs,
            TaskDefinition task,
            int port,
            Path workDir) throws IOException {
        Properties meta = new Properties();
        meta.setProperty("command", String.join(" ", command));
        meta.setProperty("exitCode", Integer.toString(exitCode));
        meta.setProperty("durationMs", Long.toString(durationMs));
        meta.setProperty("purpose", "task-" + task.name());
        meta.setProperty("task", task.name());
        meta.setProperty("kind", task.kind());
        meta.setProperty("port", Integer.toString(port));
        meta.setProperty("workingDir", workDir.toString());
        if (!task.filter().isBlank()) {
            meta.setProperty("filter", task.filter());
        }
        try (var writer = Files.newBufferedWriter(metaFile, StandardCharsets.UTF_8)) {
            meta.store(writer, null);
        }
    }
}
