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
        boolean suite = args.length == 1 && "--suite".equals(args[0]);
        boolean empty = args.length == 1 && "--empty".equals(args[0]);
        boolean failBuild = args.length == 1 && "--fail-build".equals(args[0]);
        if (args.length != 1) {
            System.err.println("Uso: BenchOracleRunner <ClaseTest> | --suite | --empty | --fail-build");
            System.exit(2);
        }
        if (empty) {
            return;
        }
        if (failBuild) {
            System.out.println("[ERROR] Plugin org.example:missing:1.0 could not be resolved");
            System.exit(1);
        }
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
            if (suite) {
                System.exit(runSuite(workDir, outDir, loader));
            }
            Path reports = workDir.resolve("target").resolve("surefire-reports");
            Files.createDirectories(reports);
            String clsName = args[0];
            String failure = null;
            try {
                runMain(Class.forName(clsName, true, loader));
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                failure = String.valueOf(cause);
                String kind = cause instanceof AssertionError ? "failure" : "error";
                String body = "<testcase classname=\"" + clsName + "\" name=\"main\"><" + kind + " message=\""
                        + failure.replace("\"", "'") + "\"/></testcase>";
                Files.writeString(reports.resolve("TEST-" + clsName + ".xml"),
                        "<testsuite name=\"" + clsName + "\">" + body + "</testsuite>");
                cause.printStackTrace(System.err);
                System.exit(1);
            }
            String body = "<testcase classname=\"" + clsName + "\" name=\"main\"/>";
            Files.writeString(reports.resolve("TEST-" + clsName + ".xml"),
                    "<testsuite name=\"" + clsName + "\">" + body + "</testsuite>");
        }
    }

    private static void runMain(Class<?> cls) throws Exception {
        Method main = cls.getMethod("main", String[].class);
        main.invoke(null, (Object) new String[0]);
    }

    /** Corre todas las clases *Test y escribe un informe tipo surefire por clase en target/surefire-reports. */
    private static int runSuite(Path workDir, Path outDir, URLClassLoader loader) throws Exception {
        Path reports = workDir.resolve("target").resolve("surefire-reports");
        Files.createDirectories(reports);
        List<String> classes = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(outDir)) {
            walk.filter(p -> p.toString().endsWith("Test.class")).sorted().forEach(p -> {
                String rel = outDir.relativize(p).toString();
                classes.add(rel.substring(0, rel.length() - ".class".length()).replace('/', '.').replace('\\', '.'));
            });
        }
        int failures = 0;
        for (String name : classes) {
            String failure = null;
            try {
                runMain(Class.forName(name, true, loader));
            } catch (InvocationTargetException e) {
                failure = String.valueOf(e.getCause());
            }
            String body = failure == null
                    ? "<testcase classname=\"" + name + "\" name=\"main\"/>"
                    : "<testcase classname=\"" + name + "\" name=\"main\"><failure message=\"" + failure.replace("\"", "'") + "\"/></testcase>";
            Files.writeString(reports.resolve("TEST-" + name + ".xml"), "<testsuite name=\"" + name + "\">" + body + "</testsuite>");
            if (failure != null) {
                failures++;
                System.err.println("FALLA " + name + ": " + failure);
            }
        }
        System.out.println("Suite: " + classes.size() + " clases, " + failures + " fallo(s)");
        return failures == 0 ? 0 : 1;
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
