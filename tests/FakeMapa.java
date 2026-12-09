import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Falso `ide` para los tests del banco. Con `mapa ... ficha` devuelve la ficha JSON de las
 * variables FAKE_MAPA_FICHA_TEXT y FAKE_MAPA_FICHA_FILES; con otra consulta apunta una linea en
 * .idefalso/mapa-uso.jsonl del directorio actual, salvo con --sin-registro.
 * FAKE_MAPA_LOG recibe una linea por llamada; FAKE_MAPA_FAIL hace que falle.
 */
public final class FakeMapa {

    public static void main(String[] args) throws Exception {
        List<String> a = List.of(args);
        String log = System.getenv("FAKE_MAPA_LOG");
        if (log != null && !log.isBlank()) {
            append(Path.of(log), String.join(" ", args) + "\n");
        }
        if (System.getenv("FAKE_MAPA_FAIL") != null) {
            System.err.println("FakeMapa: fallo pedido por FAKE_MAPA_FAIL");
            System.exit(2);
        }
        if (a.contains("ficha")) {
            String text = env("FAKE_MAPA_FICHA_TEXT", "Clase Calc\nmetodo add(int,int)");
            StringBuilder files = new StringBuilder();
            for (String f : env("FAKE_MAPA_FICHA_FILES", "src/main/java/Calc.java").split(",")) {
                if (!f.isBlank()) {
                    files.append(files.isEmpty() ? "" : ",").append('"').append(f.trim()).append('"');
                }
            }
            System.out.println("{\"texto\":\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                    + "\",\"ficheros\":[" + files + "]}");
            return;
        }
        if (!a.contains("--sin-registro")) {
            Path usage = Path.of(".idefalso", "mapa-uso.jsonl");
            Files.createDirectories(usage.getParent());
            String question = a.size() > 1 ? a.get(1) : "desconocida";
            append(usage, "{\"pregunta\":\"" + question + "\",\"resultados\":1,\"caracteres\":2,\"ms\":1}\n");
        }
        System.out.println("ok");
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }

    private static void append(Path file, String line) throws Exception {
        Files.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
