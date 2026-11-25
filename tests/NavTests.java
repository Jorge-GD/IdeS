import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;

public final class NavTests {

    private static final Path WORKSPACE = Path.of("").toAbsolutePath().normalize();
    private static final Path CLASSES_DIR = WORKSPACE.resolve(".test-home/nav-classes");
    private static final String JAVA_EXE = ProcessHandle.current().info().command().orElse("java");

    public static void main(String[] args) throws Exception {
        deleteTree(CLASSES_DIR);
        Files.createDirectories(CLASSES_DIR);
        compileAll();

        List<String> cmd = new ArrayList<>();
        cmd.add(JAVA_EXE);
        for (String vmArg : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (vmArg.startsWith("-Xmx") || vmArg.startsWith("-Xms") || vmArg.startsWith("-XX:")) {
                cmd.add(vmArg);
            }
        }
        cmd.add("-cp");
        cmd.add(CLASSES_DIR.toString());
        cmd.add("NavSuite");
        cmd.addAll(List.of(args));

        Process proc = new ProcessBuilder(cmd)
                .directory(WORKSPACE.toFile())
                .inheritIO()
                .start();
        System.exit(proc.waitFor());
    }

    private static void compileAll() throws IOException {
        var javac = ToolProvider.findFirst("javac")
                .orElseThrow(() -> new IllegalStateException("No se encontró javac en el JDK"));
        List<String> javacArgs = new ArrayList<>();
        javacArgs.add("-encoding");
        javacArgs.add("UTF-8");
        javacArgs.add("-d");
        javacArgs.add(CLASSES_DIR.toString());
        try (Stream<Path> walk = Files.walk(WORKSPACE.resolve("src"))) {
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .map(Path::toString)
                    .forEach(javacArgs::add);
        }
        javacArgs.add(WORKSPACE.resolve("tests/NavSuite.java").toString());
        int rc = javac.run(System.out, System.err, javacArgs.toArray(String[]::new));
        if (rc != 0) {
            throw new IllegalStateException("Error compilando src/ y NavSuite.java (código " + rc + ")");
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }
}
