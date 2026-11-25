package ide;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Comprueba puertos TCP libres/ocupados e identifica el proceso que los retiene.
 */
public final class PortInspector {

    private static final Pattern SS_PID = Pattern.compile("pid=(\\d+)");

    public record PortOccupancy(
            boolean occupied,
            TaskRegistry.RunningTask ideTask,
            long externalPid,
            String externalCommand) {}

    private PortInspector() {}

    public static PortOccupancy inspect(int port, List<TaskRegistry.RunningTask> activeTasks) {
        if (port <= 0) {
            return new PortOccupancy(false, null, 0L, "");
        }
        for (TaskRegistry.RunningTask task : activeTasks) {
            if (task.port() == port) {
                return new PortOccupancy(true, task, task.pid(), task.command());
            }
        }
        if (!isPortInUseOnOs(port)) {
            return new PortOccupancy(false, null, 0L, "");
        }
        long extPid = findListeningPid(port);
        String extCmd = extPid > 0 ? ProcessInspector.commandLineForPid(extPid).orElse("") : "";
        return new PortOccupancy(true, null, extPid, extCmd);
    }

    public static int findNextFreePort(int startPort, List<TaskRegistry.RunningTask> activeTasks) {
        for (int candidate = startPort + 1; candidate <= 65535; candidate++) {
            final int port = candidate;
            boolean usedByTask = activeTasks.stream().anyMatch(t -> t.port() == port);
            if (!usedByTask && !isPortInUseOnOs(port)) {
                return port;
            }
        }
        throw new IllegalStateException("No hay ningun puerto libre por encima de " + startPort);
    }

    public static boolean isPortInUseOnOs(int port) {
        try (ServerSocket wildcard = new ServerSocket()) {
            wildcard.setReuseAddress(false);
            wildcard.bind(new InetSocketAddress(port));
        } catch (IOException e) {
            return true;
        }
        try (ServerSocket loopback = new ServerSocket()) {
            loopback.setReuseAddress(false);
            loopback.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port));
        } catch (IOException e) {
            return true;
        }
        return false;
    }

    private static long findListeningPid(int port) {
        if (CommandLine.isWindows()) {
            return findListeningPidWindows(port);
        }
        return findListeningPidLinux(port);
    }

    private static long findListeningPidLinux(int port) {
        try {
            ExternalProcess.Result res = ExternalProcess.run(
                    List.of("ss", "-tlnp", "sport", "=", ":" + port), null, 3_000L);
            if (!res.timedOut()) {
                Matcher m = SS_PID.matcher(res.stdout());
                if (m.find()) {
                    return Long.parseLong(m.group(1));
                }
            }
        } catch (Exception ignored) {
        }
        try {
            ExternalProcess.Result res = ExternalProcess.run(
                    List.of("lsof", "-iTCP:" + port, "-sTCP:LISTEN", "-n", "-P", "-t"), null, 3_000L);
            if (!res.timedOut()) {
                for (String line : res.stdout().split("\\R")) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty()) {
                        return Long.parseLong(trimmed);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return 0L;
    }

    private static long findListeningPidWindows(int port) {
        try {
            ExternalProcess.Result res = ExternalProcess.run(
                    List.of("netstat", "-ano", "-p", "TCP"), null, 4_000L);
            if (!res.timedOut()) {
                return parseWindowsNetstatPid(res.stdout(), port);
            }
        } catch (Exception ignored) {
        }
        return 0L;
    }

    public static long parseWindowsNetstatPid(String netstatOutput, int port) {
        if (netstatOutput == null || netstatOutput.isBlank() || port <= 0) {
            return 0L;
        }
        String suffix = ":" + port;
        for (String line : netstatOutput.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length < 5 || !"TCP".equalsIgnoreCase(parts[0])) {
                continue;
            }
            if (!parts[1].endsWith(suffix)) {
                continue;
            }
            if (!"0.0.0.0:0".equals(parts[2]) && !"[::]:0".equals(parts[2])) {
                continue;
            }
            try {
                long pid = Long.parseLong(parts[parts.length - 1]);
                if (pid > 0) {
                    return pid;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return 0L;
    }
}
