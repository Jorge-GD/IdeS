package ide.revision;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un diff unificado partido por fichero: su texto, y qué líneas se añadieron (en HEAD) y se borraron (en la base).
 * Se lee en streaming y se parte solo por \n, como hace git. El texto de un fichero que pasa del tope no se guarda:
 * queda marcado como sinTexto y la revisión lo cuenta como «no cupo».
 */
public final class DiffIndex {

    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@");
    private static final String CABECERA = "diff --git ";

    /** Tope de rangos de líneas que se guardan entre todos los ficheros (8 bytes cada uno): el índice no crece sin límite. */
    static final int MAX_RANGOS = 2_000_000;

    /** sinTexto: el diff de este fichero pasó del tope y no se guardó su texto; sus líneas sí están en el índice. */
    public record FileDiff(String path, String oldPath, String text, Lineas added, Lineas removed, boolean sinTexto) {}

    /** Números de línea guardados como rangos seguidos: un fichero entero añadido es un solo rango. Se rellena en orden. */
    public static final class Lineas {
        private int[] desde = new int[4];
        private int[] hasta = new int[4];
        private int rangos;
        private final int[] presupuesto;

        private Lineas(int[] presupuesto) {
            this.presupuesto = presupuesto;
        }

        void add(int linea) {
            if (rangos > 0 && hasta[rangos - 1] + 1 == linea) {
                hasta[rangos - 1] = linea;
                return;
            }
            if ((rangos > 0 && linea <= hasta[rangos - 1]) || presupuesto[0] <= 0) {
                return;
            }
            presupuesto[0]--;
            if (rangos == desde.length) {
                desde = Arrays.copyOf(desde, rangos * 2);
                hasta = Arrays.copyOf(hasta, rangos * 2);
            }
            desde[rangos] = linea;
            hasta[rangos++] = linea;
        }

        /** ¿Hay alguna línea guardada a tolerancia o menos de esta? */
        public boolean cerca(long linea, int tolerancia) {
            int lo = 0;
            int hi = rangos - 1;
            int primero = rangos;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (hasta[mid] >= linea - tolerancia) {
                    primero = mid;
                    hi = mid - 1;
                } else {
                    lo = mid + 1;
                }
            }
            return primero < rangos && desde[primero] <= linea + tolerancia;
        }
    }

    private final List<FileDiff> files;

    private DiffIndex(List<FileDiff> files) {
        this.files = files;
    }

    /** Un diff entero en memoria, sin topes. */
    public static DiffIndex parse(String diff) {
        try (Reader r = new StringReader(diff == null ? "" : diff)) {
            return parse(r, Integer.MAX_VALUE, Long.MAX_VALUE);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @param maxFileChars lo que se guarda del texto de un fichero; si pasa, el fichero queda sinTexto
     * @param maxTotalChars lo que se guarda en total; los ficheros que llegan cuando se acabó quedan sinTexto
     */
    public static DiffIndex parse(Reader reader, int maxFileChars, long maxTotalChars) throws IOException {
        List<FileDiff> out = new ArrayList<>();
        Section current = null;
        int[] presupuesto = {MAX_RANGOS};
        long guardado = 0;
        StringBuilder line = new StringBuilder();
        int limiteLinea = (int) Math.min(Integer.MAX_VALUE, (long) maxFileChars + 1);
        boolean quedaTexto = true;
        while (quedaTexto) {
            quedaTexto = leerLinea(reader, line, limiteLinea);
            if (!quedaTexto && line.isEmpty()) {
                break;
            }
            String l = line.toString();
            if (l.startsWith(CABECERA)) {
                if (current != null) {
                    guardado += current.guardado();
                    out.add(current.cerrar());
                }
                current = new Section(l, maxFileChars, maxTotalChars - guardado, presupuesto);
            } else if (current != null) {
                current.linea(l);
            }
        }
        if (current != null) {
            out.add(current.cerrar());
        }
        out.sort((a, b) -> a.path().compareTo(b.path()));
        return new DiffIndex(Collections.unmodifiableList(out));
    }

    /**
     * Lee hasta el siguiente \n (sin él). Falso si se acabó el texto antes de encontrarlo. Una línea más larga que
     * limite se corta: el fichero ya no cabrá, y así una línea enorme no llena la memoria.
     */
    private static boolean leerLinea(Reader reader, StringBuilder into, int limite) throws IOException {
        into.setLength(0);
        int c;
        while ((c = reader.read()) >= 0) {
            if (c == '\n') {
                return true;
            }
            if (into.length() < limite) {
                into.append((char) c);
            }
        }
        return false;
    }

    /** Un fichero del diff mientras se lee. */
    private static final class Section {
        private final String cabecera;
        private final int maxChars;
        private final long maxRestante;
        private final StringBuilder text = new StringBuilder();
        private final Lineas added;
        private final Lineas removed;
        private String oldPath = "";
        private String newPath = "";
        private String renameFrom = "";
        private String renameTo = "";
        private boolean enHunk;
        private boolean sinTexto;
        private int oldLine;
        private int newLine;

        Section(String cabecera, int maxChars, long maxRestante, int[] presupuesto) {
            this.cabecera = cabecera;
            this.maxChars = maxChars;
            this.maxRestante = maxRestante;
            this.added = new Lineas(presupuesto);
            this.removed = new Lineas(presupuesto);
            guardar(cabecera);
        }

        long guardado() {
            return text.length();
        }

        void linea(String l) {
            guardar(l);
            Matcher hunk = HUNK.matcher(l);
            if (hunk.find()) {
                enHunk = true;
                oldLine = Integer.parseInt(hunk.group(1));
                newLine = Integer.parseInt(hunk.group(2));
                return;
            }
            if (!enHunk) {
                if (l.startsWith("--- ")) {
                    oldPath = rutaDeCabecera(l.substring(4), "a/");
                } else if (l.startsWith("+++ ")) {
                    newPath = rutaDeCabecera(l.substring(4), "b/");
                } else if (l.startsWith("rename from ")) {
                    renameFrom = desescapar(l.substring("rename from ".length()));
                } else if (l.startsWith("rename to ")) {
                    renameTo = desescapar(l.substring("rename to ".length()));
                }
                return;
            }
            if (l.startsWith("+")) {
                added.add(newLine++);
            } else if (l.startsWith("-")) {
                removed.add(oldLine++);
            } else if (l.isEmpty() || l.startsWith(" ")) {
                oldLine++;
                newLine++;
            }
        }

        private void guardar(String l) {
            if (sinTexto) {
                return;
            }
            if (text.length() + l.length() + 1 > maxChars || text.length() + l.length() + 1 > maxRestante) {
                sinTexto = true;
                text.setLength(0);
                text.trimToSize();
                return;
            }
            text.append(l).append('\n');
        }

        FileDiff cerrar() {
            String oldP = oldPath.isEmpty() ? renameFrom : oldPath;
            String newP = newPath.isEmpty() ? renameTo : newPath;
            if (newP.isEmpty() && oldP.isEmpty()) {
                newP = mismoNombreDeLaCabecera(cabecera.substring(CABECERA.length()));
            }
            String path = newP.isEmpty() ? oldP : newP;
            String texto = sinTexto ? "" : text.toString().stripTrailing() + "\n";
            return new FileDiff(path, oldP.equals(path) ? "" : oldP, texto, added, removed, sinTexto);
        }
    }

    /** El nombre de una línea --- o +++: sin el prefijo a/ o b/, y sin el TAB que git pone tras un nombre con espacios. */
    private static String rutaDeCabecera(String raw, String prefijo) {
        if (raw.startsWith("/dev/null")) {
            return "";
        }
        String nombre = desescapar(raw.endsWith("\t") ? raw.substring(0, raw.length() - 1) : raw);
        return nombre.startsWith(prefijo) ? nombre.substring(prefijo.length()) : "";
    }

    /** «a/X b/X»: sin ---/+++ (un binario) y sin renombrar, los dos nombres son iguales; con comillas, el primero basta. */
    private static String mismoNombreDeLaCabecera(String header) {
        if (header.startsWith("\"")) {
            int fin = finDeComillas(header);
            String primero = fin < 0 ? "" : desescapar(header.substring(0, fin + 1));
            return primero.startsWith("a/") ? primero.substring(2) : "";
        }
        int len = (header.length() - 5) / 2;
        return len > 0 && header.startsWith("a/") ? header.substring(2, 2 + len) : "";
    }

    private static int finDeComillas(String s) {
        for (int i = 1; i < s.length(); i++) {
            if (s.charAt(i) == '\\') {
                i++;
            } else if (s.charAt(i) == '"') {
                return i;
            }
        }
        return -1;
    }

    /**
     * Un nombre tal como lo escribe git: con comillas si lleva comillas o caracteres de control, y dentro el formato de C
     * (\n, \t, \", \\ y bytes en octal \303\261). Sin comillas, tal cual.
     */
    static String desescapar(String raw) {
        if (raw.length() < 2 || raw.charAt(0) != '"' || raw.charAt(raw.length() - 1) != '"') {
            return raw;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        String s = raw.substring(1, raw.length() - 1);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                bytes.writeBytes(String.valueOf(c).getBytes(StandardCharsets.UTF_8));
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'a' -> bytes.write(7);
                case 'b' -> bytes.write(8);
                case 'f' -> bytes.write(12);
                case 'n' -> bytes.write(10);
                case 'r' -> bytes.write(13);
                case 't' -> bytes.write(9);
                case 'v' -> bytes.write(11);
                case '"', '\\' -> bytes.write(n);
                default -> {
                    if (n >= '0' && n <= '7') {
                        int valor = n - '0';
                        for (int k = 0; k < 2 && i + 1 < s.length() && s.charAt(i + 1) >= '0' && s.charAt(i + 1) <= '7'; k++) {
                            valor = valor * 8 + (s.charAt(++i) - '0');
                        }
                        bytes.write(valor);
                    } else {
                        bytes.write('\\');
                        bytes.writeBytes(String.valueOf(n).getBytes(StandardCharsets.UTF_8));
                    }
                }
            }
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    public List<FileDiff> files() {
        return files;
    }

    /** El fichero del diff con ese nombre, nuevo o antiguo (un renombrado se encuentra por los dos). */
    public Optional<FileDiff> file(String path) {
        for (FileDiff f : files) {
            if (f.path().equals(path) || f.oldPath().equals(path)) {
                return Optional.of(f);
            }
        }
        return Optional.empty();
    }

    /** El nombre que tiene el fichero en la base: el antiguo si se renombró. */
    public String pathInBase(String path) {
        return file(path).filter(f -> !f.oldPath().isEmpty() && f.path().equals(path)).map(FileDiff::oldPath).orElse(path);
    }
}
