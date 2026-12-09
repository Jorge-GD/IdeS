package ide.server;

import com.sun.net.httpserver.HttpExchange;
import ide.AgentMetrics;
import ide.ArregloJson;
import ide.ChatStore;
import ide.JvmLock;
import ide.LineClip;
import ide.ProcessInspector;
import ide.RepoConfig;
import ide.RepoStore;
import ide.TaskDefinition;
import ide.TaskRegistry;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Handlers HTTP para agente, handoff, tareas, guardian de JVM y estado del sistema.
 */
final class ExecutionEndpoints {

    private final RepoStore repoStore;
    private final AgentSessionManager agentManager;
    private final TaskSessionManager taskManager;
    private final SystemStatusService statusService;

    ExecutionEndpoints(
            RepoStore repoStore,
            AgentSessionManager agentManager,
            TaskSessionManager taskManager,
            SystemStatusService statusService) {
        this.repoStore = repoStore;
        this.agentManager = agentManager;
        this.taskManager = taskManager;
        this.statusService = statusService;
    }

    void handleAgentAsk(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        boolean write = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "write"), false);
        String model = IdeServer.firstParam(query, "model");
        String effort = IdeServer.firstParam(query, "effort");
        String skill = IdeServer.firstParam(query, "skill");
        boolean noUpdate = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "noUpdate"), false);
        String test = IdeServer.firstParam(query, "test");
        boolean lanzarIgual = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "lanzarIgual"), false);
        boolean reintentar = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "reintentar"), false);
        String taskText = IdeServer.readBodyText(exchange, IdeServer.MAX_ASK_BODY_BYTES);

        AgentSessionManager.AskLaunch launched = agentManager.startAsk(
                repo, taskText, write, model, effort, skill, noUpdate, test, lanzarIgual, reintentar);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("runId", launched.runId())
                .field("repo", launched.repoId())
                .field("status", "running")
                .field("redactions", launched.redactions());
        if (launched.fotoId() != null && !launched.fotoId().isEmpty()) {
            jw.field("fotoId", launched.fotoId());
        }
        if (launched.fotoWarning() != null && !launched.fotoWarning().isEmpty()) {
            jw.field("fotoWarning", launched.fotoWarning());
        }
        if (launched.plan() != null) {
            jw.field("test", launched.plan().test())
                    .field("intento", launched.plan().intento())
                    .name("avisos").stringArray(launched.plan().avisos());
        }
        IdeServer.sendJson(exchange, 202, jw.endObject().toString());
    }

    void handleAgentOutput(HttpExchange exchange, String runId, Map<String, List<String>> query) throws IOException {
        long offset = IdeServer.parseLongParam(IdeServer.firstParam(query, "offset"), 0L, "offset");
        int maxBytes = IdeServer.parseIntParam(IdeServer.firstParam(query, "maxBytes"), LogTailReader.DEFAULT_MAX_BYTES, "maxBytes");
        AgentSessionManager.OutputSnapshot snap = agentManager.readOutput(runId, offset, maxBytes);
        LogTailReader.Chunk c = snap.chunk();
        AgentMetrics m = snap.metrics() == null ? AgentMetrics.empty() : snap.metrics();
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("runId", snap.runId())
                .field("repo", snap.repoId())
                .field("status", snap.status())
                .field("done", snap.done())
                .field("exitCode", snap.exitCode())
                .field("timedOut", snap.timedOut())
                .field("offset", c.offset())
                .field("nextOffset", c.nextOffset())
                .field("totalBytes", c.totalBytes())
                .field("hasMore", c.hasMore())
                .field("text", c.text())
                .field("replyRedactions", snap.replyRedactions())
                .field("handoffStatus", snap.handoffStatus())
                .field("handoffPending", snap.handoffPending())
                .field("handoffError", snap.handoffError())
                .field("durationMs", m.durationMs())
                .field("model", m.model())
                .field("effort", m.effort())
                .field("skill", m.skill());
        jw.fieldNumberOrNull("totalTokens", m.totalTokens());
        jw.fieldNumberOrNull("costUsd", m.costUsd());
        jw.fieldNumberOrNull("nanoAiu", m.nanoAiu());
        jw.fieldNumberOrNull("premiumRequests", m.premiumRequests());
        if (snap.arreglo() != null) {
            ArregloJson.write(jw, snap.arreglo());
        }
        jw.endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleAgentEscritura(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String json = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("enCurso", agentManager.escrituraEnCurso(repo))
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    /** El ultimo resultado de una tarea de escritura del repo, de la ventana o de la orden (los campos del resultado, mas rama y hora); {@code hay:false} si no hay. */
    void handleAgentUltimo(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String sinResultado = new JsonWriter().beginObject().field("repo", repo.id()).field("hay", false).endObject().toString();
        IdeServer.sendJson(exchange, 200, agentManager.ultimo(repo.id()).orElse(sinResultado));
    }

    /** Cerrar la tarjeta del resultado: el servidor lo olvida. */
    void handleAgentUltimoOlvidar(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        agentManager.olvidarUltimo(repo.id());
        IdeServer.sendJson(exchange, 200,
                new JsonWriter().beginObject().field("ok", true).field("repo", repo.id()).endObject().toString());
    }

    void handleAgentCancel(HttpExchange exchange, String runId) throws IOException {
        AgentSessionManager.CancelResult res = agentManager.cancelRun(runId);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("runId", res.runId())
                .field("repo", res.repoId())
                .field("cancelled", res.cancelled())
                .name("pids").beginArray();
        for (long pid : res.pids()) {
            jw.numberValue(pid);
        }
        jw.endArray().endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleAgentContext(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        AgentSessionManager.ContextSnapshot ctx = agentManager.readContext(repo);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", ctx.repoId())
                .field("model", ctx.model())
                .field("effort", ctx.effort())
                .field("defaultSkill", ctx.defaultSkill())
                .field("writeDefaultSkill", ctx.writeDefaultSkill())
                .name("availableModels").stringArray(ctx.availableModels())
                .name("availableEfforts").stringArray(ctx.availableEfforts())
                .field("globalInstructions", ctx.globalInstructions())
                .field("globalUpdatedAt", ctx.globalUpdatedAt())
                .field("repoInstructions", ctx.repoInstructions())
                .field("repoInstructionsUpdatedAt", ctx.repoInstructionsUpdatedAt())
                .field("handoff", ctx.handoff())
                .field("handoffUpdatedAt", ctx.handoffUpdatedAt())
                .field("tasksContent", ctx.tasksContent())
                .field("tasksUpdatedAt", ctx.tasksUpdatedAt())
                .name("chat").beginArray();
        for (ChatStore.Turn t : ctx.chat()) {
            jw.beginObject()
                    .field("timestamp", t.timestamp())
                    .field("user", LineClip.clipLines(t.user()))
                    .field("assistant", LineClip.clipLines(t.assistant()))
                    .endObject();
        }
        jw.endArray()
                .field("pendingHandoff", ctx.pendingHandoff())
                .endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleAgentDocSave(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String kind = IdeServer.firstParam(query, "kind");
        String body = IdeServer.readBodyText(exchange, IdeServer.MAX_BODY_BYTES);
        AgentSessionManager.DocSaveResult saved = agentManager.saveDoc(repo, kind, body);
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("kind", saved.kind())
                .field("content", saved.content())
                .field("updatedAt", saved.updatedAt())
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleAgentChatNew(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        Path archived = agentManager.resetChat(repo.id());
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("archivedFile", archived == null ? "" : archived.getFileName().toString())
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleHandoffPending(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        AgentSessionManager.PendingProposal p = agentManager.getPendingProposal(repo.id());
        if (p == null) {
            String json = new JsonWriter()
                    .beginObject()
                    .field("repo", repo.id())
                    .field("pending", false)
                    .field("runId", "")
                    .field("replacedPrevious", false)
                    .field("notice", "")
                    .field("diff", "")
                    .field("removedTrampas", 0)
                    .field("removedDecisiones", 0)
                    .endObject()
                    .toString();
            IdeServer.sendJson(exchange, 200, json);
            return;
        }
        String json = new JsonWriter()
                .beginObject()
                .field("repo", p.repoId())
                .field("pending", true)
                .field("runId", p.runId())
                .field("replacedPrevious", p.replacedPrevious())
                .field("notice", p.notice())
                .field("diff", p.diff())
                .field("removedTrampas", p.removedTrampas())
                .field("removedDecisiones", p.removedDecisiones())
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleHandoffUpdate(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        AgentSessionManager.AskLaunch launched = agentManager.startHandoffUpdate(repo);
        String json = new JsonWriter()
                .beginObject()
                .field("runId", launched.runId())
                .field("repo", launched.repoId())
                .field("status", "running")
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 202, json);
    }

    void handleHandoffApply(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        agentManager.applyPending(repo.id());
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("applied", true)
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleHandoffDiscard(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        boolean discarded = agentManager.discardPending(repo.id());
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("discarded", discarded)
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleTasksList(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        List<TaskDefinition> tasks = taskManager.listTasks(repo.id());
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .name("tasks").beginArray();
        for (TaskDefinition t : tasks) {
            jw.beginObject()
                    .field("name", t.name())
                    .field("kind", t.kind())
                    .field("port", t.port())
                    .field("dir", t.dir())
                    .name("defaultArgs").stringArray(t.defaultArgs())
                    .name("envKeys").stringArray(List.copyOf(t.env().keySet()))
                    .field("filter", t.filter())
                    .name("steps").stringArray(t.steps())
                    .field("cmd", t.cmd())
                    .endObject();
        }
        jw.endArray().endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleTasksRun(HttpExchange exchange, Map<String, List<String>> query)
            throws IOException, InterruptedException {
        RepoConfig repo = requireRepo(query);
        String task = IdeServer.firstParam(query, "task");
        List<String> args = query.getOrDefault("arg", List.of());
        boolean noWait = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "noWait"), false);
        boolean portAuto = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "portAuto"), false);

        TaskSessionManager.TaskLaunch launch = taskManager.startTask(repo, task, args, noWait, portAuto);
        String json = new JsonWriter()
                .beginObject()
                .field("runId", launch.runId())
                .field("repo", launch.repoId())
                .field("task", launch.task())
                .field("kind", launch.kind())
                .field("status", launch.status())
                .field("queued", launch.queued())
                .field("message", launch.message())
                .field("lockHolder", launch.lockHolder())
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 202, json);
    }

    void handleTasksOutput(HttpExchange exchange, String runId, Map<String, List<String>> query) throws IOException {
        long offset = IdeServer.parseLongParam(IdeServer.firstParam(query, "offset"), 0L, "offset");
        int maxBytes = IdeServer.parseIntParam(IdeServer.firstParam(query, "maxBytes"), LogTailReader.DEFAULT_MAX_BYTES, "maxBytes");
        TaskSessionManager.TaskOutputSnapshot snap = taskManager.readOutput(runId, offset, maxBytes);
        LogTailReader.Chunk c = snap.chunk();
        String json = new JsonWriter()
                .beginObject()
                .field("runId", snap.runId())
                .field("repo", snap.repoId())
                .field("task", snap.task())
                .field("kind", snap.kind())
                .field("status", snap.status())
                .field("done", snap.done())
                .field("queued", snap.queued())
                .field("pid", snap.pid())
                .field("port", snap.port())
                .field("exitCode", snap.exitCode())
                .field("message", snap.message())
                .field("offset", c.offset())
                .field("nextOffset", c.nextOffset())
                .field("totalBytes", c.totalBytes())
                .field("hasMore", c.hasMore())
                .field("text", c.text())
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleTasksStop(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        String runId = IdeServer.firstParam(query, "runId");
        String repoId = IdeServer.firstParam(query, "repo");
        String task = IdeServer.firstParam(query, "task");
        TaskSessionManager.StopResult res = taskManager.stop(runId, repoId, task);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("stopped", res.stopped())
                .name("pids").beginArray();
        for (long pid : res.pids()) {
            jw.numberValue(pid);
        }
        jw.endArray().endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleGuardianStatus(HttpExchange exchange) throws IOException {
        TaskSessionManager.GuardianStatus st = taskManager.guardianStatus();
        JsonWriter jw = new JsonWriter().beginObject();
        if (st.lock().isPresent()) {
            JvmLock.LockInfo l = st.lock().get();
            jw.name("lock").beginObject()
                    .field("pid", l.pid())
                    .field("repo", l.repo())
                    .field("task", l.task())
                    .field("startedAt", l.startedAt().toString())
                    .endObject();
        } else {
            jw.fieldNull("lock");
        }
        jw.name("queue").beginArray();
        for (TaskSessionManager.QueuedBuild q : st.queue()) {
            jw.beginObject()
                    .field("runId", q.runId())
                    .field("repo", q.repo())
                    .field("task", q.task())
                    .field("waitingFor", q.waitingFor())
                    .endObject();
        }
        jw.endArray().name("runningTasks").beginArray();
        for (TaskRegistry.RunningTask t : st.runningTasks()) {
            writeRunningTaskJson(jw, t);
        }
        jw.endArray().name("services").beginArray();
        for (TaskRegistry.RunningTask s : st.services()) {
            writeRunningTaskJson(jw, s);
        }
        jw.endArray().name("externalMavenBuilds").beginArray();
        for (ProcessInspector.ExternalProcess p : st.externalMavenBuilds()) {
            writeExternalProcJson(jw, p);
        }
        jw.endArray().name("externalJavaProcesses").beginArray();
        for (ProcessInspector.ExternalProcess p : st.externalJavaProcesses()) {
            writeExternalProcJson(jw, p);
        }
        jw.endArray().endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleGuardianPort(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        int portNum = IdeServer.parseIntParam(IdeServer.firstParam(query, "port"), -1, "port");
        TaskSessionManager.PortCheckResult res = taskManager.inspectPort(portNum);
        String json = new JsonWriter()
                .beginObject()
                .field("port", res.port())
                .field("occupied", res.occupied())
                .field("ownerType", res.ownerType())
                .field("owner", res.owner())
                .field("pid", res.pid())
                .field("proposedPort", res.proposedPort())
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleStatus(HttpExchange exchange) throws IOException {
        SystemStatusService.StatusSnapshot snap = statusService.snapshot();
        String json = new JsonWriter()
                .beginObject()
                .field("ramFreeBytes", snap.ramFreeBytes())
                .field("ramTotalBytes", snap.ramTotalBytes())
                .field("heapUsedBytes", snap.heapUsedBytes())
                .field("heapMaxBytes", snap.heapMaxBytes())
                .field("managedActiveCount", snap.managedActiveCount())
                .field("externalJavaCount", snap.externalJavaCount())
                .field("activeJvms", snap.activeJvms())
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    private RepoConfig requireRepo(Map<String, List<String>> query) throws IOException {
        return IdeServer.requireRepo(repoStore, query);
    }

    private static void writeRunningTaskJson(JsonWriter jw, TaskRegistry.RunningTask t) {
        jw.beginObject()
                .field("repo", t.repo())
                .field("task", t.task())
                .field("kind", t.kind())
                .field("pid", t.pid())
                .field("port", t.port())
                .field("startedAt", t.startedAt().toString())
                .field("command", t.command())
                .endObject();
    }

    private static void writeExternalProcJson(JsonWriter jw, ProcessInspector.ExternalProcess p) {
        jw.beginObject()
                .field("pid", p.pid())
                .field("startedAt", p.startedAt().toString())
                .field("commandLine", p.commandLine())
                .endObject();
    }
}
