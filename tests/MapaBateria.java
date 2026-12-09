import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;

/**
 * Lanza la bateria de calidad del grafo de llamadas de {@code ide mapa}: compila {@code src/} y
 * {@code tests/MapaBateriaRun.java} y los ejecuta en otra JVM (este fichero no depende de {@code src/}).
 *
 * <pre>java tests/MapaBateria.java &lt;dir-repo&gt; &lt;dir-classes&gt; [--salida &lt;fichero&gt;]</pre>
 *
 * Compara las aristas de {@code ide mapa} (solo {@code src/main}) con las de los {@code .class}; ver
 * {@code MapaBateriaRun} para el detalle de la comparacion.
 */
public final class MapaBateria {

    private static final Path WORKSPACE = Path.of("").toAbsolutePath().normalize();
    private static final Path CLASSES = WORKSPACE.resolve(".test-home/mapa-bateria-classes");

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Uso: java tests/MapaBateria.java <dir-repo> <dir-classes> [--salida <fichero>]");
            System.exit(1);
        }
        Path repo = Path.of(args[0]).toAbsolutePath().normalize();
        Path output = args.length >= 4 && "--salida".equals(args[2])
                ? Path.of(args[3]).toAbsolutePath().normalize()
                : WORKSPACE.resolve(".test-home/mapa-bateria-" + repo.getFileName() + ".txt");
        compileSources();
        List<String> cmd = new ArrayList<>(List.of(
                ProcessHandle.current().info().command().orElse("java"), "-cp", CLASSES.toString(),
                "MapaBateriaRun", repo.toString(), Path.of(args[1]).toAbsolutePath().normalize().toString(), output.toString()));
        System.exit(new ProcessBuilder(cmd).directory(WORKSPACE.toFile()).inheritIO().start().waitFor());
    }

    private static void compileSources() throws IOException {
        Files.createDirectories(CLASSES);
        var javac = ToolProvider.findFirst("javac").orElseThrow(() -> new IllegalStateException("No hay javac en el JDK"));
        List<String> javacArgs = new ArrayList<>(List.of("-encoding", "UTF-8", "-d", CLASSES.toString()));
        try (Stream<Path> walk = Files.walk(WORKSPACE.resolve("src"))) {
            walk.filter(p -> p.toString().endsWith(".java")).map(Path::toString).forEach(javacArgs::add);
        }
        javacArgs.add(WORKSPACE.resolve("tests/MapaBateriaRun.java").toString());
        if (javac.run(System.out, System.err, javacArgs.toArray(String[]::new)) != 0) {
            throw new IllegalStateException("Error compilando src/ y MapaBateriaRun.java");
        }
    }
}
