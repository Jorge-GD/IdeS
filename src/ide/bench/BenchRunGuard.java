package ide.bench;

import ide.ProcessTree;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Aisla los temporales de cada ejecucion del banco en disco, vigila su cuota, comprueba espacio
 * libre previo y elimina procesos huerfanos reemparentados al terminar o cortar.
 */
final class BenchRunGuard {

    static final long MIB = 1024L * 1024L;
    static final long GIB = 1024L * 1024L * 1024L;
    static final long DEFAULT_MAX_TMP_MIB = 1024L;
    static final double DEFAULT_MIN_FREE_GIB = 4.0;
    private static final long POLL_MS = 200L;
    private static final long KILL_GRACE_MS = 250L;
    private static final Set<PosixFilePermission> DIR_0700 = Set.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE);

    private BenchRunGuard() {}

    static void checkFreeSpace(Path tmpBase, long minFreeBytes) throws IOException {
        if (minFreeBytes <= 0) {
            return;
        }
        Path systemTmp = Path.of("/tmp");
        if (Files.isDirectory(systemTmp)) {
            checkStoreSpace(systemTmp, minFreeBytes);
        }
        if (tmpBase != null) {
            Path norm = tmpBase.toAbsolutePath().normalize();
            Files.createDirectories(norm);
            checkStoreSpace(norm, minFreeBytes);
        }
    }

    private static void checkStoreSpace(Path path, long minFreeBytes) throws IOException {
        FileStore store = Files.getFileStore(path);
        long usable = store.getUsableSpace();
        if (usable < minFreeBytes) {
            double freeGib = usable / (double) GIB;
            double reqGib = minFreeBytes / (double) GIB;
            throw new IOException(String.format(Locale.ROOT,
                    "Espacio libre insuficiente en %s: %.2f GiB libres, mínimo requerido %.2f GiB.",
                    path, freeGib, reqGib));
        }
    }

    static Path allocateRunTmp(Path tmpBase, String runTag) throws IOException {
        Path base = tmpBase.toAbsolutePath().normalize();
        Files.createDirectories(base);
        Path runTmp = base.resolve(runTag);
        Path claudeTmp = runTmp.resolve("claude");
        Files.createDirectories(claudeTmp);
        applyPosix0700(runTmp);
        applyPosix0700(claudeTmp);
        return runTmp;
    }

    private static void applyPosix0700(Path dir) {
        try {
            if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(dir, DIR_0700);
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // En sistemas no POSIX no se aplican permisos 0700
        }
    }

    static Map<String, String> buildEnv(Path runTmp, String runId) {
        String tmpStr = runTmp.toAbsolutePath().normalize().toString();
        String claudeTmpStr = runTmp.toAbsolutePath().normalize().resolve("claude").toString();
        return Map.of(
                "TMPDIR", tmpStr,
                "TEMP", tmpStr,
                "TMP", tmpStr,
                "IDEFALSO_RUN_TMPDIR", tmpStr,
                "IDEFALSO_RUN_ID", runId,
                "CLAUDE_CODE_TMPDIR", claudeTmpStr,
                "JAVA_TOOL_OPTIONS", "-Djava.io.tmpdir=" + tmpStr);
    }

    static final class Watcher implements AutoCloseable {
        private final Path runTmp;
        private final String runId;
        private final Path wt;
        private final long maxTmpBytes;
        private final AtomicBoolean stop = new AtomicBoolean(false);
        private final AtomicBoolean exceeded = new AtomicBoolean(false);
        private final AtomicLong peakBytes = new AtomicLong(0L);
        private final AtomicReference<Process> activeProcess = new AtomicReference<>();
        private final Thread thread;

        Watcher(Path runTmp, String runId, Path wt, long maxTmpBytes) {
            this.runTmp = runTmp;
            this.runId = runId;
            this.wt = wt;
            this.maxTmpBytes = maxTmpBytes;
            this.thread = Thread.startVirtualThread(this::pollLoop);
        }

        void setActiveProcess(Process process) {
            activeProcess.set(process);
            if (exceeded.get() && process != null) {
                ProcessTree.kill(process);
            }
        }

        boolean exceeded() {
            return exceeded.get();
        }

        long peakBytes() {
            return peakBytes.get();
        }

        private void pollLoop() {
            while (!stop.get()) {
                long size = directorySize(runTmp);
                peakBytes.accumulateAndGet(size, Math::max);
                if (maxTmpBytes > 0 && size > maxTmpBytes) {
                    if (exceeded.compareAndSet(false, true)) {
                        Process proc = activeProcess.get();
                        if (proc != null) {
                            ProcessTree.kill(proc);
                        }
                        killStrayProcesses(runId, runTmp, wt);
                    }
                    break;
                }
                try {
                    Thread.sleep(POLL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        @Override
        public void close() {
            stop.set(true);
            thread.interrupt();
            try {
                thread.join(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static void killStrayProcesses(String runId, Path runTmp, Path wt) {
        Path procRoot = Path.of("/proc");
        if (!Files.isDirectory(procRoot)) {
            return;
        }
        Set<Long> excluded = ancestorPids();
        String runIdToken = "IDEFALSO_RUN_ID=" + runId;
        String runTmpStr = runTmp == null ? "" : runTmp.toAbsolutePath().normalize().toString();
        String wtStr = wt == null ? "" : wt.toAbsolutePath().normalize().toString();

        List<ProcessHandle> targets = findMatchingProcesses(procRoot, excluded, runIdToken, runTmpStr, wtStr, runTmp, wt);
        if (targets.isEmpty()) {
            return;
        }
        for (ProcessHandle ph : targets) {
            ph.destroy();
        }
        long deadline = System.currentTimeMillis() + KILL_GRACE_MS;
        while (System.currentTimeMillis() < deadline && targets.stream().anyMatch(ProcessHandle::isAlive)) {
            try {
                Thread.sleep(25L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        for (ProcessHandle ph : targets) {
            if (ph.isAlive()) {
                ph.destroyForcibly();
            }
        }
        // Segunda pasada breve por si un hijo se reemparento durante el SIGTERM
        List<ProcessHandle> remaining = findMatchingProcesses(procRoot, excluded, runIdToken, runTmpStr, wtStr, runTmp, wt);
        for (ProcessHandle ph : remaining) {
            ph.destroyForcibly();
        }
    }

    private static Set<Long> ancestorPids() {
        Set<Long> excluded = new HashSet<>();
        ProcessHandle cur = ProcessHandle.current();
        while (cur != null) {
            excluded.add(cur.pid());
            cur = cur.parent().orElse(null);
        }
        return excluded;
    }

    private static List<ProcessHandle> findMatchingProcesses(
            Path procRoot,
            Set<Long> excluded,
            String runIdToken,
            String runTmpStr,
            String wtStr,
            Path runTmp,
            Path wt) {
        List<ProcessHandle> matched = new ArrayList<>();
        try (Stream<Path> entries = Files.list(procRoot)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString();
                if (!isDigits(name)) {
                    continue;
                }
                long pid;
                try {
                    pid = Long.parseLong(name);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (pid <= 1 || excluded.contains(pid)) {
                    continue;
                }
                if (matchesProcess(entry, runIdToken, runTmpStr, wtStr, runTmp, wt)) {
                    ProcessHandle.of(pid).filter(ProcessHandle::isAlive).ifPresent(matched::add);
                }
            }
        } catch (IOException ignored) {
            // /proc puede cambiar concurrentemente
        }
        return matched;
    }

    private static boolean matchesProcess(
            Path procPid,
            String runIdToken,
            String runTmpStr,
            String wtStr,
            Path runTmp,
            Path wt) {
        if (containsInNulFile(procPid.resolve("environ"), runIdToken, runTmpStr)) {
            return true;
        }
        if (containsInNulFile(procPid.resolve("cmdline"), runTmpStr, wtStr)) {
            return true;
        }
        try {
            Path cwd = Files.readSymbolicLink(procPid.resolve("cwd")).toAbsolutePath().normalize();
            if (wt != null && cwd.startsWith(wt.toAbsolutePath().normalize())) {
                return true;
            }
            if (runTmp != null && cwd.startsWith(runTmp.toAbsolutePath().normalize())) {
                return true;
            }
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
            // Proceso sin permiso o ya terminado
        }
        return false;
    }

    private static boolean containsInNulFile(Path file, String needleA, String needleB) {
        try {
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length == 0) {
                return false;
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (!needleA.isEmpty() && text.contains(needleA)) {
                return true;
            }
            return !needleB.isEmpty() && text.contains(needleB);
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    static long measureAndClean(Path runTmp, Path runDir, long peakBytes, boolean exceeded) {
        long finalBytes = Math.max(peakBytes, directorySize(runTmp));
        if (runDir != null && Files.isDirectory(runDir)) {
            Path metaFile = runDir.resolve("meta.properties");
            Properties meta = new Properties();
            if (Files.isRegularFile(metaFile)) {
                try (var r = Files.newBufferedReader(metaFile, StandardCharsets.UTF_8)) {
                    meta.load(r);
                } catch (IOException ignored) {
                    // Reescribe con las propiedades disponibles
                }
            }
            meta.setProperty("tmpBytes", Long.toString(finalBytes));
            meta.setProperty("tmpExceeded", Boolean.toString(exceeded));
            try (var w = Files.newBufferedWriter(metaFile, StandardCharsets.UTF_8)) {
                meta.store(w, null);
            } catch (IOException ignored) {
                // No interrumpe la limpieza
            }
        }
        deleteTreeQuietly(runTmp);
        return finalBytes;
    }

    static long directorySize(Path root) {
        if (root == null || !Files.exists(root)) {
            return 0L;
        }
        final long[] total = {0L};
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.toList()) {
                try {
                    if (Files.isRegularFile(p)) {
                        total[0] += Files.size(p);
                    }
                } catch (IOException ignored) {
                    // Fichero borrado concurrentemente
                }
            }
        } catch (IOException ignored) {
            // Directorio borrado concurrentemente
        }
        return total[0];
    }

    private static void deleteTreeQuietly(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Ignora fallos puntuales de borrado
                }
            }
        } catch (IOException ignored) {
            // Ignora fallos al recorrer
        }
    }
}
