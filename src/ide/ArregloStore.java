package ide;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Properties;

/**
 * Guarda el ultimo intento de «Arreglar con el test que decide» de cada repo, para que --reintentar
 * sepa la tarea, el test, el numero de intento y el fallo anterior.
 */
public final class ArregloStore {

    public record Estado(String tarea, String test, int intento, String resultado, String fallo) {}

    private final AppConfig config;

    public ArregloStore(AppConfig config) {
        this.config = config;
    }

    /** Devuelve el ultimo intento del repo o null si no hay ninguno. */
    public Estado read(String repoId) throws IOException {
        Path file = config.arregloFile(repoId);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        Properties props = new Properties();
        try (StringReader reader = new StringReader(Files.readString(file, StandardCharsets.UTF_8))) {
            props.load(reader);
        }
        int intento;
        try {
            intento = Integer.parseInt(props.getProperty("intento", "1").trim());
        } catch (NumberFormatException e) {
            intento = 1;
        }
        return new Estado(
                props.getProperty("tarea", ""),
                props.getProperty("test", ""),
                intento,
                props.getProperty("resultado", ""),
                props.getProperty("fallo", ""));
    }

    public void write(String repoId, Estado estado) throws IOException {
        Properties props = new Properties();
        props.setProperty("tarea", estado.tarea());
        props.setProperty("test", estado.test());
        props.setProperty("intento", Integer.toString(estado.intento()));
        props.setProperty("resultado", estado.resultado());
        props.setProperty("fallo", estado.fallo());
        props.setProperty("actualizado", Instant.now().toString());
        StringWriter sw = new StringWriter();
        props.store(sw, "IdeFalso arreglo con el test que decide");
        Path target = config.arregloFile(repoId);
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling("arreglo.properties.tmp." + ProcessHandle.current().pid());
        Files.writeString(tmp, sw.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }
}
