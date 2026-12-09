package ide.pr;

import ide.server.JsonWriter;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.Map;

/**
 * Serializa un SonarReport a JSON usando JsonWriter. Escribe por trozos: con 20.000 filas la respuesta pasa de 5 MB
 * y la ventana solo tiene 48 MB de memoria.
 */
public final class SonarJson {

    private SonarJson() {}

    public static String toJson(SonarReport r) {
        StringWriter out = new StringWriter();
        try {
            write(r, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toString();
    }

    public static void write(SonarReport r, Writer out) throws IOException {
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", r.repo())
                .field("loaded", true)
                .field("sourceFile", r.sourceFile())
                .field("analysisDateIso", r.analysisDateIso())
                .field("rawDateText", r.rawDateText())
                .field("ficherosCambiadosTrasFecha", r.ficherosCambiadosTrasFecha())
                .field("filasEnFicherosCambiados", r.filasEnFicherosCambiados())
                .field("totalLeidas", r.totalLeidas())
                .field("totalFiltradas", r.totalFiltradas())
                .field("filasLineaRara", r.filasLineaRara())
                .field("cuadran", r.cuadran())
                .field("noCuadran", r.noCuadran())
                .field("porcentajeNoCuadran", r.porcentajeNoCuadran())
                .field("umbralPorcentaje", r.umbralPorcentaje())
                .field("pareceViejo", r.pareceViejo())
                .field("avisoViejo", r.avisoViejo());

        jw.name("porTipo").beginObject();
        for (Map.Entry<String, Integer> e : r.porTipo().entrySet()) {
            jw.field(e.getKey(), e.getValue());
        }
        jw.endObject();

        jw.name("porGravedad").beginObject();
        for (Map.Entry<String, Integer> e : r.porGravedad().entrySet()) {
            jw.field(e.getKey(), e.getValue());
        }
        jw.endObject();

        jw.name("issuesByRule").beginArray();
        for (XlsxReader.RuleSummary rs : r.issuesByRule()) {
            jw.beginObject()
                    .field("ruleName", rs.ruleName())
                    .field("count", rs.count())
                    .endObject();
        }
        jw.endArray();

        jw.name("byFile").beginArray();
        for (SonarReport.GroupCount g : r.byFile()) {
            jw.beginObject()
                    .field("key", g.key())
                    .field("total", g.total())
                    .field("noCuadran", g.noCuadran())
                    .endObject();
            out.write(jw.drain());
        }
        jw.endArray();

        jw.name("byFamily").beginArray();
        for (SonarReport.GroupCount g : r.byFamily()) {
            jw.beginObject()
                    .field("key", g.key())
                    .field("total", g.total())
                    .field("noCuadran", g.noCuadran())
                    .endObject();
            out.write(jw.drain());
        }
        jw.endArray();

        jw.name("rows").beginArray();
        for (SonarReport.IssueRow row : r.rows()) {
            jw.beginObject()
                    .field("rowNum", row.rowNum())
                    .field("severity", row.severity())
                    .field("issueType", row.issueType())
                    .field("message", row.message())
                    .field("family", row.family())
                    .field("path", row.path())
                    .field("line", row.line())
                    .field("rareLine", row.rareLine())
                    .field("cuadra", row.cuadra())
                    .field("motivo", row.motivo())
                    .endObject();
            out.write(jw.drain());
        }
        jw.endArray().endObject();
        out.write(jw.drain());
    }
}
