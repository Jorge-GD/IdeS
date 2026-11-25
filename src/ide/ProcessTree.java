package ide;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Termina un proceso y todos sus descendientes sin dejar procesos huerfanos.
 */
public final class ProcessTree {

    private ProcessTree() {}

    public static void kill(Process process) {
        kill(process.toHandle());
        try {
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void kill(ProcessHandle root) {
        // Capturar descendientes antes de matar al padre para evitar huerfanos sin rastro.
        List<ProcessHandle> descendants = root.descendants().toList();
        for (ProcessHandle child : descendants) {
            child.destroy();
        }
        root.destroy();

        long graceDeadline = System.currentTimeMillis() + 250;
        while (System.currentTimeMillis() < graceDeadline && anyAlive(root, descendants)) {
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        for (ProcessHandle child : descendants) {
            if (child.isAlive()) {
                child.destroyForcibly();
            }
        }
        if (root.isAlive()) {
            root.destroyForcibly();
        }
        for (ProcessHandle extra : root.descendants().toList()) {
            if (extra.isAlive()) {
                extra.destroyForcibly();
            }
        }
    }

    private static boolean anyAlive(ProcessHandle root, List<ProcessHandle> descendants) {
        if (root.isAlive()) {
            return true;
        }
        for (ProcessHandle child : descendants) {
            if (child.isAlive()) {
                return true;
            }
        }
        return false;
    }
}
