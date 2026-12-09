package ide.bench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Uso de `ide mapa` por el agente: el registro .idefalso/mapa-uso.jsonl del worktree se copia a
 * la carpeta de la ejecucion y se cuenta por tipo de pregunta.
 */
public record MapaUsage(int queries, Map<String, Integer> types) {

    private static final String RELATIVE = ".idefalso/mapa-uso.jsonl";

    public static MapaUsage collect(Path worktree, Path runDir) throws IOException {
        Path log = worktree.resolve(RELATIVE);
        Map<String, Integer> types = new LinkedHashMap<>();
        int queries = 0;
        if (Files.isRegularFile(log)) {
            Files.createDirectories(runDir);
            Files.copy(log, runDir.resolve("mapa-uso.jsonl"), StandardCopyOption.REPLACE_EXISTING);
            for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                queries++;
                String type = BenchJson.parseObject(line)
                        .map(o -> o.get("pregunta"))
                        .map(String::valueOf)
                        .orElse("desconocida");
                types.merge(type, 1, Integer::sum);
            }
        }
        return new MapaUsage(queries, types);
    }
}
