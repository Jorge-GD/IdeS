package ide.server;

import ide.AppConfig;
import ide.JvmLock;
import ide.PortInspector;
import ide.ProcessInspector;
import ide.ProcessTree;
import ide.RepoConfig;
import ide.TaskCatalog;
import ide.TaskDefinition;
import ide.TaskRegistry;
import ide.TaskRunner;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Orquesta ejecuciones asincronas de tareas sobre TaskRunner/JvmLock, lectura incremental de logs,
 * parada de procesos y consulta del estado del guardian y puertos.
 */
public final class TaskSessionManager {

    private static final int MAX_RETAINED_RUNS = 50;

    public record TaskLaunch(
            String runId,
            String repoId,
            String task,
            String kind,
            String status,
            boolean queued,
            String message,
            String lockHolder) {}

    public record TaskOutputSnapshot(
            String runId,
            String repoId,
            String task,
            String kind,
            String status,
            boolean done,
            boolean queued,
            long pid,
            int port,
            int exitCode,
            String message,
            LogTailReader.Chunk chunk) {}

    public record QueuedBuild(
            String runId,
            String repo,
            String task,
            String waitingFor) {}

    public record GuardianStatus(
            Optional<JvmLock.LockInfo> lock,
            List<QueuedBuild> queue,
            List<TaskRegistry.RunningTask> runningTasks,
            List<TaskRegistry.RunningTask> services,
            List<ProcessInspector.ExternalProcess> externalMavenBuilds,
            List<ProcessInspector.ExternalProcess> externalJavaProcesses) {}

    public record PortCheckResult(
            int port,
            boolean occupied,
            String ownerType,
            String owner,
            long pid,
            int proposedPort) {}

    public record StopResult(boolean stopped, List<Long> pids) {}

    private static final class TaskRun {
        final String runId;
        final String repoId;
        final String taskName;
        final String kind;
        final Path logFile;
        final CountDownLatch initialStateLatch = new CountDownLatch(1);
        volatile String status = "running";
        volatile boolean queued;
        volatile boolean done;
        volatile long pid;
        volatile int port;
        volatile int exitCode;
        volatile String message = "";
        volatile String lockHolder = "";
        volatile Thread workerThread;
        volatile boolean stopRequested;

        TaskRun(String runId, String repoId, String taskName, String kind, Path logFile) {
            this.runId = runId;
            this.repoId = repoId;
            this.taskName = taskName;
            this.kind = kind;
            this.logFile = logFile;
        }
    }

    private final AppConfig config;
    private final TaskRegistry registry;
    private final TaskRunner taskRunner;
    private final SystemStatusService statusService;
    private final AtomicLong seq = new AtomicLong();
    private final ConcurrentHashMap<String, TaskRun> runsById = new ConcurrentHashMap<>();
    private final ConcurrentLinkedDeque<String> runOrder = new ConcurrentLinkedDeque<>();
    private final ConcurrentHashMap<String, TaskRun> queuedBuilds = new ConcurrentHashMap<>();

    public TaskSessionManager(AppConfig config, TaskRegistry registry, TaskRunner taskRunner) {
        this(config, registry, taskRunner, new SystemStatusService(registry));
    }

    public TaskSessionManager(
            AppConfig config,
            TaskRegistry registry,
            TaskRunner taskRunner,
            SystemStatusService statusService) {
        this.config = config;
        this.registry = registry;
        this.taskRunner = taskRunner;
        this.statusService = Objects.requireNonNull(statusService, "statusService");
    }

    public List<TaskDefinition> listTasks(String repoId) throws IOException {
        Map<String, TaskDefinition> catalog = TaskCatalog.load(config.tasksFile(repoId));
        return List.copyOf(catalog.values());
    }

    public TaskLaunch startTask(
            RepoConfig repo,
            String taskName,
            List<String> args,
            boolean noWait,
            boolean portAuto) throws IOException, InterruptedException {
        if (taskName == null || taskName.isBlank()) {
            throw new IllegalArgumentException("Falta el parametro 'task'");
        }
        Map<String, TaskDefinition> catalog = TaskCatalog.load(config.tasksFile(repo.id()));
        TaskDefinition def = catalog.get(taskName);
        if (def == null) {
            throw new IllegalArgumentException("Tarea desconocida '" + taskName + "' en repo '" + repo.id() + "'");
        }

        String runId = "task-" + seq.incrementAndGet() + "-" + Long.toHexString(System.nanoTime());
        Path runsDir = config.runsDir(repo.id());
        Files.createDirectories(runsDir);
        Path logFile = runsDir.resolve("server-" + runId + ".log");
        Files.writeString(logFile, "", StandardCharsets.UTF_8);

        TaskRun run = new TaskRun(runId, repo.id(), def.name(), def.kind(), logFile);
        registerRun(run);

        Thread.startVirtualThread(() -> executeTaskAsync(run, repo, catalog, def.name(), args, noWait, portAuto));
        run.initialStateLatch.await(250, TimeUnit.MILLISECONDS);

        return new TaskLaunch(
                run.runId,
                run.repoId,
                run.taskName,
                run.kind,
                run.status,
                run.queued,
                run.message,
                run.lockHolder
        );
    }

    public TaskOutputSnapshot readOutput(String runId, long offset, int maxBytes) throws IOException {
        TaskRun run = runsById.get(runId);
        if (run == null) {
            throw new NoSuchFileException("Ejecucion de tarea no encontrada: " + runId);
        }
        LogTailReader.Chunk chunk = LogTailReader.read(run.logFile, offset, maxBytes, run.done);
        return new TaskOutputSnapshot(
                run.runId,
                run.repoId,
                run.taskName,
                run.kind,
                run.status,
                run.done,
                run.queued,
                run.pid,
                run.port,
                run.exitCode,
                run.message,
                chunk
        );
    }

    public StopResult stop(String runId, String repoId, String taskName) throws IOException {
        List<Long> killedPids = new ArrayList<>();
        try {
            if (runId != null && !runId.isBlank()) {
                TaskRun run = runsById.get(runId.trim());
                if (run == null) {
                    throw new NoSuchFileException("Ejecucion de tarea no encontrada: " + runId);
                }
                stopTaskRun(run, killedPids);
                for (TaskRegistry.RunningTask active : registry.listActive()) {
                    if (active.pid() == run.pid || killedPids.contains(active.pid())) {
                        registry.unregister(active);
                    }
                }
                return new StopResult(!killedPids.isEmpty() || run.stopRequested, killedPids);
            }

            if (repoId == null || repoId.isBlank() || taskName == null || taskName.isBlank()) {
                throw new IllegalArgumentException("Indica 'runId' o bien 'repo' y 'task'");
            }
            RepoConfig.validateId(repoId);

            for (TaskRun run : runsById.values()) {
                if (!run.done && run.repoId.equals(repoId) && run.taskName.equals(taskName)) {
                    stopTaskRun(run, killedPids);
                }
            }
            for (TaskRegistry.RunningTask entry : registry.findByRepoAndTask(repoId, taskName)) {
                ProcessHandle.of(entry.pid()).ifPresent(ProcessTree::kill);
                registry.unregister(entry);
                if (!killedPids.contains(entry.pid())) {
                    killedPids.add(entry.pid());
                }
            }
            return new StopResult(!killedPids.isEmpty(), killedPids);
        } finally {
            statusService.invalidateProcessCache();
        }
    }

    public void shutdownAll() {
        List<Long> killedPids = new ArrayList<>();
        for (TaskRun run : runsById.values()) {
            if (!run.done) {
                try {
                    stopTaskRun(run, killedPids);
                } catch (Exception ignored) {
                }
            }
        }
        long selfPid = ProcessHandle.current().pid();
        try {
            for (TaskRegistry.RunningTask entry : registry.listActive()) {
                if (entry.runnerPid() == selfPid || killedPids.contains(entry.pid())) {
                    try {
                        ProcessHandle.of(entry.pid()).ifPresent(ProcessTree::kill);
                    } catch (Exception ignored) {
                    }
                    boolean alive = ProcessHandle.of(entry.pid()).map(ProcessHandle::isAlive).orElse(false);
                    if (!alive) {
                        registry.unregister(entry);
                    }
                }
            }
        } catch (IOException ignored) {
        }
        statusService.invalidateProcessCache();
    }

    public GuardianStatus guardianStatus() throws IOException {
        Optional<JvmLock.LockInfo> lock = JvmLock.readActiveHolder(config.jvmLockFile());
        List<QueuedBuild> queue = queuedBuilds.values().stream()
                .sorted(Comparator.comparing(q -> q.runId))
                .map(q -> new QueuedBuild(q.runId, q.repoId, q.taskName, q.lockHolder))
                .toList();

        SystemStatusService.ProcessInventory inv = statusService.inspectProcesses();
        List<TaskRegistry.RunningTask> active = inv.activeTasks();
        List<TaskRegistry.RunningTask> services = active.stream()
                .filter(t -> "service".equals(t.kind()))
                .toList();

        List<ProcessInspector.ExternalProcess> externalAll = inv.externalJavaProcesses();
        List<ProcessInspector.ExternalProcess> externalMaven = new ArrayList<>();
        List<ProcessInspector.ExternalProcess> externalOther = new ArrayList<>();
        for (ProcessInspector.ExternalProcess p : externalAll) {
            if (p.commandLine() != null && p.commandLine().contains(ProcessInspector.MAVEN_LAUNCHER)) {
                externalMaven.add(p);
            } else {
                externalOther.add(p);
            }
        }
        return new GuardianStatus(lock, queue, active, services, externalMaven, externalOther);
    }

    public PortCheckResult inspectPort(int port) throws IOException {
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("Puerto fuera de rango (1..65535): " + port);
        }
        List<TaskRegistry.RunningTask> active = registry.listActive();
        PortInspector.PortOccupancy occ = PortInspector.inspect(port, active);
        if (!occ.occupied()) {
            return new PortCheckResult(port, false, "none", "", 0L, port);
        }
        int nextFree = PortInspector.findNextFreePort(port, active);
        if (occ.ideTask() != null) {
            TaskRegistry.RunningTask t = occ.ideTask();
            return new PortCheckResult(
                    port, true, "idefalso", t.repo() + ":" + t.task(), t.pid(), nextFree);
        }
        if (occ.externalPid() > 0) {
            String desc = occ.externalCommand().isBlank()
                    ? "PID " + occ.externalPid()
                    : occ.externalCommand();
            return new PortCheckResult(port, true, "external", desc, occ.externalPid(), nextFree);
        }
        return new PortCheckResult(port, true, "system", "otro proceso del sistema", 0L, nextFree);
    }

    private void executeTaskAsync(
            TaskRun run,
            RepoConfig repo,
            Map<String, TaskDefinition> catalog,
            String taskName,
            List<String> args,
            boolean noWait,
            boolean portAuto) {
        run.workerThread = Thread.currentThread();
        try (OutputStream fileOut = Files.newOutputStream(run.logFile);
             PrintStream stream = new PrintStream(fileOut, true, StandardCharsets.UTF_8);
             BufferedReader emptyIn = new BufferedReader(Reader.nullReader())) {

            TaskRunner.RunHooks hooks = new TaskRunner.RunHooks(
                    holder -> {
                        run.status = "queued";
                        run.queued = true;
                        run.lockHolder = holder.repo() + ":" + holder.task() + " (PID " + holder.pid() + ")";
                        run.message = "En cola: candado ocupado por " + run.lockHolder;
                        queuedBuilds.putIfAbsent(run.runId, run);
                        run.initialStateLatch.countDown();
                    },
                    extDesc -> {
                        run.status = "queued";
                        run.queued = true;
                        run.lockHolder = extDesc;
                        run.message = "En cola: " + extDesc;
                        queuedBuilds.putIfAbsent(run.runId, run);
                        run.initialStateLatch.countDown();
                    },
                    () -> {
                        queuedBuilds.remove(run.runId);
                        run.queued = false;
                        run.lockHolder = "";
                        if (!run.stopRequested) {
                            run.status = "running";
                            run.message = "";
                        }
                        run.initialStateLatch.countDown();
                    },
                    (pid, port) -> {
                        run.pid = pid;
                        run.port = port;
                        statusService.invalidateProcessCache();
                        if (run.stopRequested) {
                            ProcessHandle.of(pid).ifPresent(ProcessTree::kill);
                        }
                    }
            );

            int code = taskRunner.execute(
                    repo, catalog, taskName, args, noWait, portAuto, emptyIn, stream, stream, hooks);
            run.exitCode = code;
            if (run.stopRequested) {
                run.status = "stopped";
            } else {
                run.status = code == 0 ? "completed" : "failed";
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            run.exitCode = 130;
            run.status = run.stopRequested ? "stopped" : "failed";
            if (run.message.isBlank()) {
                run.message = "Tarea detenida";
            }
        } catch (Exception e) {
            run.exitCode = 1;
            run.status = run.stopRequested ? "stopped" : "failed";
            run.message = e.getMessage() == null ? "Error ejecutando tarea" : e.getMessage();
        } finally {
            queuedBuilds.remove(run.runId);
            run.queued = false;
            run.done = true;
            run.initialStateLatch.countDown();
            statusService.invalidateProcessCache();
        }
    }

    private void stopTaskRun(TaskRun run, List<Long> killedPids) {
        run.stopRequested = true;
        run.status = "stopped";
        run.message = "Detenida por el usuario";
        queuedBuilds.remove(run.runId);
        long pid = run.pid;
        if (pid > 0) {
            ProcessHandle.of(pid).ifPresent(ph -> {
                ProcessTree.kill(ph);
                killedPids.add(pid);
            });
        }
        Thread worker = run.workerThread;
        if (worker != null) {
            worker.interrupt();
        }
    }

    private void registerRun(TaskRun run) {
        runsById.put(run.runId, run);
        runOrder.addLast(run.runId);
        while (runOrder.size() > MAX_RETAINED_RUNS) {
            String oldest = runOrder.pollFirst();
            if (oldest != null) {
                TaskRun candidate = runsById.get(oldest);
                if (candidate != null && candidate.done) {
                    runsById.remove(oldest, candidate);
                } else if (candidate != null) {
                    runOrder.addLast(oldest);
                    break;
                }
            }
        }
    }
}
