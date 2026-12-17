package ide.revision;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * La revisión como texto para `ide revisar`: el estado, los hallazgos (R1 Configuración  ruta:42), y siempre una última
 * línea con el modelo, el esfuerzo (si la llamada lo lleva), las llamadas, la duración y el gasto.
 */
public final class RevisionText {

    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private RevisionText() {}

    /** El texto para la terminal: lo que escribió el agente no lleva secuencias de escape ni otros caracteres de control. */
    public static String render(Map<String, Object> r) {
        return sinControl(renderBruto(r));
    }

    static String sinControl(String texto) {
        StringBuilder sb = new StringBuilder(texto.length());
        texto.codePoints().filter(c -> c == '\n' || c == '\t' || !(c < 32 || (c >= 127 && c <= 159))).forEach(sb::appendCodePoint);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static String renderBruto(Map<String, Object> r) {
        StringBuilder sb = new StringBuilder();
        String estado = String.valueOf(r.get("estado"));
        List<Map<String, Object>> hallazgos = r.get("hallazgos") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
        List<Map<String, Object>> dentro = new ArrayList<>();
        List<Map<String, Object>> fuera = new ArrayList<>();
        for (Map<String, Object> h : hallazgos) {
            (Boolean.TRUE.equals(h.get("enCambio")) ? dentro : fuera).add(h);
        }

        sb.append(cabecera(r, estado, dentro.size(), fuera.size())).append('\n');
        if (r.get("hora") instanceof String hora && !hora.isEmpty()) {
            sb.append("Hecha el ").append(HORA.format(Instant.parse(hora))).append(" sobre HEAD ").append(corto(r.get("head")))
                    .append(" (base ").append(corto(r.get("mergeBase"))).append(")\n");
        }
        if (Boolean.FALSE.equals(r.get("vigente"))) {
            sb.append("De otro estado: ").append(r.get("motivoNoVigente")).append(". No cuenta para lo que se va a subir.\n");
        }
        if (Boolean.TRUE.equals(r.get("parcial"))) {
            sb.append("Parcial: revisados ").append(r.get("ficherosRevisados")).append(" de ").append(r.get("ficherosTotal"))
                    .append(" ficheros. Sin revisar (no cupieron en el tope de caracteres): ")
                    .append(String.join(", ", strings(r.get("sinRevisar")))).append('\n');
        }
        if (CON.equals(estado) || RevisionService.SIN_HALLAZGOS.equals(estado)) {
            if (num(r.get("descartados")) > 0) {
                sb.append(num(r.get("descartados"))).append(num(r.get("descartados")) == 1 ? " descartado" : " descartados")
                        .append(": su cita no está en el código.\n");
            }
            if (num(r.get("sinComprobar")) > 0) {
                long n = num(r.get("sinComprobar"));
                sb.append(n).append(n == 1 ? " hallazgo sin comprobar" : " hallazgos sin comprobar")
                        .append(": el agente dio más de ").append(RevisionService.MAX_COMPROBADOS)
                        .append(" y solo se comprueban los primeros.\n");
            }
        }
        for (Map<String, Object> h : dentro) {
            hallazgo(sb, h);
        }
        if (!fuera.isEmpty()) {
            sb.append("\nFuera del cambio (").append(fuera.size()).append("):\n");
            for (Map<String, Object> h : fuera) {
                hallazgo(sb, h);
            }
        }
        if (r.get("falta") instanceof String falta && !falta.isBlank()) {
            sb.append("\nAl agente le faltó: ").append(falta).append('\n');
        }
        List<String> ignoradas = strings(r.get("opcionesIgnoradas"));
        if (!ignoradas.isEmpty()) {
            sb.append("\nOpciones ignoradas de la config del agente (la revisión es de solo lectura): ")
                    .append(String.join(", ", ignoradas)).append('\n');
        }
        sb.append('\n').append(datos(r)).append('\n');
        return sb.toString();
    }

    private static final String CON = RevisionService.CON_HALLAZGOS;

    private static String cabecera(Map<String, Object> r, String estado, int dentro, int fuera) {
        return switch (estado) {
            case RevisionService.CON_HALLAZGOS -> "CON HALLAZGOS · " + (dentro + fuera) + " (" + dentro + " en el cambio, "
                    + fuera + " fuera del cambio) en " + r.get("rama") + " contra " + r.get("base");
            case RevisionService.SIN_HALLAZGOS -> "Sin hallazgos en R1–R8. No es una aprobación: el agente no ejecuta nada.";
            case RevisionService.NO_VALE -> "NO VALE: " + r.get("motivo") + ". Ningún hallazgo. Esto no dice nada del código.";
            case RevisionService.PARADA -> "PARADA: " + r.get("motivo") + ". Sin resultado.";
            case RevisionService.EN_CURSO -> "EN CURSO: revisando " + r.get("base") + "...HEAD con " + r.get("modelo") + ".";
            default -> estado;
        };
    }

    private static void hallazgo(StringBuilder sb, Map<String, Object> h) {
        sb.append('\n').append(h.get("regla")).append(' ').append(h.get("reglaNombre")).append("  ")
                .append(h.get("fichero")).append(':').append(h.get("linea")).append('\n');
        sb.append("  ").append(h.get("que_pasa")).append('\n');
        sb.append("  cita: ").append(h.get("cita")).append('\n');
        if (Boolean.TRUE.equals(h.get("lineaCorregida"))) {
            sb.append("  línea corregida: dijo ").append(h.get("lineaDicha")).append(", está en ").append(h.get("linea")).append('\n');
        }
        if ("antes".equals(h.get("lado"))) {
            sb.append("  antes · borrada en la base\n");
        }
    }

    /** modelo <m> · esfuerzo <e> · N llamada(s) · <duración> · gasto <cifra o sin medir>. */
    static String datos(Map<String, Object> r) {
        String pedido = String.valueOf(r.get("modelo"));
        String informado = r.get("modeloInformado") instanceof String s ? s : "";
        String modelo = informado.isBlank() || informado.equals(pedido) ? pedido : informado + " (pedido: " + pedido + ")";
        StringBuilder sb = new StringBuilder("modelo ").append(modelo);
        if (r.get("esfuerzo") instanceof String e && !e.isBlank()) {
            sb.append(" · esfuerzo ").append(e);
        }
        if (r.get("llamadas") instanceof Number n) {
            sb.append(" · ").append(n.longValue()).append(n.longValue() == 1 ? " llamada" : " llamadas");
        }
        if (r.get("duracionMs") instanceof Number ms) {
            sb.append(" · ").append(duracion(ms.longValue()));
        }
        if (!RevisionService.EN_CURSO.equals(r.get("estado"))) {
            sb.append(" · gasto ").append(gasto(r.get("gasto")));
        }
        return sb.toString();
    }

    static String gasto(Object gasto) {
        if (gasto instanceof Map<?, ?> g) {
            if (g.get("creditos") instanceof Number c) {
                return cifra(c.doubleValue(), " créditos");
            }
            if (g.get("usd") instanceof Number u) {
                return cifra(u.doubleValue(), " $");
            }
        }
        return "sin medir";
    }

    /** Dos decimales; un gasto que no llega a un céntimo no se escribe como 0,00. */
    private static String cifra(double v, String unidad) {
        return (v > 0 && v < 0.01 ? "menos de 0,01" : dos(v)) + unidad;
    }

    private static String dos(double v) {
        return String.format(Locale.ROOT, "%.2f", v).replace('.', ',');
    }

    private static String duracion(long ms) {
        long s = Math.round(ms / 1000.0);
        return s < 60 ? s + " s" : (s / 60) + " min " + (s % 60) + " s";
    }

    private static String corto(Object hash) {
        String h = String.valueOf(hash);
        return h.length() > 7 ? h.substring(0, 7) : h;
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0;
    }

    private static List<String> strings(Object o) {
        return o instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
    }
}
