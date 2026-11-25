package ide.server;

import ide.ProcessInspector;
import ide.TaskRegistry;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Informa la memoria RAM libre del sistema y las JVM activas (propias y externas).
 */
public final class SystemStatusService {

    private static final long PROCESS_CACHE_TTL_NS = 2_000_000_000L;

    public record ProcessInventory(
            List<TaskRegistry.RunningTask> activeTasks,
            List<ProcessInspector.ExternalProcess> externalJavaProcesses) {}

    public record StatusSnapshot(
            long ramFreeBytes,
            long ramTotalBytes,
            long heapUsedBytes,
            long heapMaxBytes,
            int managedActiveCount,
            int externalJavaCount,
            int activeJvms) {}

    private final TaskRegistry registry;
    private final Function<Set<Long>, List<ProcessInspector.ExternalProcess>> externalInspector;
    private final LongSupplier nanoClock;
    private ProcessInventory cachedInventory;
    private long cachedAtNs;
    private boolean cacheValid;

    public SystemStatusService(TaskRegistry registry) {
        this(registry, ProcessInspector::listExternalJavaProcesses, System::nanoTime);
    }

    public SystemStatusService(
            TaskRegistry registry,
            Function<Set<Long>, List<ProcessInspector.ExternalProcess>> externalInspector,
            LongSupplier nanoClock) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.externalInspector = Objects.requireNonNull(externalInspector, "externalInspector");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
    }

    public synchronized ProcessInventory inspectProcesses() throws IOException {
        long now = nanoClock.getAsLong();
        if (cacheValid && cachedInventory != null
                && (now - cachedAtNs) >= 0
                && (now - cachedAtNs) < PROCESS_CACHE_TTL_NS) {
            return cachedInventory;
        }
        List<TaskRegistry.RunningTask> active = List.copyOf(registry.listActive());
        Set<Long> managed = registry.managedPids(active);
        List<ProcessInspector.ExternalProcess> external = List.copyOf(externalInspector.apply(managed));
        ProcessInventory inv = new ProcessInventory(active, external);
        cachedInventory = inv;
        cachedAtNs = now;
        cacheValid = true;
        return inv;
    }

    public synchronized void invalidateProcessCache() {
        cacheValid = false;
        cachedInventory = null;
    }

    public StatusSnapshot snapshot() throws IOException {
        long ramFree = -1L;
        long ramTotal = -1L;
        OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
        if (os instanceof com.sun.management.OperatingSystemMXBean sunOs) {
            ramFree = sunOs.getFreeMemorySize();
            ramTotal = sunOs.getTotalMemorySize();
        }
        Runtime rt = Runtime.getRuntime();
        long heapUsed = rt.totalMemory() - rt.freeMemory();
        long heapMax = rt.maxMemory();

        ProcessInventory inv = inspectProcesses();
        List<TaskRegistry.RunningTask> active = inv.activeTasks();
        List<ProcessInspector.ExternalProcess> external = inv.externalJavaProcesses();

        int activeJvms = 1 + active.size() + external.size();
        return new StatusSnapshot(
                ramFree >= 0 ? ramFree : rt.freeMemory(),
                ramTotal >= 0 ? ramTotal : rt.totalMemory(),
                heapUsed,
                heapMax,
                active.size(),
                external.size(),
                activeJvms
        );
    }
}
