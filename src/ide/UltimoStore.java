package ide;

import ide.server.JsonWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Optional;

/**
 * El ultimo resultado de una tarea de escritura de cada repo, en disco junto al estado del repo. Lo escribe quien
 * lanzo la tarea, la orden (`ide ask --write`) o el servidor, y lo lee el servidor: por eso vive en un fichero y no en memoria.
 * El fichero guarda la respuesta de GET /api/agent/ultimo tal cual (repo, hay, los campos del resultado, rama y hora).
 */
public final class UltimoStore {

    private final AppConfig config;

    public UltimoStore(AppConfig config) {
        this.config = config;
    }

    /** La respuesta de GET /api/agent/ultimo con resultado, o vacio si no hay. */
    public Optional<String> read(String repoId) throws IOException {
        Path file = config.ultimoFile(repoId);
        return Files.isRegularFile(file) ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : Optional.empty();
    }

    /** Guarda el resultado con la rama en que acabo y la hora de ahora, de una vez (fichero temporal y rename). */
    public void write(String repoId, ArregloService.Resultado resultado, String rama) throws IOException {
        JsonWriter jw = new JsonWriter().beginObject().field("repo", repoId).field("hay", true);
        ArregloJson.write(jw, resultado);
        String json = jw.field("rama", rama).field("hora", Instant.now().toString()).endObject().toString();
        Path target = config.ultimoFile(repoId);
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling("ultimo.json.tmp." + ProcessHandle.current().pid());
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Borra el resultado: cerrar la tarjeta, descartar todo, cerrar la tarea o empezar otra tarea de escritura. */
    public void forget(String repoId) throws IOException {
        Files.deleteIfExists(config.ultimoFile(repoId));
    }
}
