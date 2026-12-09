package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Registro de tareas y servicios lanzados por IdeFalso que siguen activos.
 */
public final class TaskRegistry {

    public record RunningTask(
            String repo,
            String task,
            String kind,
            long pid,
            long runnerPid,
            int port,
            Instant startedAt,
            String command,
            Path file,
            Thread shutdownHook) {}

    private final Path runningDir;

    public TaskRegistry(AppConfig config) {
        this.runningDir = config.runningTasksDir();
    }

    public RunningTask register(
            String repo,
            String task,
            String kind,
            long pid,
            long runnerPid,
            int port,
            Instant startedAt,
            String command) throws IOException {
        Files.createDirectories(runningDir);
        String fileName = sanitize(repo) + "__" + sanitize(task) + "__" + pid + ".properties";
        Path target = runningDir.resolve(fileName);
        Path tmp = Files.createTempFile(runningDir, fileName + "." + runnerPid + ".", ".tmp");

        Properties props = new Properties();
        props.setProperty("repo", repo);
        props.setProperty("task", task);
        props.setProperty("kind", kind);
        props.setProperty("pid", Long.toString(pid));
        props.setProperty("runnerPid", Long.toString(runnerPid));
        props.setProperty("port", Integer.toString(port));
        props.setProperty("startedAt", startedAt.toString());
        props.setProperty("command", command == null ? "" : command);

        try {
            try (var writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                props.store(writer, null);
            }
            try {
                Files.move(tmp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }

        Thread hook = new Thread(() -> {
            if (!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
                try {
                    Files.deleteIfExists(target);
                } catch (IOException ignored) {
                }
            }
        }, "idefalso-task-cleanup-" + pid);
        try {
            Runtime.getRuntime().addShutdownHook(hook);
        } catch (IllegalStateException ignored) {
        }
        return new RunningTask(repo, task, kind, pid, runnerPid, port, startedAt, command, target, hook);
    }

    public void unregister(RunningTask entry) {
        if (entry == null) {
            return;
        }
        if (entry.shutdownHook() != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(entry.shutdownHook());
            } catch (IllegalStateException ignored) {
            }
        }
        try {
            Files.deleteIfExists(entry.file());
        } catch (IOException ignored) {
        }
    }

    public List<RunningTask> listActive() throws IOException {
        if (!Files.isDirectory(runningDir)) {
            return List.of();
        }
        List<RunningTask> active = new ArrayList<>();
        try (Stream<Path> files = Files.list(runningDir)) {
            List<Path> entries = files.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".properties"))
                    .toList();
            for (Path file : entries) {
                RunningTask item = readEntry(file);
                if (item == null) {
                    Files.deleteIfExists(file);
                    continue;
                }
                boolean alive = ProcessHandle.of(item.pid()).map(ProcessHandle::isAlive).orElse(false);
                if (!alive) {
                    Files.deleteIfExists(file);
                    continue;
                }
                active.add(item);
            }
        }
        active.sort(Comparator.comparing(RunningTask::startedAt));
        return active;
    }

    public List<RunningTask> findByRepoAndTask(String repo, String task) throws IOException {
        List<RunningTask> matches = new ArrayList<>();
        for (RunningTask entry : listActive()) {
            if (entry.repo().equals(repo) && entry.task().equals(task)) {
                matches.add(entry);
            }
        }
        return matches;
    }

    public Set<Long> managedPids(List<RunningTask> active) {
        Set<Long> pids = new HashSet<>();
        pids.add(ProcessHandle.current().pid());
        for (RunningTask entry : active) {
            pids.add(entry.pid());
            if (entry.runnerPid() > 0) {
                pids.add(entry.runnerPid());
            }
            ProcessHandle.of(entry.pid()).ifPresent(ph ->
                    ph.descendants().forEach(desc -> pids.add(desc.pid())));
        }
        return pids;
    }

    private static RunningTask readEntry(Path file) {
        try {
            Properties props = new Properties();
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
            long pid = Long.parseLong(props.getProperty("pid", "0").trim());
            if (pid <= 0) {
                return null;
            }
            String repo = props.getProperty("repo", "").trim();
            String task = props.getProperty("task", "").trim();
            String kind = props.getProperty("kind", "plain").trim();
            long runnerPid = Long.parseLong(props.getProperty("runnerPid", "0").trim());
            int port = Integer.parseInt(props.getProperty("port", "0").trim());
            String ts = props.getProperty("startedAt", "").trim();
            Instant startedAt = ts.isEmpty() ? Instant.EPOCH : Instant.parse(ts);
            String command = props.getProperty("command", "").trim();
            return new RunningTask(repo, task, kind, pid, runnerPid, port, startedAt, command, file, null);
        } catch (Exception e) {
            return null;
        }
    }

    private static String sanitize(String s) {
        return s.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
