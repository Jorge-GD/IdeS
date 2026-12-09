import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Properties;

/**
 * Programa falso de 'gh' para tests dentro de la jaula.
 */
public final class FakeGh {

    private FakeGh() {}

    public static void main(String[] args) throws Exception {
        String logPath = System.getenv("FAKE_GH_LOG");
        if (logPath != null && !logPath.isBlank()) {
            Path lp = Path.of(logPath);
            if (lp.getParent() != null) {
                Files.createDirectories(lp.getParent());
            }
            Files.writeString(lp, String.join("|", args) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }

        if (args.length == 1 && "--version".equals(args[0])) {
            System.out.println("gh version 2.91.0 (fake)");
            return;
        }

        String specPath = System.getenv("FAKE_GH_SPEC");
        Properties props = new Properties();
        if (specPath != null && !specPath.isBlank() && Files.isRegularFile(Path.of(specPath))) {
            try (StringReader sr = new StringReader(Files.readString(Path.of(specPath), StandardCharsets.UTF_8))) {
                props.load(sr);
            }
        }

        if (args.length >= 2 && "pr".equals(args[0]) && "view".equals(args[1])) {
            emit(props, "pr.view");
            return;
        }
        if (args.length >= 2 && "pr".equals(args[0]) && "checks".equals(args[1])) {
            // La cuenta por bucket que pide prueba-vdi.ps1 (--json bucket) puede tener su propio guion: pr.checks.bucket.*
            boolean soloBucket = java.util.Arrays.asList(args).contains("bucket");
            boolean guionPropio = props.stringPropertyNames().stream().anyMatch(k -> k.startsWith("pr.checks.bucket."));
            emit(props, soloBucket && guionPropio ? "pr.checks.bucket" : "pr.checks");
            return;
        }
        if (args.length >= 2 && "pr".equals(args[0]) && "create".equals(args[1])) {
            emit(props, "pr.create");
            return;
        }
        if (args.length >= 2 && "run".equals(args[0]) && "view".equals(args[1])) {
            emit(props, "run.view");
            return;
        }
        if (args.length >= 2 && "auth".equals(args[0]) && "status".equals(args[1])) {
            emit(props, "auth.status");
            return;
        }

        System.err.println("FakeGh: comando no soportado: " + String.join(" ", args));
        System.exit(2);
    }

    private static void emit(Properties props, String key) throws IOException, InterruptedException {
        long sleepMs = Long.parseLong(props.getProperty(key + ".sleepMs", "0").trim());
        if (sleepMs > 0) {
            Thread.sleep(sleepMs);
        }
        int exit = Integer.parseInt(props.getProperty(key + ".exit", "0").trim());
        String file = props.getProperty(key + ".file", "").trim();
        String stdout = !file.isEmpty() && Files.isRegularFile(Path.of(file))
                ? Files.readString(Path.of(file), StandardCharsets.UTF_8)
                : props.getProperty(key + ".stdout", "");
        String stderr = props.getProperty(key + ".stderr", "");
        if (!stdout.isEmpty()) {
            System.out.print(stdout);
            if (!stdout.endsWith("\n")) {
                System.out.println();
            }
        }
        if (!stderr.isEmpty()) {
            System.err.print(stderr);
            if (!stderr.endsWith("\n")) {
                System.err.println();
            }
        }
        System.exit(exit);
    }
}
