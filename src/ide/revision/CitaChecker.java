package ide.revision;

import ide.SecretRedactor;
import ide.revision.RevisionResponse.Hallazgo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Comprueba, sin modelo, que la cita de cada hallazgo está en el código: el texto sale de git, no del disco; se comparan
 * sin espacios y con las mayúsculas exactas.
 */
public final class CitaChecker {

    public static final int TOLERANCIA = 3;
    public static final int MAX_APARICIONES = 50;
    private static final Pattern ESPACIOS = Pattern.compile("(?U)\\s+");

    /** El texto de un fichero en un lado: «nuevo» es HEAD y «antes» es la base. Vacío si git no lo da. */
    @FunctionalInterface
    public interface Fuente {
        Optional<String> texto(String fichero, String lado);
    }

    public record Comprobado(
            Hallazgo hallazgo,
            String fichero,
            long linea,
            boolean lineaCorregida,
            long lineaDicha,
            boolean enCambio) {}

    private CitaChecker() {}

    /** Un hallazgo cuya cita sale, con su línea ya corregida; vacío si la cita no sale. */
    public static Optional<Comprobado> comprobar(Hallazgo h, Fuente fuente, DiffIndex diff) {
        if (SecretRedactor.redact(h.cita()).hasRedactions()) {
            return Optional.empty();
        }
        for (String fichero : candidatos(h.fichero())) {
            Optional<String> texto = fuente.texto(fichero, h.lado());
            if (texto.isPresent()) {
                return comprobarEn(h, fichero, texto.get(), diff);
            }
        }
        return Optional.empty();
    }

    private static Optional<Comprobado> comprobarEn(Hallazgo h, String fichero, String texto, DiffIndex diff) {
        String cita = ESPACIOS.matcher(h.cita()).replaceAll("");
        List<Integer> apariciones = buscar(texto, cita);
        if (apariciones.isEmpty()) {
            return Optional.empty();
        }
        long linea = h.linea();
        boolean corregida = false;
        if (apariciones.stream().noneMatch(a -> Math.abs(a - h.linea()) <= TOLERANCIA)) {
            linea = apariciones.stream().min((a, b) -> {
                long da = Math.abs(a - h.linea());
                long db = Math.abs(b - h.linea());
                return da != db ? Long.compare(da, db) : Integer.compare(a, b);
            }).orElseThrow();
            corregida = true;
        }
        return Optional.of(new Comprobado(h, fichero, linea, corregida, h.linea(), enCambio(diff, fichero, h.lado(), linea)));
    }

    /**
     * Los nombres que puede tener el fichero en el repo, del más literal al más normalizado: como lo escribió el agente, con
     * «\» como «/» y sin espacios en los extremos. Así un fichero cuyo nombre lleva «\», tabulador, salto de línea o espacios
     * al principio o al final también sale. Vacío si no vale: un fichero absoluto, con unidad o con «..» no se lee.
     */
    static List<String> candidatos(String fichero) {
        if (fichero == null || fichero.indexOf('\0') >= 0) {
            return List.of();
        }
        String conBarras = fichero.replace('\\', '/');
        String limpio = conBarras.trim();
        if (limpio.isEmpty() || conBarras.startsWith("/") || limpio.startsWith("/") || limpio.matches("(?s)^[A-Za-z]:.*")) {
            return List.of();
        }
        for (String segmento : (conBarras + "/" + limpio).split("/", -1)) {
            if (segmento.equals("..")) {
                return List.of();
            }
        }
        Set<String> out = new LinkedHashSet<>();
        for (String f : List.of(fichero, conBarras, limpio)) {
            String sin = f;
            while (sin.startsWith("./")) {
                sin = sin.substring(2);
            }
            if (!sin.isEmpty()) {
                out.add(sin);
            }
        }
        return List.copyOf(out);
    }

    /** Las líneas (desde 1) donde empieza cada aparición de la cita, hasta 50. Los espacios no cuentan. */
    static List<Integer> buscar(String texto, String citaSinEspacios) {
        String[] lineas = texto.split("\n", -1);
        StringBuilder junto = new StringBuilder();
        List<Integer> inicios = new ArrayList<>();
        List<Integer> numeros = new ArrayList<>();
        for (int i = 0; i < lineas.length; i++) {
            String sin = ESPACIOS.matcher(lineas[i]).replaceAll("");
            if (sin.isEmpty()) {
                continue;
            }
            inicios.add(junto.length());
            numeros.add(i + 1);
            junto.append(sin);
        }
        List<Integer> out = new ArrayList<>();
        int from = 0;
        while (out.size() < MAX_APARICIONES) {
            int at = junto.indexOf(citaSinEspacios, from);
            if (at < 0) {
                break;
            }
            out.add(numeros.get(lineaDe(inicios, at)));
            from = at + 1;
        }
        return out;
    }

    private static int lineaDe(List<Integer> inicios, int offset) {
        int lo = 0;
        int hi = inicios.size() - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (inicios.get(mid) <= offset) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }

    private static boolean enCambio(DiffIndex diff, String fichero, String lado, long linea) {
        return diff.file(fichero).map(f -> ("antes".equals(lado) ? f.removed() : f.added()).cerca(linea, TOLERANCIA)).orElse(false);
    }
}
