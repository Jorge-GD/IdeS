package ide.pr;

import ide.server.JsonWriter;

/**
 * Serializa un PrChecksReport a JSON usando JsonWriter.
 */
public final class PrChecksJson {

    private PrChecksJson() {}

    public static String toJson(PrChecksReport report) {
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", report.repo())
                .field("branch", report.branch())
                .field("estado", report.estado().name())
                .field("ghAvailable", report.ghAvailable())
                .field("ghError", report.ghError())
                .field("hasPr", report.hasPr())
                .field("prNumber", report.prNumber())
                .field("prTitle", report.prTitle())
                .field("prUrl", report.prUrl())
                .field("draft", report.draft())
                .field("baseBranch", report.baseBranch())
                .field("noChecksReported", report.noChecksReported())
                .name("checks").beginArray();
        for (PrChecksReport.CheckDetail c : report.checks()) {
            jw.beginObject()
                    .field("name", c.name())
                    .field("state", c.state())
                    .field("bucket", c.bucket())
                    .field("workflow", c.workflow())
                    .field("link", c.link())
                    .endObject();
        }
        jw.endArray().name("missingChecks").beginArray();
        for (PrChecksReport.MissingCheck m : report.missingChecks()) {
            jw.beginObject()
                    .field("name", m.name())
                    .field("hint", m.hint())
                    .endObject();
        }
        jw.endArray().name("failedLogs").beginArray();
        for (PrChecksReport.FailedLog fl : report.failedLogs()) {
            jw.beginObject()
                    .field("checkName", fl.checkName())
                    .field("runId", fl.runId())
                    .field("savedPath", fl.savedPath())
                    .field("totalLines", fl.totalLines())
                    .name("lines").stringArray(fl.lines())
                    .endObject();
        }
        jw.endArray().endObject();
        return jw.toString();
    }
}
