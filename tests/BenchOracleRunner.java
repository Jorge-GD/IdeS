import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;

public final class BenchOracleRunner {

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("Uso: BenchOracleRunner <ClaseTest>");
            System.exit(2);
        }
        String testClass = args[0];
        Path workDir = Path.of("").toAbsolutePath().normalize();
        Path outDir = workDir.resolve(".oracle-out");
        Files.createDirectories(outDir);

        List<String> sources = new ArrayList<>();
        collectJavaFiles(workDir.resolve("src"), sources);
        collectJavaFiles(workDir.resolve("tests"), sources);
        if (sources.isEmpty()) {
            System.err.println("No se encontraron ficheros .java en src/ ni tests/");
            System.exit(1);
        }

        var javac = ToolProvider.findFirst("javac")
                .orElseThrow(() -> new IllegalStateException("Falta javac en el JDK"));
        List<String> javacArgs = new ArrayList<>();
        javacArgs.add("-encoding");
        javacArgs.add("UTF-8");
        javacArgs.add("-d");
        javacArgs.add(outDir.toString());
        javacArgs.addAll(sources);

        int rc = javac.run(System.out, System.err, javacArgs.toArray(String[]::new));
        if (rc != 0) {
            System.exit(rc);
        }

        try (URLClassLoader loader = new URLClassLoader(new URL[]{outDir.toUri().toURL()})) {
            Class<?> cls = Class.forName(testClass, true, loader);
            Method main = cls.getMethod("main", String[].class);
            main.invoke(null, (Object) new String[0]);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            cause.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void collectJavaFiles(Path root, List<String> out) throws IOException {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .map(Path::toString)
                    .sorted()
                    .forEach(out::add);
        }
    }
}
