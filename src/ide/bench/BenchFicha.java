package ide.bench;

import ide.CommandLine;
import ide.ExternalProcess;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ficha de contexto que `ide mapa ficha --json` calcula desde la instruccion: el texto que va
 * en el prompt y los ficheros que nombra.
 */
public record BenchFicha(String text, List<String> files) {

    private static final String MAIN_DIR = "src/main/";

    public BenchFicha {
        files = List.copyOf(files);
    }

    /** Pide la ficha a `<lanzador> mapa ficha --json --sin-registro` sobre el worktree dado. */
    public static BenchFicha fetch(List<String> launcher, Path worktree, Path instructionFile, int timeoutSec)
            throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(launcher);
        cmd.addAll(List.of("mapa", "--dir", worktree.toString(), "ficha",
                "--instruccion", instructionFile.toString(), "--json", "--sin-registro"));
        ExternalProcess.Result res = ExternalProcess.run(
                CommandLine.prepareForExecution(cmd, List.of()), worktree, timeoutSec * 1000L);
        if (res.timedOut()) {
            throw new IOException("ide mapa ficha agotó el tiempo (" + timeoutSec + " s)");
        }
        if (res.exitCode() != 0) {
            throw new IOException("ide mapa ficha falló (código " + res.exitCode() + "): "
                    + abbreviate(res.stderr().isBlank() ? res.stdout() : res.stderr()));
        }
        return parse(res.stdout());
    }

    public static BenchFicha parse(String json) {
        Map<String, Object> obj = BenchJson.parseObject(json == null ? "" : json.trim())
                .orElseThrow(() -> new IllegalArgumentException("La ficha no es un JSON válido: " + abbreviate(json)));
        if (!(obj.get("texto") instanceof String text)) {
            throw new IllegalArgumentException("La ficha no trae el campo 'texto': " + abbreviate(json));
        }
        List<String> files = new ArrayList<>();
        if (obj.get("ficheros") instanceof List<?> raw) {
            for (Object item : raw) {
                if (item instanceof String name) {
                    files.add(normalize(name));
                }
            }
        }
        return new BenchFicha(text, files);
    }

    /** Si la ficha nombra alguno de los ficheros de src/main que cambio el commit origen. */
    public boolean covers(List<String> changedFiles) {
        Set<String> inFicha = new HashSet<>(files);
        for (String changed : changedFiles) {
            String path = normalize(changed);
            if (path.contains(MAIN_DIR) && inFicha.contains(path)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String path) {
        String s = path.replace('\\', '/').trim();
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        return s;
    }

    private static String abbreviate(String raw) {
        String s = raw == null ? "" : raw.trim();
        return s.length() <= 120 ? s : s.substring(0, 117) + "...";
    }
}
