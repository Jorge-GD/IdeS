package ide.revision;

import ide.AppConfig;
import ide.pr.SimpleJson;
import ide.server.JsonWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * La última revisión de cada repo: un fichero (repos/&lt;id&gt;/revision.json) escrito de una vez, como UltimoStore.
 * El resultado es un mapa de JSON: lo que se guarda es lo mismo que enseñan la orden y los puntos HTTP.
 */
public final class RevisionStore {

    private final AppConfig config;

    public RevisionStore(AppConfig config) {
        this.config = config;
    }

    public Optional<Map<String, Object>> read(String repoId) throws IOException {
        Path file = config.revisionFile(repoId);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(SimpleJson.parseObject(Files.readString(file, StandardCharsets.UTF_8)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    public void write(String repoId, Map<String, Object> result) throws IOException {
        AppConfig.writeStringAtomically(config.revisionFile(repoId), toJson(result));
    }

    public static String toJson(Map<String, Object> result) {
        JsonWriter jw = new JsonWriter();
        value(jw, result);
        return jw.toString();
    }

    private static void value(JsonWriter jw, Object v) {
        if (v == null) {
            jw.nullValue();
        } else if (v instanceof Map<?, ?> map) {
            jw.beginObject();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                jw.name(String.valueOf(e.getKey()));
                value(jw, e.getValue());
            }
            jw.endObject();
        } else if (v instanceof List<?> list) {
            jw.beginArray();
            for (Object item : list) {
                value(jw, item);
            }
            jw.endArray();
        } else if (v instanceof String s) {
            jw.stringValue(s);
        } else if (v instanceof Boolean b) {
            jw.boolValue(b);
        } else if (v instanceof Double || v instanceof Float) {
            jw.numberValue(((Number) v).doubleValue());
        } else if (v instanceof Number n) {
            jw.numberValue(n.longValue());
        } else {
            jw.stringValue(String.valueOf(v));
        }
    }

    /** Un mapa que conserva el orden en que se escriben los campos. */
    public static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }
}
