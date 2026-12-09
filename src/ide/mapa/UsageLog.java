package ide.mapa;

import ide.bench.BenchJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Registro de uso de {@code ide mapa}: una linea JSON por llamada en {@code <dir>/.idefalso/mapa-uso.jsonl}.
 */
final class UsageLog {

    static final String FILE = ".idefalso/mapa-uso.jsonl";

    private UsageLog() {}

    static void append(Path dir, String question, List<String> args, int results, int characters, long millis)
            throws IOException {
        Path file = dir.resolve(FILE);
        Files.createDirectories(file.getParent());
        String line = BenchJson.objectBuilder()
                .field("ts", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString())
                .field("pregunta", question)
                .field("args", args)
                .field("resultados", results)
                .field("caracteres", characters)
                .field("ms", millis)
                .build();
        Files.writeString(file, line + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
