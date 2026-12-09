package ide.pr;

import ide.server.JsonWriter;

/**
 * Serializa respuestas de PR1b (preview y resultados de commit/push/crear).
 */
public final class PrDeliveryJson {

    private PrDeliveryJson() {}

    public static String previewToJson(PrDeliveryService.EnvPreview p) {
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", p.repo())
                .field("branch", p.branch())
                .field("headSha", p.headSha())
                .field("remote", p.remote())
                .field("baseBranch", p.baseBranch())
                .field("commitsModo", p.commitsModo())
                .field("commitsFrente", p.commitsFrente())
                .field("protectedBranch", p.protectedBranch())
                .field("ramaSuelta", p.ramaSuelta())
                .field("ramaSueltaMotivo", p.ramaSueltaMotivo())
                .field("tituloPropuesto", p.tituloPropuesto())
                .field("cuerpoPropuesto", p.cuerpoPropuesto())
                .name("remotes").stringArray(p.remotes())
                .name("commits").stringArray(p.commits())
                .name("files").stringArray(p.pendingFiles())
                .name("pr1Mal").beginArray();
        for (PrepushReport.Check c : p.pr1Mal()) {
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

    public static String actionToJson(PrDeliveryService.ActionResult r) {
        return new JsonWriter()
                .beginObject()
                .field("hecho", r.hecho())
                .field("motivo", r.motivo())
                .field("salida", r.salida())
                .endObject()
                .toString();
    }
}
