import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fase 1 de M0: que formato de ficha de {@code ide mapa} lee mejor un modelo. F1 es un bloque por metodo y F2, una
 * arista por linea.
 *
 * <pre>
 * java tests/MapaFase1.java test
 * java tests/MapaFase1.java preguntas --classes D --jsoup D --lang D --trabajo D --salida F
 * java tests/MapaFase1.java medir --preguntas F --salida F --cwd D [--agente claude|agy] [--repeticiones 3] [--tope USD] [--solo q01,q02]
 * java tests/MapaFase1.java resumen [--haiku F] [--hydrogen F] [--indulgente preguntas.jsonl]
 * </pre>
 */
public final class MapaFase1 {

    private static final long SEMILLA = 20261201L;
    private static final long TIEMPO_MAXIMO_SEGUNDOS = 180;

    enum Formato { F1, F2 }

    record Lista(List<String> etiquetas, boolean dudosa, boolean recortada) {}

    record Necesidad(String metodo, boolean llamadores, Set<String> esperado) {}

    record Nota(boolean acierto, Double precision, Double exhaustividad) {}

    record Respuesta(String texto, long tokensEntrada, long tokensSalida, Double coste) {}

    record Pregunta(String id, String repo, String tipo, String texto, List<String> respuesta, String instruccion,
                    String traza, String fichaF1, String fichaF2) {

        String ficha(Formato formato) {
            return formato == Formato.F1 ? fichaF1 : fichaF2;
        }
    }

    record Llamada(int pregunta, int repeticion, Formato formato) {}

    record Pareada(double media, double ee) {}

    /** La logica pura: normalizar y corregir respuestas, validar una ficha y la estadistica. */
    static final class Logica {

        private static final Pattern ETIQUETA = Pattern.compile("[A-Za-z_][A-Za-z0-9_$]*(?:\\.[A-Za-z_][A-Za-z0-9_$]*)+/\\d+");
        private static final Pattern VINETA = Pattern.compile("^(?:[-*•·]+|\\d+[.)])\\s+");
        private static final Pattern ENVOLTURA = Pattern.compile("^[(\\[«\"']+|[?.,;:)\\]»\"']+$");
        private static final Pattern PRIMERA_PALABRA = Pattern.compile("[a-z]+");
        private static final Pattern MAS_F1 = Pattern.compile("(?:^| )\\+(\\d+) más$");
        private static final Pattern MAS_LLAMADORES_F2 = Pattern.compile("\\+(\\d+) más -> (\\S+)");
        private static final Pattern MAS_LLAMADOS_F2 = Pattern.compile("(\\S+) -> \\+(\\d+) más");
        private static final Pattern ARISTA_F2 = Pattern.compile("(\\S+) -> (\\S+)");
        private static final String LLAMADO_POR = "  llamado por: ";
        private static final String LLAMA_A = "  llama a: ";

        /**
         * Los {@code Clase.metodo/n} de la respuesta, sin viñetas, comillas, signos ni el «?» final; lo demas se ignora. La regla
         * indulgente ignora ademas las lineas que llevan algo que no es una etiqueta (por ejemplo «X es llamado por:»).
         */
        static Set<String> normalizarLista(boolean indulgente, String respuesta) {
            Set<String> etiquetas = new LinkedHashSet<>();
            for (String linea : respuesta.split("\\R")) {
                String limpia = VINETA.matcher(linea.strip()).replaceFirst("").replace("`", "").replace("*", "");
                if (indulgente && !soloEtiquetas(limpia)) {
                    continue;
                }
                for (String parte : limpia.split("[,;]")) {
                    String primera = sinEnvoltura(parte.strip().split("\\s+")[0]);
                    if (ETIQUETA.matcher(primera).matches()) {
                        etiquetas.add(primera);
                    }
                }
            }
            return etiquetas;
        }

        private static boolean soloEtiquetas(String linea) {
            return Arrays.stream(linea.split("[,;\\s]+")).map(Logica::sinEnvoltura).filter(t -> !t.isEmpty())
                    .allMatch(t -> ETIQUETA.matcher(t).matches());
        }

        private static String sinEnvoltura(String palabra) {
            return ENVOLTURA.matcher(palabra).replaceAll("");
        }

        /**
         * «si» o «no» segun la primera palabra de la respuesta, sin tildes ni mayusculas; {@code null} si es otra cosa. La regla
         * indulgente toma el ultimo «si» o «no» de la respuesta.
         */
        static String normalizarSiNo(boolean indulgente, String respuesta) {
            String limpia = Normalizer.normalize(respuesta.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
            Matcher palabra = PRIMERA_PALABRA.matcher(limpia);
            String elegida = null;
            while (palabra.find()) {
                boolean siNo = palabra.group().equals("si") || palabra.group().equals("no");
                if (!indulgente) {
                    return siNo ? palabra.group() : null;
                }
                elegida = siNo ? palabra.group() : elegida;
            }
            return elegida;
        }

        static Nota corregir(boolean indulgente, String tipo, List<String> esperado, String respuesta) {
            if (!tipo.equals("llamadores")) {
                return new Nota(esperado.get(0).equals(normalizarSiNo(indulgente, respuesta)), null, null);
            }
            Set<String> dada = normalizarLista(indulgente, respuesta);
            long comunes = dada.stream().filter(esperado::contains).count();
            double precision = dada.isEmpty() ? 0 : (double) comunes / dada.size();
            double exhaustividad = esperado.isEmpty() ? 1 : (double) comunes / esperado.size();
            return new Nota(dada.equals(new HashSet<>(esperado)), precision, exhaustividad);
        }

        /** Las lineas de {@code ide mapa llamadores|llamados}: etiqueta, si alguna es dudosa y si hay «+N mas». */
        static Lista parsearSalida(String salida) {
            Set<String> etiquetas = new LinkedHashSet<>();
            boolean dudosa = false;
            boolean recortada = false;
            for (String linea : salida.split("\\R")) {
                if (linea.isBlank() || linea.equals("Sin resultados.")) {
                    continue;
                }
                if (linea.matches("\\+\\d+ más")) {
                    recortada = true;
                    continue;
                }
                etiquetas.add(linea.split(" ")[0]);
                dudosa |= linea.endsWith(" ?");
            }
            return new Lista(List.copyOf(etiquetas), dudosa, recortada);
        }

        /** Lo que dice la ficha de un metodo: quien lo llama y a quien llama, cuantos nombres oculta y cuantas cabeceras tiene. */
        private static final class Modelo {
            final Map<String, Integer> cabeceras = new HashMap<>();
            final Map<String, Set<String>> llamadores = new HashMap<>();
            final Map<String, Set<String>> llamados = new HashMap<>();
            final Map<String, Integer> ocultosLlamadores = new HashMap<>();
            final Map<String, Integer> ocultosLlamados = new HashMap<>();

            static Modelo f1(String ficha) {
                Modelo modelo = new Modelo();
                String actual = null;
                for (String linea : ficha.split("\\R")) {
                    if (linea.isBlank()) {
                        continue;
                    }
                    if (!linea.startsWith(" ")) {
                        actual = linea.split(" ")[0];
                        modelo.cabeceras.merge(actual, 1, Integer::sum);
                    } else if (linea.startsWith(LLAMADO_POR)) {
                        modelo.lista(modelo.llamadores, modelo.ocultosLlamadores, actual, linea.substring(LLAMADO_POR.length()));
                    } else if (linea.startsWith(LLAMA_A)) {
                        modelo.lista(modelo.llamados, modelo.ocultosLlamados, actual, linea.substring(LLAMA_A.length()));
                    }
                }
                return modelo;
            }

            static Modelo f2(String ficha) {
                Modelo modelo = new Modelo();
                for (String linea : ficha.split("\\R")) {
                    Matcher masLlamadores = MAS_LLAMADORES_F2.matcher(linea);
                    Matcher masLlamados = MAS_LLAMADOS_F2.matcher(linea);
                    Matcher arista = ARISTA_F2.matcher(linea);
                    if (masLlamadores.matches()) {
                        modelo.ocultosLlamadores.merge(masLlamadores.group(2), Integer.parseInt(masLlamadores.group(1)), Integer::sum);
                    } else if (masLlamados.matches()) {
                        modelo.ocultosLlamados.merge(masLlamados.group(1), Integer.parseInt(masLlamados.group(2)), Integer::sum);
                    } else if (arista.matches()) {
                        modelo.llamados.computeIfAbsent(arista.group(1), k -> new LinkedHashSet<>()).add(arista.group(2));
                        modelo.llamadores.computeIfAbsent(arista.group(2), k -> new LinkedHashSet<>()).add(arista.group(1));
                    }
                }
                return modelo;
            }

            private void lista(Map<String, Set<String>> destino, Map<String, Integer> ocultos, String metodo, String texto) {
                Set<String> nombres = destino.computeIfAbsent(metodo, k -> new LinkedHashSet<>());
                String resto = texto.strip();
                Matcher mas = MAS_F1.matcher(resto);
                if (mas.find()) {
                    ocultos.merge(metodo, Integer.parseInt(mas.group(1)), Integer::sum);
                    resto = resto.substring(0, mas.start()).strip();
                }
                if (!resto.isEmpty() && !resto.equals("-")) {
                    nombres.addAll(List.of(resto.split(", ")));
                }
            }
        }

        /**
         * {@code null} si la respuesta se deduce del texto de la ficha: cada lista que hace falta sale entera, igual que en
         * {@code ide mapa}, sin «+N mas» y sin nombres dudosos. Si no, el motivo, que empieza por cabecera, recortada o distinta.
         */
        static String motivoInvalido(String ficha, Formato formato, List<Necesidad> necesidades) {
            Modelo modelo = formato == Formato.F1 ? Modelo.f1(ficha) : Modelo.f2(ficha);
            for (Necesidad necesidad : necesidades) {
                String metodo = necesidad.metodo();
                if (formato == Formato.F1 && modelo.cabeceras.getOrDefault(metodo, 0) != 1) {
                    return "cabecera: " + metodo + " sale " + modelo.cabeceras.getOrDefault(metodo, 0) + " veces";
                }
                int ocultos = (necesidad.llamadores() ? modelo.ocultosLlamadores : modelo.ocultosLlamados).getOrDefault(metodo, 0);
                if (ocultos > 0) {
                    return "recortada: " + metodo + " oculta " + ocultos;
                }
                Set<String> vistos = (necesidad.llamadores() ? modelo.llamadores : modelo.llamados).getOrDefault(metodo, Set.of());
                if (!vistos.equals(necesidad.esperado())) {
                    return "distinta: " + metodo + " muestra " + vistos + " y ide mapa dice " + necesidad.esperado();
                }
            }
            return null;
        }

        static double media(double[] x) {
            return Arrays.stream(x).average().orElse(0);
        }

        /** Desviacion tipica con n-1; 0 si hay menos de dos datos. */
        static double desviacion(double[] x) {
            if (x.length < 2) {
                return 0;
            }
            double media = media(x);
            return Math.sqrt(Arrays.stream(x).map(v -> (v - media) * (v - media)).sum() / (x.length - 1));
        }

        static double ee(double[] x) {
            return x.length == 0 ? 0 : desviacion(x) / Math.sqrt(x.length);
        }

        /** La diferencia a - b por pregunta: su media y su EE. */
        static Pareada pareada(double[] a, double[] b) {
            double[] diferencias = new double[a.length];
            Arrays.setAll(diferencias, i -> a[i] - b[i]);
            return new Pareada(media(diferencias), ee(diferencias));
        }

        /** Gana el de mas acierto; si la diferencia cabe en ±z·EE, el que gasta menos tokens. */
        static String ganador(double diferencia, double ee, double z, double tokensF1, double tokensF2) {
            if (Math.abs(diferencia) > z * ee) {
                return diferencia > 0 ? "F1" : "F2";
            }
            if (tokensF1 == tokensF2) {
                return "empate";
            }
            return tokensF1 < tokensF2 ? "F1" : "F2";
        }

        static Respuesta parseClaude(String json) {
            Map<?, ?> raiz = (Map<?, ?>) Json.parse(json);
            if (Boolean.TRUE.equals(raiz.get("is_error"))) {
                throw new IllegalStateException("claude respondio con error: " + raiz.get("result"));
            }
            Map<?, ?> uso = (Map<?, ?>) raiz.get("usage");
            long entrada = numero(uso, "input_tokens") + numero(uso, "cache_read_input_tokens") + numero(uso, "cache_creation_input_tokens");
            Object coste = raiz.get("total_cost_usd");
            return new Respuesta(String.valueOf(raiz.get("result")), entrada, numero(uso, "output_tokens"),
                    coste instanceof Number n ? n.doubleValue() : null);
        }

        static Respuesta parseAgy(String json) {
            Map<?, ?> raiz = (Map<?, ?>) Json.parse(json);
            if ("ERROR".equals(raiz.get("status")) || (raiz.get("error") != null && !String.valueOf(raiz.get("error")).isBlank())) {
                throw new IllegalStateException("agy respondio con error: " + raiz.get("error"));
            }
            Map<?, ?> uso = (Map<?, ?>) raiz.get("usage");
            long entrada = uso == null ? 0 : numero(uso, "input_tokens") + numero(uso, "cache_read_tokens");
            return new Respuesta(String.valueOf(raiz.get("response")), entrada, uso == null ? 0 : numero(uso, "output_tokens"), null);
        }

        private static long numero(Map<?, ?> mapa, String clave) {
            return mapa.get(clave) instanceof Number n ? n.longValue() : 0;
        }

        /** Por repeticion y pregunta, F1 y F2 seguidas; el primero alterna entre preguntas y entre repeticiones. */
        static List<Llamada> orden(int preguntas, int repeticiones) {
            List<Llamada> llamadas = new ArrayList<>();
            for (int repeticion = 1; repeticion <= repeticiones; repeticion++) {
                for (int pregunta = 0; pregunta < preguntas; pregunta++) {
                    Formato primero = (pregunta + repeticion) % 2 == 0 ? Formato.F1 : Formato.F2;
                    Formato segundo = primero == Formato.F1 ? Formato.F2 : Formato.F1;
                    llamadas.add(new Llamada(pregunta, repeticion, primero));
                    llamadas.add(new Llamada(pregunta, repeticion, segundo));
                }
            }
            return llamadas;
        }

        /** La ficha, luego la pregunta y luego el formato de respuesta: el mismo texto en los dos formatos salvo la ficha. */
        static String prompt(Pregunta pregunta, Formato formato) {
            String respuesta = pregunta.tipo().equals("llamadores")
                    ? "Responde con una línea por método, con el formato Clase.metodo/n, y nada más."
                    : "Responde solo «si» o «no».";
            return "Ficha del grafo de llamadas de un repositorio Java:\n\n" + pregunta.ficha(formato)
                    + "\nPregunta: " + pregunta.texto() + "\nUsa solo la ficha. " + respuesta + "\n";
        }
    }

    /** Un JSON minimo: objetos, listas, cadenas, numeros, booleanos y null. */
    static final class Json {
        private final String texto;
        private int pos;

        private Json(String texto) {
            this.texto = texto;
        }

        static Object parse(String texto) {
            Json lector = new Json(texto);
            Object valor = lector.valor();
            lector.espacios();
            if (lector.pos != texto.length()) {
                throw new IllegalArgumentException("JSON con texto de mas en " + lector.pos);
            }
            return valor;
        }

        private void espacios() {
            while (pos < texto.length() && Character.isWhitespace(texto.charAt(pos))) {
                pos++;
            }
        }

        private Object valor() {
            espacios();
            char c = texto.charAt(pos);
            if (c == '{') {
                return objeto();
            } else if (c == '[') {
                return lista();
            } else if (c == '"') {
                return cadena();
            } else if (texto.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            } else if (texto.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            } else if (texto.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            int inicio = pos;
            while (pos < texto.length() && "+-0123456789.eE".indexOf(texto.charAt(pos)) >= 0) {
                pos++;
            }
            String numero = texto.substring(inicio, pos);
            return numero.contains(".") || numero.contains("e") || numero.contains("E") ? (Object) Double.parseDouble(numero) : (Object) Long.parseLong(numero);
        }

        private Map<String, Object> objeto() {
            Map<String, Object> mapa = new LinkedHashMap<>();
            pos++;
            espacios();
            if (texto.charAt(pos) == '}') {
                pos++;
                return mapa;
            }
            while (true) {
                espacios();
                String clave = cadena();
                espacios();
                pos++;
                mapa.put(clave, valor());
                espacios();
                if (texto.charAt(pos++) == '}') {
                    return mapa;
                }
            }
        }

        private List<Object> lista() {
            List<Object> lista = new ArrayList<>();
            pos++;
            espacios();
            if (texto.charAt(pos) == ']') {
                pos++;
                return lista;
            }
            while (true) {
                lista.add(valor());
                espacios();
                if (texto.charAt(pos++) == ']') {
                    return lista;
                }
            }
        }

        private String cadena() {
            StringBuilder sb = new StringBuilder();
            pos++;
            while (texto.charAt(pos) != '"') {
                char c = texto.charAt(pos++);
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                char e = texto.charAt(pos++);
                switch (e) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        sb.append((char) Integer.parseInt(texto.substring(pos, pos + 4), 16));
                        pos += 4;
                    }
                    default -> sb.append(e);
                }
            }
            pos++;
            return sb.toString();
        }

        static String write(Object valor) {
            StringBuilder sb = new StringBuilder();
            escribir(sb, valor);
            return sb.toString();
        }

        private static void escribir(StringBuilder sb, Object valor) {
            switch (valor) {
                case null -> sb.append("null");
                case String s -> {
                    sb.append('"');
                    for (char c : s.toCharArray()) {
                        switch (c) {
                            case '"' -> sb.append("\\\"");
                            case '\\' -> sb.append("\\\\");
                            case '\n' -> sb.append("\\n");
                            case '\r' -> sb.append("\\r");
                            case '\t' -> sb.append("\\t");
                            default -> sb.append(c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c));
                        }
                    }
                    sb.append('"');
                }
                case Map<?, ?> mapa -> {
                    sb.append('{');
                    boolean primero = true;
                    for (Map.Entry<?, ?> entrada : mapa.entrySet()) {
                        sb.append(primero ? "" : ",");
                        primero = false;
                        escribir(sb, String.valueOf(entrada.getKey()));
                        sb.append(':');
                        escribir(sb, entrada.getValue());
                    }
                    sb.append('}');
                }
                case List<?> lista -> {
                    sb.append('[');
                    for (int i = 0; i < lista.size(); i++) {
                        sb.append(i == 0 ? "" : ",");
                        escribir(sb, lista.get(i));
                    }
                    sb.append(']');
                }
                case Boolean b -> sb.append(b);
                case Number n -> sb.append(n);
                default -> throw new IllegalArgumentException("JSON no soporta " + valor.getClass());
            }
        }
    }

    // ---------------------------------------------------------------- generar las preguntas

    /** Lanza {@code ide mapa} en otra JVM sobre las clases compiladas de {@code src/}. */
    static final class Cli {
        record Salida(int codigo, String texto) {}

        private final String java = ProcessHandle.current().info().command().orElse("java");
        private final Path classes;
        private final Path home;

        Cli(Path classes, Path home) {
            this.classes = classes;
            this.home = home;
        }

        Salida mapa(Path repo, String... args) {
            List<String> orden = new ArrayList<>(List.of(java, "-cp", classes.toString(), "ide.Ide", "mapa", "--dir", repo.toString(), "--sin-registro"));
            orden.addAll(List.of(args));
            try {
                ProcessBuilder proceso = new ProcessBuilder(orden).redirectError(ProcessBuilder.Redirect.DISCARD);
                proceso.environment().put("IDEFALSO_HOME", home.toString());
                Process lanzado = proceso.start();
                String texto = new String(lanzado.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                return new Salida(lanzado.waitFor(), texto);
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException("No pude lanzar ide mapa", e);
            }
        }
    }

    /** Un repositorio de datos: sus metodos candidatos y lo que dice {@code ide mapa} de ellos, con cache. */
    static final class Repo {
        private static final Pattern DECLARACION = Pattern.compile(
                "(?m)^    (?=\\S)[^=(){};\\n]+?\\s(\\w+)\\(([^()]*)\\)\\s*(?:throws [\\w., ]+)?\\s*[{;]");

        final String nombre;
        final Set<String> usados = new HashSet<>();
        final Map<String, Integer> descartes = new TreeMap<>();
        int borradores;
        private final Path dir;
        private final Cli cli;
        private final Path instruccion;
        private final Map<String, Lista> consultas = new HashMap<>();

        Repo(String nombre, Path dir, Cli cli, Path instruccion) {
            this.nombre = nombre;
            this.dir = dir;
            this.cli = cli;
            this.instruccion = instruccion;
        }

        /** {@code Clase.metodo/n} de los metodos declarados en el primer nivel de cada clase de {@code src/main}; solo son candidatos. */
        List<String> candidatos() throws IOException {
            List<String> candidatos = new ArrayList<>();
            try (Stream<Path> ficheros = Files.walk(dir.resolve("src/main/java"))) {
                for (Path fichero : ficheros.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
                    String clase = fichero.getFileName().toString().replace(".java", "");
                    Matcher metodo = DECLARACION.matcher(Files.readString(fichero, StandardCharsets.UTF_8));
                    while (metodo.find()) {
                        if (!metodo.group(1).equals(clase)) {
                            candidatos.add(clase + "." + metodo.group(1) + "/" + aridad(metodo.group(2)));
                        }
                    }
                }
            }
            return candidatos.stream().distinct().toList();
        }

        static int aridad(String parametros) {
            if (parametros.isBlank()) {
                return 0;
            }
            int parametrosTotal = 1;
            int profundidad = 0;
            for (char c : parametros.toCharArray()) {
                if (c == '<') {
                    profundidad++;
                } else if (c == '>') {
                    profundidad--;
                } else if (c == ',' && profundidad == 0) {
                    parametrosTotal++;
                }
            }
            return parametrosTotal;
        }

        /** La salida de {@code ide mapa <pregunta> <metodo>}; {@code null} si no lo encuentra. */
        Lista consulta(String pregunta, String metodo) {
            String clave = pregunta + " " + metodo;
            if (!consultas.containsKey(clave)) {
                Cli.Salida salida = cli.mapa(dir, pregunta, metodo);
                consultas.put(clave, salida.codigo() == 0 ? Logica.parsearSalida(salida.texto()) : null);
            }
            return consultas.get(clave);
        }

        Lista llamadores(String metodo) {
            return consulta("llamadores", metodo);
        }

        Lista llamados(String metodo) {
            return consulta("llamados", metodo);
        }

        String ficha(String texto, Formato formato) {
            try {
                Files.writeString(instruccion, texto, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            Cli.Salida salida = cli.mapa(dir, "ficha", "--instruccion", instruccion.toString(), "--formato", formato.name().toLowerCase(Locale.ROOT), "--json");
            return (String) ((Map<?, ?>) Json.parse(salida.texto())).get("texto");
        }
    }

    /** Elige metodos del grafo, con semilla fija, hasta tener las preguntas de cada clase cuya ficha se lee entera en F1 y en F2. */
    static final class Generador {
        record Cuotas(int llamadores, int directoSi, int directoNo, int caminoSi, int caminoNo) {}

        private record Borrador(String tipo, String texto, List<String> respuesta, String instruccion,
                                List<Necesidad> necesidades, List<String> principales, String traza) {}

        private static final Pattern SIMPLE = Pattern.compile("[A-Za-z_]\\w*\\.[A-Za-z_]\\w*/\\d+");
        private static final int MAX_LLAMADORES = 8;
        private static final int MAX_LLAMADOS = 10;

        private final Repo repo;
        private final Random azar;

        Generador(Repo repo, Random azar) {
            this.repo = repo;
            this.azar = azar;
        }

        List<Pregunta> generar(Cuotas cuotas) throws IOException {
            List<String> candidatos = repo.candidatos();
            List<Pregunta> preguntas = new ArrayList<>();
            hacer(preguntas, "llamadores", cuotas.llamadores(), candidatos, this::llamadores);
            hacer(preguntas, "directo si", cuotas.directoSi(), candidatos, this::directoSi);
            hacer(preguntas, "directo no", cuotas.directoNo(), candidatos, this::directoNo);
            hacer(preguntas, "camino2 si", cuotas.caminoSi(), candidatos, this::caminoSi);
            hacer(preguntas, "camino2 no", cuotas.caminoNo(), candidatos, this::caminoNo);
            return preguntas;
        }

        private void hacer(List<Pregunta> preguntas, String nombre, int cuota, List<String> candidatos,
                           java.util.function.Function<String, Borrador> tipo) {
            List<String> orden = new ArrayList<>(candidatos);
            Collections.shuffle(orden, azar);
            int hechas = 0;
            for (String candidato : orden) {
                if (hechas == cuota) {
                    break;
                }
                if (repo.usados.contains(candidato)) {
                    continue;
                }
                Borrador borrador = tipo.apply(candidato);
                if (borrador == null || borrador.principales().stream().anyMatch(repo.usados::contains)) {
                    continue;
                }
                Pregunta pregunta = validar(borrador);
                if (pregunta != null) {
                    repo.usados.addAll(borrador.principales());
                    preguntas.add(pregunta);
                    hechas++;
                    System.err.println("[" + repo.nombre + "] " + nombre + " " + hechas + "/" + cuota + ": " + borrador.texto());
                }
            }
            if (hechas < cuota) {
                throw new IllegalStateException(repo.nombre + ": " + nombre + " solo tiene " + hechas + " de " + cuota);
            }
        }

        /** La pregunta si su respuesta se deduce de la ficha en F1 y en F2; si no, la cuenta como descartada. */
        private Pregunta validar(Borrador borrador) {
            repo.borradores++;
            String f1 = repo.ficha(borrador.instruccion(), Formato.F1);
            String f2 = repo.ficha(borrador.instruccion(), Formato.F2);
            String motivo1 = Logica.motivoInvalido(f1, Formato.F1, borrador.necesidades());
            String motivo2 = Logica.motivoInvalido(f2, Formato.F2, borrador.necesidades());
            if (motivo1 != null) {
                repo.descartes.merge("F1 " + motivo1.substring(0, motivo1.indexOf(':')), 1, Integer::sum);
            }
            if (motivo2 != null) {
                repo.descartes.merge("F2 " + motivo2.substring(0, motivo2.indexOf(':')), 1, Integer::sum);
            }
            if (motivo1 != null || motivo2 != null) {
                return null;
            }
            return new Pregunta("", repo.nombre, borrador.tipo(), borrador.texto(), borrador.respuesta(), borrador.instruccion(),
                    borrador.traza(), f1, f2);
        }

        private Borrador llamadores(String x) {
            Lista llamadores = repo.llamadores(x);
            if (!SIMPLE.matcher(x).matches() || !usable(llamadores, 2, MAX_LLAMADORES)) {
                return null;
            }
            return new Borrador("llamadores", "¿Qué métodos llaman a " + x + "?", llamadores.etiquetas().stream().sorted().toList(),
                    mencion(x), List.of(new Necesidad(x, true, Set.copyOf(llamadores.etiquetas()))), List.of(x), "");
        }

        private Borrador directoSi(String a) {
            Lista llamados = repo.llamados(a);
            if (!SIMPLE.matcher(a).matches() || !usable(llamados, 1, MAX_LLAMADOS)) {
                return null;
            }
            List<String> opciones = llamados.etiquetas().stream().filter(b -> SIMPLE.matcher(b).matches() && !b.equals(a)).toList();
            if (opciones.isEmpty()) {
                return null;
            }
            String b = elegir(opciones);
            return directo(a, b, "si", llamados, a + " -> " + b);
        }

        /** B es un llamado de un llamado de A, sin ser llamado directo de A. */
        private Borrador directoNo(String a) {
            Lista llamados = repo.llamados(a);
            if (!SIMPLE.matcher(a).matches() || !usable(llamados, 1, MAX_LLAMADORES)) {
                return null;
            }
            String c = elegir(llamados.etiquetas());
            Lista deC = repo.llamados(c);
            if (!usable(deC, 1, MAX_LLAMADOS)) {
                return null;
            }
            List<String> opciones = deC.etiquetas().stream()
                    .filter(b -> SIMPLE.matcher(b).matches() && !llamados.etiquetas().contains(b) && !b.equals(a) && !b.equals(c)).toList();
            if (opciones.isEmpty()) {
                return null;
            }
            String b = elegir(opciones);
            return directo(a, b, "no", llamados, a + " -> " + c + " -> " + b);
        }

        private Borrador directo(String a, String b, String respuesta, Lista llamadosDeA, String traza) {
            return new Borrador("directo", "¿Llama " + a + " directamente a " + b + "?", List.of(respuesta), mencion(a) + ", " + mencion(b),
                    List.of(new Necesidad(a, false, Set.copyOf(llamadosDeA.etiquetas()))), List.of(a, b), traza);
        }

        /** A llama a C y C llama a B, y A no llama a B directamente. */
        private Borrador caminoSi(String b) {
            Lista llamadoresDeB = repo.llamadores(b);
            if (!SIMPLE.matcher(b).matches() || !usable(llamadoresDeB, 1, MAX_LLAMADORES)) {
                return null;
            }
            String c = elegir(llamadoresDeB.etiquetas());
            Lista llamadoresDeC = repo.llamadores(c);
            if (!usable(llamadoresDeC, 1, MAX_LLAMADOS)) {
                return null;
            }
            List<String> opciones = llamadoresDeC.etiquetas().stream()
                    .filter(a -> SIMPLE.matcher(a).matches() && !llamadoresDeB.etiquetas().contains(a) && !a.equals(b) && !a.equals(c)).toList();
            if (opciones.isEmpty()) {
                return null;
            }
            String a = elegir(opciones);
            Lista llamadosDeA = repo.llamados(a);
            if (!usable(llamadosDeA, 1, MAX_LLAMADOS) || !llamadosDeA.etiquetas().contains(c)) {
                return null;
            }
            return camino(a, b, "si", llamadosDeA, llamadoresDeB, a + " -> " + c + " -> " + b);
        }

        /** A llega a B en 3 saltos (A -> C -> D -> B) y en ninguno de 2 o menos. */
        private Borrador caminoNo(String b) {
            Lista llamadoresDeB = repo.llamadores(b);
            if (!SIMPLE.matcher(b).matches() || !usable(llamadoresDeB, 1, MAX_LLAMADORES)) {
                return null;
            }
            String d = elegir(llamadoresDeB.etiquetas());
            Lista llamadoresDeD = repo.llamadores(d);
            if (!usable(llamadoresDeD, 1, MAX_LLAMADOS)) {
                return null;
            }
            String c = elegir(llamadoresDeD.etiquetas());
            Lista llamadoresDeC = repo.llamadores(c);
            if (!usable(llamadoresDeC, 1, MAX_LLAMADOS)) {
                return null;
            }
            List<String> opciones = llamadoresDeC.etiquetas().stream()
                    .filter(a -> SIMPLE.matcher(a).matches() && !a.equals(b) && !llamadoresDeB.etiquetas().contains(a)).toList();
            if (opciones.isEmpty()) {
                return null;
            }
            String a = elegir(opciones);
            Lista llamadosDeA = repo.llamados(a);
            if (!usable(llamadosDeA, 1, MAX_LLAMADOS) || llamadosDeA.etiquetas().contains(b)
                    || llamadosDeA.etiquetas().stream().anyMatch(llamadoresDeB.etiquetas()::contains)) {
                return null;
            }
            return camino(a, b, "no", llamadosDeA, llamadoresDeB, a + " -> " + c + " -> " + d + " -> " + b);
        }

        private Borrador camino(String a, String b, String respuesta, Lista llamadosDeA, Lista llamadoresDeB, String traza) {
            String texto = "¿Hay un camino de llamadas de " + a + " a " + b + " de 2 saltos como mucho? Cuenta como camino que " + a
                    + " llame a " + b + " directamente o que " + a + " llame a un método que llame a " + b + ".";
            return new Borrador("camino2", texto, List.of(respuesta), mencion(a) + ", " + mencion(b),
                    List.of(new Necesidad(a, false, Set.copyOf(llamadosDeA.etiquetas())), new Necesidad(b, true, Set.copyOf(llamadoresDeB.etiquetas()))),
                    List.of(a, b), traza);
        }

        /** La lista existe, no tiene aristas dudosas ni recortes y trae entre {@code min} y {@code max} metodos. */
        private static boolean usable(Lista lista, int min, int max) {
            return lista != null && !lista.dudosa() && !lista.recortada() && lista.etiquetas().size() >= min && lista.etiquetas().size() <= max;
        }

        /** {@code Clase.metodo()}: lo que hace que la ficha nombre el metodo. */
        private static String mencion(String etiqueta) {
            return etiqueta.substring(0, etiqueta.indexOf('/')) + "()";
        }

        private String elegir(List<String> opciones) {
            return opciones.get(azar.nextInt(opciones.size()));
        }
    }

    private static Map<String, Object> aJson(Pregunta p) {
        Map<String, Object> mapa = new LinkedHashMap<>();
        mapa.put("id", p.id());
        mapa.put("repo", p.repo());
        mapa.put("tipo", p.tipo());
        mapa.put("pregunta", p.texto());
        mapa.put("respuesta", p.respuesta());
        mapa.put("instruccion", p.instruccion());
        mapa.put("traza", p.traza());
        mapa.put("ficha_f1", p.fichaF1());
        mapa.put("ficha_f2", p.fichaF2());
        return mapa;
    }

    @SuppressWarnings("unchecked")
    private static Pregunta dePregunta(Object json) {
        Map<String, Object> m = (Map<String, Object>) json;
        return new Pregunta((String) m.get("id"), (String) m.get("repo"), (String) m.get("tipo"), (String) m.get("pregunta"),
                (List<String>) m.get("respuesta"), (String) m.get("instruccion"), (String) m.get("traza"),
                (String) m.get("ficha_f1"), (String) m.get("ficha_f2"));
    }

    private static List<Pregunta> leerPreguntas(Path fichero) throws IOException {
        return Files.readAllLines(fichero, StandardCharsets.UTF_8).stream().filter(l -> !l.isBlank()).map(l -> dePregunta(Json.parse(l))).toList();
    }

    private static void preguntas(Map<String, String> opciones) throws Exception {
        Path trabajo = Path.of(opciones.get("trabajo")).toAbsolutePath();
        Files.createDirectories(trabajo);
        Cli cli = new Cli(Path.of(opciones.get("classes")).toAbsolutePath(), trabajo.resolve("home"));
        Repo jsoup = new Repo("jsoup", Path.of(opciones.get("jsoup")).toAbsolutePath(), cli, trabajo.resolve("instruccion-jsoup.txt"));
        Repo lang = new Repo("commons-lang", Path.of(opciones.get("lang")).toAbsolutePath(), cli, trabajo.resolve("instruccion-lang.txt"));
        var deJsoup = CompletableFuture.supplyAsync(() -> generar(jsoup, new Generador.Cuotas(7, 4, 3, 3, 3)));
        var deLang = CompletableFuture.supplyAsync(() -> generar(lang, new Generador.Cuotas(7, 3, 3, 3, 4)));
        List<Pregunta> todas = new ArrayList<>(deJsoup.join());
        todas.addAll(deLang.join());
        List<String> lineas = new ArrayList<>();
        for (int i = 0; i < todas.size(); i++) {
            Pregunta p = todas.get(i);
            lineas.add(Json.write(aJson(new Pregunta("q%02d".formatted(i + 1), p.repo(), p.tipo(), p.texto(), p.respuesta(), p.instruccion(),
                    p.traza(), p.fichaF1(), p.fichaF2()))));
        }
        Path salida = Path.of(opciones.get("salida"));
        Files.createDirectories(salida.toAbsolutePath().getParent());
        Files.write(salida, lineas, StandardCharsets.UTF_8);
        for (Repo repo : List.of(jsoup, lang)) {
            System.out.println(repo.nombre + ": " + repo.borradores + " borradores con ficha generada; descartes por motivo: " + repo.descartes);
        }
        System.out.println(todas.size() + " preguntas en " + salida);
    }

    private static List<Pregunta> generar(Repo repo, Generador.Cuotas cuotas) {
        try {
            return new Generador(repo, new Random(SEMILLA + repo.nombre.hashCode())).generar(cuotas);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------------------------------------------------------------- preguntar al modelo

    private static String lanzar(List<String> orden, Path cwd, String entrada) throws IOException, InterruptedException {
        ProcessBuilder proceso = new ProcessBuilder(orden).directory(cwd.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        Process lanzado = proceso.start();
        try (var stdin = lanzado.getOutputStream()) {
            if (entrada != null) {
                stdin.write(entrada.getBytes(StandardCharsets.UTF_8));
            }
        }
        String salida = new String(lanzado.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!lanzado.waitFor(TIEMPO_MAXIMO_SEGUNDOS, TimeUnit.SECONDS)) {
            lanzado.destroyForcibly();
            throw new IllegalStateException("El modelo no respondio en " + TIEMPO_MAXIMO_SEGUNDOS + " s");
        }
        return salida;
    }

    /** Haiku por {@code claude -p}, sin herramientas, sin sesion guardada y sin CLAUDE.md; el prompt entra por stdin. */
    private static Respuesta preguntarClaude(String prompt, Path cwd) throws IOException, InterruptedException {
        return Logica.parseClaude(lanzar(List.of("claude", "-p", "--model", "haiku", "--output-format", "json", "--no-session-persistence",
                "--safe-mode", "--tools", ""), cwd, prompt));
    }

    /** Hydrogen por {@code agy -p}; sin {@code --dangerously-skip-permissions}, asi que cualquier permiso que pida se deniega. */
    private static Respuesta preguntarAgy(String prompt, Path cwd) throws IOException, InterruptedException {
        String salida = lanzar(List.of("agy", "--model", "gemini-4-hydrogen-medium", "--output-format", "json", "-p", prompt), cwd, null);
        String json = salida.lines().filter(l -> l.startsWith("{")).reduce((primera, ultima) -> ultima)
                .orElseThrow(() -> new IllegalStateException("agy no devolvio JSON: " + salida));
        return Logica.parseAgy(json);
    }

    private static void medir(Map<String, String> opciones) throws Exception {
        String agente = opciones.getOrDefault("agente", "claude");
        double tope = Double.parseDouble(opciones.getOrDefault("tope", "1.0"));
        int repeticiones = Integer.parseInt(opciones.getOrDefault("repeticiones", "3"));
        Path cwd = Path.of(opciones.get("cwd")).toAbsolutePath();
        Path salida = Path.of(opciones.get("salida"));
        List<Pregunta> todas = leerPreguntas(Path.of(opciones.get("preguntas")));
        List<String> solo = opciones.containsKey("solo") ? List.of(opciones.get("solo").split(",")) : null;
        List<Pregunta> preguntas = solo == null ? todas : todas.stream().filter(p -> solo.contains(p.id())).toList();
        Files.createDirectories(salida.toAbsolutePath().getParent());
        Set<String> hechas = new HashSet<>();
        double gastado = 0;
        if (Files.exists(salida)) {
            for (String linea : Files.readAllLines(salida, StandardCharsets.UTF_8)) {
                Map<?, ?> hecha = (Map<?, ?>) Json.parse(linea);
                hechas.add(hecha.get("pregunta") + "|" + hecha.get("formato") + "|" + hecha.get("repeticion"));
                gastado += hecha.get("coste_usd") instanceof Number n ? n.doubleValue() : 0;
            }
        }
        int nuevas = 0;
        for (Llamada llamada : Logica.orden(preguntas.size(), repeticiones)) {
            Pregunta pregunta = preguntas.get(llamada.pregunta());
            String clave = pregunta.id() + "|" + llamada.formato() + "|" + llamada.repeticion();
            if (hechas.contains(clave)) {
                continue;
            }
            if (gastado > tope) {
                System.out.printf(Locale.ROOT, "TOPE: el gasto acumulado %.4f $ supera %.2f $; paro tras %d llamadas nuevas.%n", gastado, tope, nuevas);
                return;
            }
            String prompt = Logica.prompt(pregunta, llamada.formato());
            long inicio = System.nanoTime();
            Respuesta respuesta = agente.equals("agy") ? preguntarAgy(prompt, cwd) : preguntarClaude(prompt, cwd);
            Nota nota = Logica.corregir(false, pregunta.tipo(), pregunta.respuesta(), respuesta.texto());
            Map<String, Object> registro = new LinkedHashMap<>();
            registro.put("pregunta", pregunta.id());
            registro.put("tipo", pregunta.tipo());
            registro.put("repo", pregunta.repo());
            registro.put("formato", llamada.formato().name());
            registro.put("repeticion", llamada.repeticion());
            registro.put("respuesta", respuesta.texto());
            registro.put("acierto", nota.acierto());
            registro.put("precision", nota.precision());
            registro.put("exhaustividad", nota.exhaustividad());
            registro.put("tokens_entrada", respuesta.tokensEntrada());
            registro.put("tokens_salida", respuesta.tokensSalida());
            registro.put("coste_usd", respuesta.coste());
            registro.put("ficha_chars", pregunta.ficha(llamada.formato()).length());
            registro.put("ms", (System.nanoTime() - inicio) / 1_000_000L);
            registro.put("agente", agente);
            Files.writeString(salida, Json.write(registro) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            gastado += respuesta.coste() == null ? 0 : respuesta.coste();
            nuevas++;
            System.out.printf(Locale.ROOT, "%s %s r%d acierto=%s entrada=%d coste=%s acumulado=%.4f%n", pregunta.id(), llamada.formato(),
                    llamada.repeticion(), nota.acierto(), respuesta.tokensEntrada(), respuesta.coste(), gastado);
        }
        System.out.printf(Locale.ROOT, "Hecho: %d llamadas nuevas, gasto acumulado %.4f $.%n", nuevas, gastado);
    }

    // ---------------------------------------------------------------- resumen

    private static final Locale ES = Locale.forLanguageTag("es-ES");
    private static final double Z = 1.96;

    private record Fila(String pregunta, String tipo, String repo, Formato formato, boolean acierto, Double precision,
                        Double exhaustividad, long entrada, long salida, Double coste, long fichaChars) {}

    /** Las filas del registro; con {@code preguntas}, corrige otra vez las respuestas guardadas con la regla indulgente. */
    private static List<Fila> leerFilas(Path fichero, List<Pregunta> preguntas) throws IOException {
        Map<String, Pregunta> porId = new HashMap<>();
        preguntas.forEach(p -> porId.put(p.id(), p));
        List<Fila> filas = new ArrayList<>();
        for (String linea : Files.readAllLines(fichero, StandardCharsets.UTF_8)) {
            Map<?, ?> m = (Map<?, ?>) Json.parse(linea);
            Nota nota = preguntas.isEmpty() ? null
                    : Logica.corregir(true, (String) m.get("tipo"), porId.get((String) m.get("pregunta")).respuesta(), (String) m.get("respuesta"));
            filas.add(new Fila((String) m.get("pregunta"), (String) m.get("tipo"), (String) m.get("repo"), Formato.valueOf((String) m.get("formato")),
                    nota != null ? nota.acierto() : (Boolean) m.get("acierto"),
                    nota != null ? nota.precision() : m.get("precision") instanceof Number n ? n.doubleValue() : null,
                    nota != null ? nota.exhaustividad() : m.get("exhaustividad") instanceof Number n ? n.doubleValue() : null,
                    ((Number) m.get("tokens_entrada")).longValue(),
                    ((Number) m.get("tokens_salida")).longValue(), m.get("coste_usd") instanceof Number n ? n.doubleValue() : null,
                    ((Number) m.get("ficha_chars")).longValue()));
        }
        return filas;
    }

    private static String pct(double x) {
        return String.format(ES, "%.1f %%", 100 * x);
    }

    private static String pm(double ee) {
        return String.format(ES, "± %.1f", 100 * Z * ee);
    }

    private static String num(double x, int decimales) {
        return String.format(ES, "%." + decimales + "f", x);
    }

    /** Un valor por pregunta y formato: la media de sus repeticiones. */
    private static Map<String, Map<Formato, Double>> porPregunta(List<Fila> filas, java.util.function.ToDoubleFunction<Fila> valor) {
        Map<String, Map<Formato, List<Double>>> reunidos = new TreeMap<>();
        for (Fila fila : filas) {
            reunidos.computeIfAbsent(fila.pregunta(), k -> new HashMap<>()).computeIfAbsent(fila.formato(), k -> new ArrayList<>()).add(valor.applyAsDouble(fila));
        }
        Map<String, Map<Formato, Double>> medias = new TreeMap<>();
        reunidos.forEach((id, porFormato) -> {
            if (porFormato.size() == 2) {
                Map<Formato, Double> par = new HashMap<>();
                porFormato.forEach((formato, valores) -> par.put(formato, valores.stream().mapToDouble(Double::doubleValue).average().orElse(0)));
                medias.put(id, par);
            }
        });
        return medias;
    }

    private static double[] columna(Map<String, Map<Formato, Double>> medias, Formato formato) {
        return medias.values().stream().mapToDouble(par -> par.get(formato)).toArray();
    }

    private static String resumen(String titulo, List<Fila> filas) {
        StringBuilder md = new StringBuilder("### " + titulo + "\n\n");
        Map<String, java.util.function.Predicate<Fila>> grupos = new LinkedHashMap<>();
        grupos.put("todas", f -> true);
        List.of("llamadores", "directo", "camino2").forEach(tipo -> grupos.put(tipo, f -> f.tipo().equals(tipo)));
        List.of("jsoup", "commons-lang").forEach(repo -> grupos.put(repo, f -> f.repo().equals(repo)));
        String ganador = "";
        String detalle = "";
        md.append("| Grupo | Preguntas | F1 | F2 | F1 − F2 (pareada) | Acierto |\n|---|---:|---:|---:|---:|---|\n");
        for (var grupo : grupos.entrySet()) {
            List<Fila> subconjunto = filas.stream().filter(grupo.getValue()).toList();
            Map<String, Map<Formato, Double>> aciertos = porPregunta(subconjunto, f -> f.acierto() ? 1 : 0);
            double[] f1 = columna(aciertos, Formato.F1);
            double[] f2 = columna(aciertos, Formato.F2);
            Pareada diferencia = Logica.pareada(f1, f2);
            double tokensF1 = subconjunto.stream().filter(f -> f.formato() == Formato.F1).mapToLong(Fila::entrada).average().orElse(0);
            double tokensF2 = subconjunto.stream().filter(f -> f.formato() == Formato.F2).mapToLong(Fila::entrada).average().orElse(0);
            md.append("| %s | %d | %s %s | %s %s | %s %s | %s |%n".formatted(grupo.getKey(), f1.length,
                    pct(Logica.media(f1)), pm(Logica.ee(f1)), pct(Logica.media(f2)), pm(Logica.ee(f2)),
                    String.format(ES, "%+.1f", 100 * diferencia.media()), pm(diferencia.ee()),
                    Math.abs(diferencia.media()) > Z * diferencia.ee() ? (diferencia.media() > 0 ? "F1 mejor" : "F2 mejor") : "sin diferencia"));
            if (grupo.getKey().equals("todas")) {
                ganador = Logica.ganador(diferencia.media(), diferencia.ee(), Z, tokensF1, tokensF2);
                detalle = "diferencia %s ± %s puntos; entrada media F1 %s y F2 %s tokens".formatted(String.format(ES, "%+.1f", 100 * diferencia.media()),
                        num(100 * Z * diferencia.ee(), 1), num(tokensF1, 1), num(tokensF2, 1));
            }
        }
        md.append("\nGanador por la regla del contrato (fila «todas»): **%s** (%s).%n".formatted(ganador, detalle));
        List<Fila> listas = filas.stream().filter(f -> f.tipo().equals("llamadores")).toList();
        md.append("\n| Llamadores | Precisión media | Exhaustividad media |\n|---|---:|---:|\n");
        for (Formato formato : Formato.values()) {
            List<Fila> delFormato = listas.stream().filter(f -> f.formato() == formato).toList();
            md.append("| %s | %s | %s |%n".formatted(formato,
                    pct(delFormato.stream().mapToDouble(Fila::precision).average().orElse(0)),
                    pct(delFormato.stream().mapToDouble(Fila::exhaustividad).average().orElse(0))));
        }
        md.append("\n| Formato | Llamadas | Entrada media (tokens) | Salida media | Ficha media (caracteres) | Coste total ($) | Coste medio ($) |\n|---|---:|---:|---:|---:|---:|---:|\n");
        for (Formato formato : Formato.values()) {
            List<Fila> delFormato = filas.stream().filter(f -> f.formato() == formato).toList();
            double coste = delFormato.stream().mapToDouble(f -> f.coste() == null ? 0 : f.coste()).sum();
            md.append("| %s | %d | %s | %s | %s | %s | %s |%n".formatted(formato, delFormato.size(),
                    num(delFormato.stream().mapToLong(Fila::entrada).average().orElse(0), 0),
                    num(delFormato.stream().mapToLong(Fila::salida).average().orElse(0), 1),
                    num(delFormato.stream().mapToLong(Fila::fichaChars).average().orElse(0), 0),
                    num(coste, 4), num(coste / Math.max(1, delFormato.size()), 5)));
        }
        Map<String, Map<Formato, Double>> entradas = porPregunta(filas, Fila::entrada);
        Pareada tokens = Logica.pareada(columna(entradas, Formato.F1), columna(entradas, Formato.F2));
        md.append("\nTokens de entrada, F1 − F2 por pregunta: %s ± %s (EE %s).%n".formatted(num(tokens.media(), 1), num(Z * tokens.ee(), 1), num(tokens.ee(), 1)));
        Map<String, Map<Formato, Double>> aciertos = porPregunta(filas, f -> f.acierto() ? 1 : 0);
        md.append("\nPreguntas en las que F1 y F2 no aciertan igual:\n\n| Pregunta | Tipo | F1 | F2 |\n|---|---|---:|---:|\n");
        Map<String, String> tipos = new HashMap<>();
        filas.forEach(f -> tipos.put(f.pregunta(), f.tipo()));
        aciertos.forEach((id, par) -> {
            if (!par.get(Formato.F1).equals(par.get(Formato.F2))) {
                md.append("| %s | %s | %s | %s |%n".formatted(id, tipos.get(id), pct(par.get(Formato.F1)), pct(par.get(Formato.F2))));
            }
        });
        return md.toString();
    }

    private static void resumen(Map<String, String> opciones) throws IOException {
        List<Pregunta> indulgente = opciones.containsKey("indulgente") ? leerPreguntas(Path.of(opciones.get("indulgente"))) : List.of();
        String regla = indulgente.isEmpty() ? "" : ", regla indulgente";
        if (opciones.containsKey("haiku")) {
            System.out.println(resumen("Haiku" + regla, leerFilas(Path.of(opciones.get("haiku")), indulgente)));
        }
        if (opciones.containsKey("hydrogen")) {
            System.out.println(resumen("Hydrogen" + regla, leerFilas(Path.of(opciones.get("hydrogen")), indulgente)));
        }
    }

    // ---------------------------------------------------------------- tests

    private static int total;
    private static int fallos;

    private interface Prueba { void run() throws Exception; }

    private static void prueba(String nombre, Prueba prueba) {
        total++;
        try {
            prueba.run();
            System.out.println("ok    " + nombre);
        } catch (Throwable e) {
            fallos++;
            System.out.println("FALLO " + nombre + ": " + e);
        }
    }

    private static void igual(Object esperado, Object real) {
        if (!java.util.Objects.equals(esperado, real)) {
            throw new AssertionError("esperado <" + esperado + "> y real <" + real + ">");
        }
    }

    private static void cerca(double esperado, double real) {
        if (Math.abs(esperado - real) > 1e-9) {
            throw new AssertionError("esperado <" + esperado + "> y real <" + real + ">");
        }
    }

    private static void cierto(boolean condicion, String mensaje) {
        if (!condicion) {
            throw new AssertionError(mensaje);
        }
    }

    private static final String F1_COMPLETA = """
            Element.attr/1 src/main/java/org/jsoup/nodes/Element.java:100
              llamado por: Foo.a/0, Bar.b/1
              llama a: Baz.c/2
            Baz.c/2 src/main/java/org/jsoup/Baz.java:7
              llamado por: Element.attr/1
              llama a: -
            """;

    private static final String F2_COMPLETA = """
            Foo.a/0 -> Element.attr/1
            Bar.b/1 -> Element.attr/1
            Element.attr/1 -> Baz.c/2
            """;

    private static Necesidad llamadoresDe(String metodo, String... quienes) {
        return new Necesidad(metodo, true, Set.of(quienes));
    }

    private static Necesidad llamadosDe(String metodo, String... quienes) {
        return new Necesidad(metodo, false, Set.of(quienes));
    }

    static int tests() {
        prueba("normalizarLista: viñetas, espacios, comillas y el ? final", () -> igual(
                Set.of("A.a/0", "B.b/1", "C.c/2", "D.d/3", "E.e/4"),
                Logica.normalizarLista(false, "- A.a/0\n  * B.b/1 ?\n• `C.c/2`\n1. D.d/3?\n**E.e/4**\n\n")));
        prueba("normalizarLista: varios por linea, texto suelto y repetidos", () -> igual(
                Set.of("A.a/0", "B.b/1", "Outer.Inner.c/2"),
                Logica.normalizarLista(false, "Los llamadores son:\nA.a/0, B.b/1; A.a/0\nOuter.Inner.c/2 (src/x.java:3).")));
        prueba("normalizarLista: lo que no es Clase.metodo/n se ignora", () ->
                igual(Set.of(), Logica.normalizarLista(false, "Element.attr sin aridad\nninguno")));
        prueba("normalizarSiNo", () -> {
            igual("si", Logica.normalizarSiNo(false, "Sí"));
            igual("si", Logica.normalizarSiNo(false, "  si.\n"));
            igual("no", Logica.normalizarSiNo(false, "**No**, porque no aparece"));
            igual("no", Logica.normalizarSiNo(false, "«no»"));
            igual(null, Logica.normalizarSiNo(false, "quizá"));
            igual(null, Logica.normalizarSiNo(false, ""));
        });
        prueba("corregir llamadores: conjunto exacto", () -> {
            Nota nota = Logica.corregir(false, "llamadores", List.of("A.a/0", "B.b/1"), "- B.b/1\n- A.a/0 ?");
            cierto(nota.acierto(), "acierta");
            cerca(1, nota.precision());
            cerca(1, nota.exhaustividad());
        });
        prueba("corregir llamadores: de mas baja la precision", () -> {
            Nota nota = Logica.corregir(false, "llamadores", List.of("A.a/0", "B.b/1"), "A.a/0\nB.b/1\nC.c/2\nD.d/3");
            cierto(!nota.acierto(), "falla");
            cerca(0.5, nota.precision());
            cerca(1, nota.exhaustividad());
        });
        prueba("corregir llamadores: de menos baja la exhaustividad", () -> {
            Nota nota = Logica.corregir(false, "llamadores", List.of("A.a/0", "B.b/1", "C.c/2", "D.d/3"), "A.a/0");
            cierto(!nota.acierto(), "falla");
            cerca(1, nota.precision());
            cerca(0.25, nota.exhaustividad());
        });
        prueba("corregir llamadores: respuesta vacia", () -> {
            Nota nota = Logica.corregir(false, "llamadores", List.of("A.a/0", "B.b/1"), "ninguno");
            cierto(!nota.acierto(), "falla");
            cerca(0, nota.precision());
            cerca(0, nota.exhaustividad());
        });
        prueba("corregir si y no", () -> {
            cierto(Logica.corregir(false, "directo", List.of("si"), "Sí.").acierto(), "si");
            cierto(!Logica.corregir(false, "directo", List.of("si"), "no").acierto(), "no contra si");
            cierto(Logica.corregir(false, "camino2", List.of("no"), "No").acierto(), "no");
            cierto(!Logica.corregir(false, "camino2", List.of("no"), "tal vez").acierto(), "ilegible");
        });
        prueba("regla indulgente: una linea con prosa no cuenta aunque empiece por una etiqueta", () -> {
            String respuesta = "AbstractReflection.setAccessible/1 es llamado por:\n\nEqualsBuilder.reflectionAppend/3\nReflectionDiffBuilder.appendFields/1";
            igual(Set.of("AbstractReflection.setAccessible/1", "EqualsBuilder.reflectionAppend/3", "ReflectionDiffBuilder.appendFields/1"),
                    Logica.normalizarLista(false, respuesta));
            igual(Set.of("EqualsBuilder.reflectionAppend/3", "ReflectionDiffBuilder.appendFields/1"), Logica.normalizarLista(true, respuesta));
            igual(Set.of("A.a/0", "B.b/1", "C.c/2"), Logica.normalizarLista(true, "- A.a/0\n* B.b/1 ?, C.c/2\n"));
            cierto(Logica.corregir(true, "llamadores", List.of("EqualsBuilder.reflectionAppend/3", "ReflectionDiffBuilder.appendFields/1"), respuesta).acierto(),
                    "acierta con la regla indulgente");
            cierto(!Logica.corregir(false, "llamadores", List.of("EqualsBuilder.reflectionAppend/3", "ReflectionDiffBuilder.appendFields/1"), respuesta).acierto(),
                    "falla con la literal");
        });
        prueba("regla indulgente: el ultimo si o no de la respuesta", () -> {
            igual(null, Logica.normalizarSiNo(false, "Según la ficha, A no llama a B. Respuesta: **no**."));
            igual("no", Logica.normalizarSiNo(true, "Según la ficha, A llama a C, pero ese método no llama a B. Respuesta: **no**."));
            igual("si", Logica.normalizarSiNo(true, "Sí"));
            igual(null, Logica.normalizarSiNo(true, "quizá"));
        });
        prueba("parsearSalida: etiquetas, dudosas y recorte", () -> {
            Lista lista = Logica.parsearSalida("A.a/0 src/A.java:3\nB.b/1 src/B.java:9 ?\n+4 más\n");
            igual(List.of("A.a/0", "B.b/1"), lista.etiquetas());
            cierto(lista.dudosa(), "dudosa");
            cierto(lista.recortada(), "recortada");
            igual(new Lista(List.of(), false, false), Logica.parsearSalida("Sin resultados.\n"));
        });
        prueba("validez F1: ficha completa", () -> {
            igual(null, Logica.motivoInvalido(F1_COMPLETA, Formato.F1,
                    List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1"), llamadosDe("Element.attr/1", "Baz.c/2"))));
        });
        prueba("validez F1: un llamador que falta", () -> cierto(Logica.motivoInvalido(F1_COMPLETA, Formato.F1,
                List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1", "Otro.o/0"))) != null, "invalida"));
        prueba("validez F1: «+N más» oculta parte de la lista", () -> {
            String recortada = F1_COMPLETA.replace("Foo.a/0, Bar.b/1", "Foo.a/0, Bar.b/1 +2 más");
            cierto(Logica.motivoInvalido(recortada, Formato.F1, List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1"))) != null,
                    "invalida");
            igual(null, Logica.motivoInvalido(recortada, Formato.F1, List.of(llamadosDe("Element.attr/1", "Baz.c/2"))));
        });
        prueba("validez F1: sin bloque o con el bloque repetido", () -> {
            cierto(Logica.motivoInvalido(F1_COMPLETA, Formato.F1, List.of(llamadoresDe("Falta.f/0", "Foo.a/0"))) != null, "sin bloque");
            String repetida = F1_COMPLETA + "Element.attr/1 src/main/java/org/jsoup/Otro.java:5\n  llamado por: X.x/0\n  llama a: -\n";
            cierto(Logica.motivoInvalido(repetida, Formato.F1, List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1"))) != null,
                    "repetido");
        });
        prueba("validez F1: un nombre dudoso (?) no vale", () -> cierto(Logica.motivoInvalido(
                F1_COMPLETA.replace("Bar.b/1", "Bar.b/1?"), Formato.F1,
                List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1"))) != null, "dudoso"));
        prueba("validez F2: ficha completa", () -> igual(null, Logica.motivoInvalido(F2_COMPLETA, Formato.F2,
                List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1"), llamadosDe("Element.attr/1", "Baz.c/2")))));
        prueba("validez F2: una arista ya escrita en otro bloque sigue contando", () -> igual(null, Logica.motivoInvalido(
                "Element.attr/1 -> Baz.c/2\nFoo.a/0 -> Element.attr/1\n", Formato.F2,
                List.of(llamadosDe("Element.attr/1", "Baz.c/2"), llamadoresDe("Baz.c/2", "Element.attr/1")))));
        prueba("validez F2: «+N más» en los llamadores o en los llamados", () -> {
            String masLlamadores = F2_COMPLETA + "+2 más -> Element.attr/1\n";
            cierto(Logica.motivoInvalido(masLlamadores, Formato.F2, List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1"))) != null,
                    "llamadores");
            igual(null, Logica.motivoInvalido(masLlamadores, Formato.F2, List.of(llamadosDe("Element.attr/1", "Baz.c/2"))));
            String masLlamados = F2_COMPLETA + "Element.attr/1 -> +3 más\n";
            cierto(Logica.motivoInvalido(masLlamados, Formato.F2, List.of(llamadosDe("Element.attr/1", "Baz.c/2"))) != null, "llamados");
        });
        prueba("validez F2: lista distinta o arista dudosa", () -> {
            cierto(Logica.motivoInvalido(F2_COMPLETA, Formato.F2, List.of(llamadoresDe("Element.attr/1", "Foo.a/0"))) != null, "distinta");
            cierto(Logica.motivoInvalido(F2_COMPLETA.replace("Bar.b/1 ->", "Bar.b/1? ->"), Formato.F2,
                    List.of(llamadoresDe("Element.attr/1", "Foo.a/0", "Bar.b/1"))) != null, "dudosa");
        });
        prueba("estadistica: media, desviacion (n-1) y EE", () -> {
            double[] x = {1, 0, 1, 0};
            cerca(0.5, Logica.media(x));
            cerca(Math.sqrt(1.0 / 3), Logica.desviacion(x));
            cerca(Math.sqrt(1.0 / 3) / 2, Logica.ee(x));
            cerca(0, Logica.ee(new double[] {0.7}));
        });
        prueba("pareada: media de la diferencia por pregunta y su EE", () -> {
            Pareada pareada = Logica.pareada(new double[] {1, 1, 0, 1}, new double[] {0, 1, 0, 0});
            cerca(0.5, pareada.media());
            cerca(Math.sqrt(1.0 / 3) / 2, pareada.ee());
        });
        prueba("ganador: gana el de mas acierto; si empatan, el que gasta menos tokens", () -> {
            igual("F1", Logica.ganador(0.10, 0.02, 1.96, 900, 800));
            igual("F2", Logica.ganador(-0.10, 0.02, 1.96, 800, 900));
            igual("F1", Logica.ganador(0.01, 0.02, 1.96, 700, 800));
            igual("F2", Logica.ganador(-0.01, 0.02, 1.96, 900, 800));
            igual("F1", Logica.ganador(0, 0, 1.96, 700, 800));
            igual("empate", Logica.ganador(0, 0, 1.96, 800, 800));
        });
        prueba("parseClaude: resultado, tokens (entrada + cache leida + cache escrita) y coste", () -> {
            Respuesta r = Logica.parseClaude("""
                    {"is_error":false,"result":"Bar.b/1","total_cost_usd":0.0005,
                     "usage":{"input_tokens":2,"cache_creation_input_tokens":2451,"cache_read_input_tokens":649,"output_tokens":9}}""");
            igual("Bar.b/1", r.texto());
            igual(3102L, r.tokensEntrada());
            igual(9L, r.tokensSalida());
            cerca(0.0005, r.coste());
        });
        prueba("parseClaude: un error se lanza", () -> {
            try {
                Logica.parseClaude("{\"is_error\":true,\"result\":\"Credit balance is too low\",\"usage\":{}}");
                throw new AssertionError("no lanzo");
            } catch (IllegalStateException e) {
                cierto(e.getMessage().contains("Credit"), e.getMessage());
            }
        });
        prueba("parseAgy: respuesta y tokens, sin coste; el error de cuota se lanza", () -> {
            Respuesta r = Logica.parseAgy("""
                    {"status":"SUCCESS","response":"Bar.b/1","usage":{"input_tokens":100,"output_tokens":5,"cache_read_tokens":20}}""");
            igual("Bar.b/1", r.texto());
            igual(120L, r.tokensEntrada());
            igual(5L, r.tokensSalida());
            igual(null, r.coste());
            try {
                Logica.parseAgy("{\"status\":\"ERROR\",\"response\":\"\",\"error\":\"Individual quota reached\",\"usage\":{\"input_tokens\":0}}");
                throw new AssertionError("no lanzo");
            } catch (IllegalStateException e) {
                cierto(e.getMessage().contains("quota"), e.getMessage());
            }
        });
        prueba("orden: cada pregunta y repeticion lleva los dos formatos y el primero rota", () -> {
            List<Llamada> orden = Logica.orden(4, 3);
            igual(24, orden.size());
            for (int q = 0; q < 4; q++) {
                for (int r = 1; r <= 3; r++) {
                    int pregunta = q;
                    int repeticion = r;
                    List<Llamada> par = orden.stream().filter(c -> c.pregunta() == pregunta && c.repeticion() == repeticion).toList();
                    igual(2, par.size());
                    cierto(par.get(0).formato() != par.get(1).formato(), "dos formatos distintos");
                    cierto(orden.indexOf(par.get(1)) == orden.indexOf(par.get(0)) + 1, "seguidas");
                }
            }
            long primerosF1 = java.util.stream.IntStream.range(0, orden.size() / 2).filter(i -> orden.get(2 * i).formato() == Formato.F1).count();
            igual(6L, primerosF1);
            cierto(orden.get(0).formato() != orden.get(2).formato(), "rota entre preguntas");
            cierto(orden.get(0).formato() != orden.stream().filter(c -> c.pregunta() == 0 && c.repeticion() == 2).findFirst().orElseThrow().formato(),
                    "rota entre repeticiones");
        });
        prueba("prompt: el mismo texto en los dos formatos, salvo la ficha, y el formato de respuesta segun el tipo", () -> {
            Pregunta lista = new Pregunta("q1", "jsoup", "llamadores", "¿Qué métodos llaman a Element.attr/1?", List.of("Foo.a/0"), "Element.attr()",
                    "", F1_COMPLETA, F2_COMPLETA);
            igual(Logica.prompt(lista, Formato.F1).replace(F1_COMPLETA, "@"), Logica.prompt(lista, Formato.F2).replace(F2_COMPLETA, "@"));
            cierto(Logica.prompt(lista, Formato.F1).contains("Clase.metodo/n"), "pide una linea por metodo");
            cierto(Logica.prompt(lista, Formato.F1).indexOf(F1_COMPLETA) < Logica.prompt(lista, Formato.F1).indexOf("Pregunta:"), "ficha antes que la pregunta");
            Pregunta siNo = new Pregunta("q2", "jsoup", "directo", "¿Llama A.a/0 directamente a B.b/0?", List.of("si"), "A.a(), B.b()", "", "x", "y");
            cierto(Logica.prompt(siNo, Formato.F2).contains("«si» o «no»"), "pide si o no");
        });
        prueba("Json: ida y vuelta", () -> {
            String texto = "{\"a\":[1,2.5,\"x\\ny\\\"z\"],\"b\":{\"c\":true,\"d\":null},\"e\":\"añ\\u00e9\"}";
            Object valor = Json.parse(texto);
            igual(valor, Json.parse(Json.write(valor)));
            igual("x\ny\"z", ((List<?>) ((java.util.Map<?, ?>) valor).get("a")).get(2));
            igual("añé", ((java.util.Map<?, ?>) valor).get("e"));
        });
        System.out.println(total - fallos + "/" + total + " pruebas pasan");
        return fallos;
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.err.println("Uso: java tests/MapaFase1.java test|preguntas|medir|resumen ...");
            System.exit(1);
        }
        Map<String, String> opciones = new HashMap<>();
        for (int i = 1; i + 1 < args.length; i += 2) {
            opciones.put(args[i].substring(2), args[i + 1]);
        }
        switch (args[0]) {
            case "test" -> System.exit(tests() == 0 ? 0 : 1);
            case "preguntas" -> preguntas(opciones);
            case "medir" -> medir(opciones);
            case "resumen" -> resumen(opciones);
            default -> {
                System.err.println("Modo desconocido: " + args[0]);
                System.exit(1);
            }
        }
    }
}
