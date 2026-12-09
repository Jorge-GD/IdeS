package ide.bench;

import ide.CommandLine;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Comando de la suite del modulo para una tarea: completa, o solo los tests de los paquetes de
 * src/main que tocó el agente. Si la tarea no trae suite.cmd, sale del oraculo quitandole -Dtest.
 */
public final class SuiteSpec {

    private static final String TEST_FLAG = "-Dtest=";
    private static final String NO_TESTS_FLAG = "-Dsurefire.failIfNoSpecifiedTests=false";
    private static final String MAIN_DIR = "src/main/java/";

    private SuiteSpec() {}

    public static Optional<List<String>> command(BenchTask task, List<String> touchedFiles) {
        List<String> base = baseCommand(task);
        if (base.isEmpty()) {
            return Optional.empty();
        }
        if (BenchTask.SUITE_FULL.equals(task.suiteMode())) {
            return Optional.of(base);
        }
        TreeSet<String> patterns = packagePatterns(touchedFiles);
        if (patterns.isEmpty()) {
            return Optional.empty();
        }
        List<String> cmd = new ArrayList<>(base);
        if (!cmd.contains(NO_TESTS_FLAG)) {
            cmd.add(NO_TESTS_FLAG);
        }
        cmd.add(TEST_FLAG + String.join(",", patterns));
        return Optional.of(cmd);
    }

    private static List<String> baseCommand(BenchTask task) {
        if (!task.suiteCmd().isEmpty()) {
            return CommandLine.splitCommand(task.suiteCmd());
        }
        List<String> tokens = CommandLine.splitCommand(task.oracleCmd());
        List<String> withoutTest = new ArrayList<>(tokens);
        boolean removed = withoutTest.removeIf(t -> t.startsWith(TEST_FLAG));
        return removed ? withoutTest : List.of();
    }

    private static TreeSet<String> packagePatterns(List<String> touchedFiles) {
        TreeSet<String> patterns = new TreeSet<>();
        for (String raw : touchedFiles) {
            String path = raw.replace('\\', '/');
            int at = path.indexOf(MAIN_DIR);
            if (at < 0 || !path.endsWith(".java") || (at > 0 && path.charAt(at - 1) != '/')) {
                continue;
            }
            String relative = path.substring(at + MAIN_DIR.length());
            int slash = relative.lastIndexOf('/');
            if (slash > 0) {
                patterns.add(relative.substring(0, slash) + "/*");
            }
        }
        return patterns;
    }
}
