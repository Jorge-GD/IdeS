package ide;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Candado exclusivo para builds de JVM en IDEFALSO_HOME/jvm.lock, con recuperacion de PID muerto.
 */
public final class JvmLock {

    private static final ConcurrentHashMap<Path, Object> IN_JVM_LOCKS = new ConcurrentHashMap<>();

    public record LockInfo(long pid, String repo, String task, Instant startedAt) {}

    public record AcquireAttempt(Handle handle, LockInfo holder, LockInfo recoveredStale) {}

    public static final class Handle implements AutoCloseable {
        private final Path lockFile;
        private final long pid;
        private final Thread shutdownHook;
        private boolean closed;

        private Handle(Path lockFile, long pid) {
            this.lockFile = lockFile;
            this.pid = pid;
            this.shutdownHook = new Thread(this::releaseFromHook, "idefalso-jvmlock-cleanup");
            try {
                Runtime.getRuntime().addShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
            }
        }

        private synchronized void releaseFromHook() {
            if (closed) {
                return;
            }
            closed = true;
            releaseIfOwned(lockFile, pid);
        }

        @Override
        public synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
            }
            releaseIfOwned(lockFile, pid);
        }

        private static void releaseIfOwned(Path lockFile, long ownerPid) {
            synchronized (monitorFor(lockFile)) {
                try {
                    LockInfo current = readLockInfoOnce(lockFile);
                    if (current != null && current.pid() == ownerPid) {
                        Files.deleteIfExists(lockFile);
                    }
                } catch (IOException ignored) {
                }
            }
        }
    }

    private JvmLock() {}

    private static Object monitorFor(Path lockFile) {
        return IN_JVM_LOCKS.computeIfAbsent(lockFile.toAbsolutePath().normalize(), k -> new Object());
    }

    public static Optional<LockInfo> readActiveHolder(Path lockFile) {
        LockInfo info = readLockInfoOnce(lockFile);
        if (info == null || info.pid() <= 0) {
            return Optional.empty();
        }
        boolean alive = ProcessHandle.of(info.pid()).map(ProcessHandle::isAlive).orElse(false);
        return alive ? Optional.of(info) : Optional.empty();
    }

    public static AcquireAttempt tryAcquire(Path lockFile, String repo, String task) throws IOException {
        if (lockFile.getParent() != null) {
            Files.createDirectories(lockFile.getParent());
        }
        long myPid = ProcessHandle.current().pid();

        synchronized (monitorFor(lockFile)) {
            LockInfo recovered = null;
            for (int attempt = 0; attempt < 6; attempt++) {
                String payload = formatPayload(myPid, repo, task, Instant.now());
                try (FileChannel ch = FileChannel.open(lockFile,
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    ByteBuffer buf = ByteBuffer.wrap(payload.getBytes(StandardCharsets.UTF_8));
                    while (buf.hasRemaining()) {
                        ch.write(buf);
                    }
                    ch.force(false);
                    return new AcquireAttempt(new Handle(lockFile, myPid), null, recovered);
                } catch (FileAlreadyExistsException e) {
                    LockInfo holder = readLockInfoWithRetry(lockFile);
                    if (holder == null || holder.pid() <= 0) {
                        sleepQuietly(25);
                        if (attempt >= 4 && Files.exists(lockFile)) {
                            tryRecoverStale(lockFile, null, myPid);
                        }
                        continue;
                    }
                    boolean alive = ProcessHandle.of(holder.pid()).map(ProcessHandle::isAlive).orElse(false);
                    if (!alive) {
                        if (tryRecoverStale(lockFile, holder, myPid)) {
                            recovered = holder;
                        }
                        continue;
                    }
                    return new AcquireAttempt(null, holder, null);
                }
            }

            LockInfo fallbackHolder = readLockInfoOnce(lockFile);
            if (fallbackHolder == null) {
                fallbackHolder = new LockInfo(0L, "desconocido", "desconocido", Instant.now());
            }
            return new AcquireAttempt(null, fallbackHolder, null);
        }
    }

    private static boolean tryRecoverStale(Path lockFile, LockInfo expectedStale, long myPid) {
        LockInfo current = readLockInfoOnce(lockFile);
        if (expectedStale != null) {
            if (current == null
                    || current.pid() != expectedStale.pid()
                    || !Objects.equals(current.startedAt(), expectedStale.startedAt())) {
                return false;
            }
        } else if (current != null && current.pid() > 0) {
            return false;
        }
        Path stale = lockFile.resolveSibling(
                lockFile.getFileName() + ".stale." + myPid + "." + System.nanoTime());
        try {
            try {
                Files.move(lockFile, stale, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(lockFile, stale);
            }
            Files.deleteIfExists(stale);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static LockInfo readLockInfoWithRetry(Path lockFile) {
        for (int i = 0; i < 6; i++) {
            LockInfo info = readLockInfoOnce(lockFile);
            if (info != null && info.pid() > 0) {
                return info;
            }
            sleepQuietly(20);
        }
        return readLockInfoOnce(lockFile);
    }

    private static LockInfo readLockInfoOnce(Path lockFile) {
        if (!Files.isRegularFile(lockFile)) {
            return null;
        }
        try {
            String raw = Files.readString(lockFile, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return null;
            }
            Properties props = new Properties();
            props.load(new StringReader(raw));
            String pidStr = props.getProperty("pid", "").trim();
            if (pidStr.isEmpty()) {
                return null;
            }
            long pid = Long.parseLong(pidStr);
            String repo = props.getProperty("repo", "").trim();
            String task = props.getProperty("task", "").trim();
            String ts = props.getProperty("startedAt", "").trim();
            Instant startedAt = ts.isEmpty() ? Instant.EPOCH : Instant.parse(ts);
            return new LockInfo(pid, repo, task, startedAt);
        } catch (Exception e) {
            return null;
        }
    }

    private static String formatPayload(long pid, String repo, String task, Instant startedAt) throws IOException {
        Properties props = new Properties();
        props.setProperty("pid", Long.toString(pid));
        props.setProperty("repo", repo == null ? "" : repo);
        props.setProperty("task", task == null ? "" : task);
        props.setProperty("startedAt", startedAt.toString());
        StringWriter sw = new StringWriter();
        props.store(sw, "IdeFalso JVM build lock");
        return sw.toString();
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
