package ide;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Inspecciona procesos Java externos en la maquina y detecta builds de Maven lanzados fuera de IdeFalso.
 * En Windows cachea la linea de comandos por (PID, startInstant) para no relanzar PowerShell en cada vuelta.
 */
public final class ProcessInspector {

    public static final String MAVEN_LAUNCHER = "org.codehaus.plexus.classworlds.launcher.Launcher";

    public record ExternalProcess(long pid, String commandLine, Instant startedAt) {}

    public record ProcessSnapshot(long pid, String command, String directCommandLine, Instant startInstant) {}

    private record ProcessKey(long pid, Instant startInstant) {}

    private static final ProcessInspector DEFAULT = new ProcessInspector(
            CommandLine.isWindows(),
            ProcessInspector::snapshotLocalJavaProcesses,
            ProcessInspector::queryWindowsJavaCommandLines
    );

    private final boolean windowsMode;
    private final Supplier<List<ProcessSnapshot>> processLister;
    private final Supplier<Map<Long, String>> windowsQuery;
    private final ConcurrentHashMap<ProcessKey, String> cmdCache = new ConcurrentHashMap<>();
    private final Object queryLock = new Object();

    public ProcessInspector(
            boolean windowsMode,
            Supplier<List<ProcessSnapshot>> processLister,
            Supplier<Map<Long, String>> windowsQuery) {
        this.windowsMode = windowsMode;
        this.processLister = processLister;
        this.windowsQuery = windowsQuery;
    }

    public static List<ExternalProcess> listExternalJavaProcesses(Set<Long> excludePids) {
        return DEFAULT.listExternal(excludePids);
    }

    public static List<ExternalProcess> findExternalMavenBuilds(Set<Long> excludePids) {
        return DEFAULT.findMavenBuilds(excludePids);
    }

    public static Optional<String> commandLineForPid(long pid) {
        return ProcessHandle.of(pid).map(ph -> {
            ProcessSnapshot snap = toSnapshot(ph);
            String direct = snap.directCommandLine();
            if (!direct.isBlank()) {
                return direct;
            }
            if (CommandLine.isWindows()) {
                String cached = DEFAULT.lookupCachedOrQuery(snap);
                if (!cached.isBlank()) {
                    return cached;
                }
            } else {
                String fromProc = readLinuxProcCmdline(pid);
                if (!fromProc.isBlank()) {
                    return fromProc;
                }
            }
            return snap.command().isBlank() ? "java" : snap.command();
        });
    }

    public List<ExternalProcess> listExternal(Set<Long> excludePids) {
        long selfPid = ProcessHandle.current().pid();
        List<ProcessSnapshot> allJava = processLister.get();
        List<ProcessSnapshot> candidates = new ArrayList<>();
        Set<ProcessKey> activeKeys = new HashSet<>();

        for (ProcessSnapshot snap : allJava) {
            if (!isJavaExecutable(snap.command())) {
                continue;
            }
            activeKeys.add(new ProcessKey(snap.pid(), snap.startInstant()));
            if (snap.pid() != selfPid && (excludePids == null || !excludePids.contains(snap.pid()))) {
                candidates.add(snap);
            }
        }
        cmdCache.keySet().removeIf(key -> !activeKeys.contains(key));

        if (candidates.isEmpty()) {
            return List.of();
        }
        candidates.sort(Comparator.comparingLong(ProcessSnapshot::pid));

        Map<ProcessKey, String> resolvedWinCmds = Map.of();
        if (windowsMode) {
            Map<ProcessKey, String> local = new HashMap<>(candidates.size() * 2);
            boolean needsQuery = false;
            for (ProcessSnapshot snap : candidates) {
                if (snap.directCommandLine().isBlank()) {
                    ProcessKey key = new ProcessKey(snap.pid(), snap.startInstant());
                    String cached = cmdCache.get(key);
                    if (cached != null) {
                        local.put(key, cached);
                    } else {
                        needsQuery = true;
                    }
                }
            }
            if (needsQuery) {
                synchronized (queryLock) {
                    boolean stillNeedsQuery = false;
                    for (ProcessSnapshot snap : candidates) {
                        if (snap.directCommandLine().isBlank()) {
                            ProcessKey key = new ProcessKey(snap.pid(), snap.startInstant());
                            String cached = cmdCache.get(key);
                            if (cached != null) {
                                local.put(key, cached);
                            } else {
                                stillNeedsQuery = true;
                            }
                        }
                    }
                    if (stillNeedsQuery) {
                        Map<Long, String> queried = windowsQuery.get();
                        for (ProcessSnapshot snap : candidates) {
                            if (snap.directCommandLine().isBlank()) {
                                ProcessKey key = new ProcessKey(snap.pid(), snap.startInstant());
                                String existing = cmdCache.get(key);
                                if (existing == null) {
                                    String resolved = queried == null ? "" : queried.getOrDefault(snap.pid(), "");
                                    existing = resolved == null ? "" : resolved.trim();
                                    cmdCache.put(key, existing);
                                }
                                local.put(key, existing);
                            }
                        }
                    }
                }
            }
            resolvedWinCmds = local;
        }

        List<ExternalProcess> result = new ArrayList<>(candidates.size());
        for (ProcessSnapshot snap : candidates) {
            String cmdLine = resolveCommandLine(snap, resolvedWinCmds);
            result.add(new ExternalProcess(snap.pid(), cmdLine, snap.startInstant()));
        }
        return result;
    }

    public List<ExternalProcess> findMavenBuilds(Set<Long> excludePids) {
        List<ExternalProcess> externalJava = listExternal(excludePids);
        List<ExternalProcess> builds = new ArrayList<>();
        for (ExternalProcess proc : externalJava) {
            if (proc.commandLine() != null && proc.commandLine().contains(MAVEN_LAUNCHER)) {
                builds.add(proc);
            }
        }
        return builds;
    }

    private String lookupCachedOrQuery(ProcessSnapshot snap) {
        ProcessKey key = new ProcessKey(snap.pid(), snap.startInstant());
        String cached = cmdCache.get(key);
        if (cached != null) {
            return cached;
        }
        synchronized (queryLock) {
            cached = cmdCache.get(key);
            if (cached != null) {
                return cached;
            }
            Map<Long, String> queried = windowsQuery.get();
            String resolved = queried == null ? "" : queried.getOrDefault(snap.pid(), "");
            resolved = resolved == null ? "" : resolved.trim();
            cmdCache.put(key, resolved);
            return resolved;
        }
    }

    private String resolveCommandLine(ProcessSnapshot snap, Map<ProcessKey, String> resolvedWinCmds) {
        if (snap.directCommandLine() != null && !snap.directCommandLine().isBlank()) {
            return snap.directCommandLine();
        }
        if (windowsMode) {
            String fromWin = resolvedWinCmds.get(new ProcessKey(snap.pid(), snap.startInstant()));
            if (fromWin != null && !fromWin.isBlank()) {
                return fromWin;
            }
        } else {
            String fromProc = readLinuxProcCmdline(snap.pid());
            if (!fromProc.isBlank()) {
                return fromProc;
            }
        }
        return (snap.command() == null || snap.command().isBlank()) ? "java" : snap.command();
    }

    private static List<ProcessSnapshot> snapshotLocalJavaProcesses() {
        return ProcessHandle.allProcesses()
                .filter(ProcessInspector::isJavaProcess)
                .map(ProcessInspector::toSnapshot)
                .toList();
    }

    private static ProcessSnapshot toSnapshot(ProcessHandle ph) {
        ProcessHandle.Info info = ph.info();
        String cmd = info.command().orElse("");
        String direct = "";
        Optional<String> cmdLine = info.commandLine();
        if (cmdLine.isPresent() && !cmdLine.get().isBlank()) {
            direct = cmdLine.get();
        } else if (!cmd.isBlank() && info.arguments().isPresent()) {
            String[] args = info.arguments().get();
            if (args.length > 0) {
                direct = cmd + " " + String.join(" ", args);
            }
        }
        Instant startedAt = info.startInstant().orElse(Instant.EPOCH);
        return new ProcessSnapshot(ph.pid(), cmd, direct, startedAt);
    }

    private static boolean isJavaProcess(ProcessHandle ph) {
        Optional<String> cmd = ph.info().command();
        return cmd.isPresent() && isJavaExecutable(cmd.get());
    }

    private static boolean isJavaExecutable(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        int slash = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\'));
        String base = (slash >= 0 ? raw.substring(slash + 1) : raw).toLowerCase(Locale.ROOT);
        return base.equals("java") || base.equals("java.exe")
                || base.equals("javaw") || base.equals("javaw.exe");
    }

    private static String readLinuxProcCmdline(long pid) {
        Path proc = Path.of("/proc", Long.toString(pid), "cmdline");
        if (!Files.isReadable(proc)) {
            return "";
        }
        try {
            byte[] bytes = Files.readAllBytes(proc);
            if (bytes.length == 0) {
                return "";
            }
            StringBuilder sb = new StringBuilder(bytes.length);
            for (byte b : bytes) {
                sb.append(b == 0 ? ' ' : (char) (b & 0xFF));
            }
            return sb.toString().trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static Map<Long, String> queryWindowsJavaCommandLines() {
        Map<Long, String> map = new HashMap<>();
        String script = "Get-CimInstance Win32_Process -Filter \"Name='java.exe' OR Name='javaw.exe'\" "
                + "| ForEach-Object { \"$($_.ProcessId)|$($_.CommandLine)\" }";
        for (String shell : List.of("pwsh", "powershell.exe")) {
            try {
                ide.ExternalProcess.Result res = ide.ExternalProcess.run(
                        List.of(shell, "-NoProfile", "-NonInteractive", "-Command", script),
                        null,
                        4_000L
                );
                if (!res.timedOut() && res.exitCode() == 0) {
                    for (String line : res.stdout().split("\\R")) {
                        int sep = line.indexOf('|');
                        if (sep > 0) {
                            try {
                                long pid = Long.parseLong(line.substring(0, sep).trim());
                                String cmd = line.substring(sep + 1).trim();
                                if (!cmd.isEmpty()) {
                                    map.put(pid, cmd);
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                    return map;
                }
            } catch (Exception ignored) {
            }
        }
        return map;
    }
}
