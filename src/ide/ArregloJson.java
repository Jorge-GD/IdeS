package ide;

import ide.server.JsonWriter;

/**
 * JSON del resultado de «Arreglar con el test que decide»: lo mismo en `ide ask --json` y en la respuesta del servidor.
 */
public final class ArregloJson {

    private ArregloJson() {}

    public static String toJson(ArregloService.Resultado r) {
        JsonWriter jw = new JsonWriter().beginObject();
        write(jw, r);
        return jw.endObject().toString();
    }

    /** Escribe los campos del resultado en el objeto JSON abierto de jw. */
    public static void write(JsonWriter jw, ArregloService.Resultado r) {
        jw.field("resultado", r.resultado())
                .field("test", r.test())
                .field("orden", r.orden())
                .field("intento", r.intento())
                .name("fallo").beginArray();
        for (ArregloService.Fallo f : r.fallo()) {
            jw.beginObject()
                    .field("fichero", f.fichero())
                    .field("linea", f.linea())
                    .field("mensaje", f.mensaje())
                    .endObject();
        }
        jw.endArray().name("avisos").stringArray(r.avisos());
        jw.field("agenteLanzado", r.agenteLanzado()).field("rechazo", r.rechazo());
        AgentMetrics m = r.coste();
        jw.name("coste").beginObject().field("durationMs", m.durationMs());
        jw.fieldNumberOrNull("totalTokens", m.totalTokens());
        jw.fieldNumberOrNull("costUsd", m.costUsd());
        jw.fieldNumberOrNull("nanoAiu", m.nanoAiu());
        jw.fieldNumberOrNull("premiumRequests", m.premiumRequests());
        jw.endObject();
    }
}
