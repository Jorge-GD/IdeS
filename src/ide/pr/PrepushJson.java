package ide.pr;

import ide.server.JsonWriter;

/**
 * Serializa un PrepushReport a JSON usando JsonWriter.
 */
public final class PrepushJson {

    private PrepushJson() {}

    public static String toJson(PrepushReport report) {
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", report.repo())
                .field("branch", report.branch())
                .field("ok", !report.hasFailures())
                .field("configPresent", report.configPresent())
                .field("hasOwnCommits", report.hasOwnCommits())
                .field("tituloPropuesto", report.tituloPropuesto())
                .field("cuerpoPropuesto", report.cuerpoPropuesto())
                .name("checks").beginArray();
        for (PrepushReport.Check c : report.checks()) {
            jw.beginObject()
                    .field("id", c.id())
                    .field("estado", c.estado().name())
                    .field("detalle", c.detalle())
                    .field("ubicacion", c.ubicacion())
                    .endObject();
        }
        jw.endArray().endObject();
        return jw.toString();
    }
}
