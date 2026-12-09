package ide.bench;

import ide.ExternalProcess;
import ide.SurefireReportReader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Corre la suite del modulo tras el oraculo y decide suite_pasa sin contar los tests que ya
 * fallaban en el commit origen.
 */
public final class SuiteRun {

    private static final String REPORTS = "target/surefire-reports";

    public record Outcome(Boolean passed, Set<String> failedTests, ExternalProcess.Result process) {}

    private SuiteRun() {}

    /** Corre la suite en el modulo; el informe anterior se borra para no contar tests de otra pasada. */
    static Outcome run(
            Path worktreeDir, String javaHome, String dir, List<String> tokens, int timeoutSec, List<String> known)
            throws IOException, InterruptedException {
        return run(worktreeDir, javaHome, dir, tokens, timeoutSec, known, Map.of());
    }

    /** Corre la suite en el modulo con entorno extra para temporales aislados. */
    static Outcome run(
            Path worktreeDir,
            String javaHome,
            String dir,
            List<String> tokens,
            int timeoutSec,
            List<String> known,
            Map<String, String> extraEnv)
            throws IOException, InterruptedException {
        Path moduleDir = BenchProcess.execDir(worktreeDir, dir);
        deleteTree(moduleDir.resolve(REPORTS));
        ExternalProcess.Result res = BenchProcess.run(worktreeDir, javaHome, dir, tokens, timeoutSec, extraEnv);
        Set<String> failed = failedTests(moduleDir.resolve(REPORTS));
        return new Outcome(verdict(res, failed, known), failed, res);
    }

    /** true si pasa, false si falla algo que no fallaba ya, null si se agota el tiempo. */
    public static Boolean verdict(ExternalProcess.Result res, Set<String> failed, List<String> known) {
        if (res.timedOut()) {
            return null;
        }
        if (res.exitCode() == 0) {
            return Boolean.TRUE;
        }
        if (failed.isEmpty()) {
            return Boolean.FALSE;
        }
        Set<String> fresh = new TreeSet<>(failed);
        fresh.removeAll(known);
        return fresh.isEmpty();
    }

    public static Set<String> failedTests(Path reportsDir) {
        SurefireReportReader.Summary summary = SurefireReportReader.readDir(reportsDir);
        Set<String> failed = new TreeSet<>();
        for (SurefireReportReader.FailureDetail d : summary.failureDetails()) {
            failed.add(d.suiteKey());
        }
        return failed;
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
