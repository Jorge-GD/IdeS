package ide.server;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ide.AgentRunner;
import ide.AppConfig;
import ide.ChatStore;
import ide.CommandLine;
import ide.GitClient;
import ide.HandoffStore;
import ide.JvmLock;
import ide.ProcessInspector;
import ide.RepoConfig;
import ide.RepoStore;
import ide.TaskDefinition;
import ide.TaskRegistry;
import ide.TaskRunner;
import ide.nav.DefinitionCandidate;
import ide.nav.FieldSymbol;
import ide.nav.FileOutline;
import ide.nav.JavaLevelResolver;
import ide.nav.MethodSymbol;
import ide.nav.TypeSymbol;
import ide.nav.Usage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Servidor HTTP local de IdeFalso en 127.0.0.1 con seguridad de Host/Origin/token y API JSON.
 */
public final class IdeServer {

    private static final int MAX_BODY_BYTES = 5 * 1024 * 1024;
    private static final int MAX_ASK_BODY_BYTES = 2 * 1024 * 1024;

    private static final class PayloadTooLargeException extends RuntimeException {
        PayloadTooLargeException(String message) {
            super(message);
        }
    }

    private final AppConfig config;
    private final RepoStore repoStore;
    private final GitClient git;
    private final RepoFileService fileService;
    private final NavService navService;
    private final AgentSessionManager agentManager;
    private final TaskSessionManager taskManager;
    private final SystemStatusService statusService;
    private final HttpRequestSecurity security;
    private final AtomicBoolean shutdownDone = new AtomicBoolean(false);
    private volatile int port;
    private volatile HttpServer server;

    public IdeServer(AppConfig config) {
        this.config = config;
        this.repoStore = new RepoStore(config);
        this.git = new GitClient();
        this.fileService = new RepoFileService();
        this.navService = new NavService(config);
        this.agentManager = new AgentSessionManager(
                config,
                new HandoffStore(config),
                new ChatStore(config),
                git,
                new AgentRunner(config)
        );
        TaskRegistry registry = new TaskRegistry(config);
        this.statusService = new SystemStatusService(registry);
        this.taskManager = new TaskSessionManager(config, registry, new TaskRunner(config, registry), statusService);
        this.security = HttpRequestSecurity.generate();
    }

    public static List<String> registeredRoutes() {
        return List.of(
                "GET /",
                "GET /web/<archivo>",
                "GET /api/repos",
                "GET /api/files/tree",
                "GET /api/files/read",
                "PUT /api/files/write",
                "GET /api/files/search",
                "GET /api/nav/outline",
                "GET /api/nav/definition",
                "GET /api/nav/symbols",
                "GET /api/nav/usages",
                "POST /api/agent/ask",
                "GET /api/agent/runs/<runId>/output",
                "POST /api/agent/runs/<runId>/cancel",
                "GET /api/agent/context",
                "POST /api/agent/chat/new",
                "GET /api/handoff/pending",
                "POST /api/handoff/update",
                "POST /api/handoff/pending/apply",
                "POST /api/handoff/pending/discard",
                "GET /api/tasks",
                "POST /api/tasks/run",
                "GET /api/tasks/runs/<runId>/output",
                "POST /api/tasks/stop",
                "GET /api/guardian/status",
                "GET /api/guardian/port",
                "GET /api/status"
        );
    }

    public int runBlocking(boolean openBrowser, PrintStream out, PrintStream err)
            throws IOException, InterruptedException {
        config.ensureInitialized();

        InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        HttpServer http = HttpServer.create(new InetSocketAddress(loopback, 0), 64);
        this.port = http.getAddress().getPort();
        this.server = http;

        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.createContext("/", this::handleExchange);
        http.start();

        String url = "http://127.0.0.1:" + port + "/?token=" + security.token();
        out.println("IdeFalso escuchando en " + url);
        out.flush();

        if (openBrowser) {
            openInBrowser(url, err);
        }

        CountDownLatch stopLatch = new CountDownLatch(1);
        Thread hook = new Thread(() -> {
            shutdownResources(http);
            stopLatch.countDown();
        }, "idefalso-server-shutdown");
        try {
            Runtime.getRuntime().addShutdownHook(hook);
        } catch (IllegalStateException ignored) {
        }

        try {
            stopLatch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            shutdownResources(http);
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
            }
        }
        return 0;
    }

    private void shutdownResources(HttpServer http) {
        if (!shutdownDone.compareAndSet(false, true)) {
            return;
        }
        if (http != null) {
            try {
                http.stop(0);
            } catch (Exception ignored) {
            }
        }
        try {
            agentManager.shutdownAll();
        } catch (Exception ignored) {
        }
        try {
            taskManager.shutdownAll();
        } catch (Exception ignored) {
        }
    }

    private void handleExchange(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            Headers reqHeaders = exchange.getRequestHeaders();

            if (!security.isAllowedHost(reqHeaders, port)) {
                sendError(exchange, 403, "Host no permitido");
                return;
            }
            if (!security.isAllowedOrigin(method, reqHeaders, port)) {
                sendError(exchange, 403, "Origin no permitido");
                return;
            }

            Map<String, List<String>> query = parseQuery(exchange.getRequestURI().getRawQuery());
            String queryToken = firstParam(query, "token");
            HttpRequestSecurity.AuthOutcome auth = security.authenticate(queryToken, reqHeaders);
            if (auth == HttpRequestSecurity.AuthOutcome.UNAUTHORIZED) {
                sendError(exchange, 401, "No autorizado");
                return;
            }
            if (auth == HttpRequestSecurity.AuthOutcome.AUTHENTICATED_VIA_QUERY) {
                exchange.getResponseHeaders().add("Set-Cookie", security.buildSessionCookieHeader());
            }

            String path = exchange.getRequestURI().getPath();
            if ("GET".equalsIgnoreCase(method) && "/".equals(path)) {
                if (auth == HttpRequestSecurity.AuthOutcome.AUTHENTICATED_VIA_QUERY) {
                    String redirectTarget = buildCleanRedirectTarget(query);
                    exchange.getResponseHeaders().set("Location", redirectTarget);
                    sendBytes(exchange, 302, "text/plain; charset=utf-8", new byte[0]);
                    return;
                }
                WebAssetStore.Asset html = WebAssetStore.load("index.html")
                        .orElseThrow(() -> new NoSuchFileException("No se encontro index.html"));
                exchange.getResponseHeaders().set("Content-Security-Policy",
                        "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'");
                sendBytes(exchange, 200, html.contentType(), html.bytes());
                return;
            }
            if ("GET".equalsIgnoreCase(method) && path.startsWith("/web/")) {
                handleWebAsset(exchange, path.substring("/web/".length()));
                return;
            }

            if ("GET".equalsIgnoreCase(method) && "/api/repos".equals(path)) {
                handleRepos(exchange);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/files/tree".equals(path)) {
                handleFilesTree(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/files/read".equals(path)) {
                handleFilesRead(exchange, query);
                return;
            }
            if ("PUT".equalsIgnoreCase(method) && "/api/files/write".equals(path)) {
                handleFilesWrite(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/files/search".equals(path)) {
                handleFilesSearch(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/nav/outline".equals(path)) {
                handleNavOutline(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/nav/definition".equals(path)) {
                handleNavDefinition(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/nav/symbols".equals(path)) {
                handleNavSymbols(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/nav/usages".equals(path)) {
                handleNavUsages(exchange, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method) && "/api/agent/ask".equals(path)) {
                handleAgentAsk(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method)
                    && path.startsWith("/api/agent/runs/")
                    && path.endsWith("/output")) {
                String runId = extractRunId(path, "/api/agent/runs/", "/output");
                handleAgentOutput(exchange, runId, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method)
                    && path.startsWith("/api/agent/runs/")
                    && path.endsWith("/cancel")) {
                String runId = extractRunId(path, "/api/agent/runs/", "/cancel");
                handleAgentCancel(exchange, runId);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/agent/context".equals(path)) {
                handleAgentContext(exchange, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method) && "/api/agent/chat/new".equals(path)) {
                handleAgentChatNew(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/handoff/pending".equals(path)) {
                handleHandoffPending(exchange, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method) && "/api/handoff/update".equals(path)) {
                handleHandoffUpdate(exchange, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method) && "/api/handoff/pending/apply".equals(path)) {
                handleHandoffApply(exchange, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method) && "/api/handoff/pending/discard".equals(path)) {
                handleHandoffDiscard(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/tasks".equals(path)) {
                handleTasksList(exchange, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method) && "/api/tasks/run".equals(path)) {
                handleTasksRun(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method)
                    && path.startsWith("/api/tasks/runs/")
                    && path.endsWith("/output")) {
                String runId = extractRunId(path, "/api/tasks/runs/", "/output");
                handleTasksOutput(exchange, runId, query);
                return;
            }
            if ("POST".equalsIgnoreCase(method) && "/api/tasks/stop".equals(path)) {
                handleTasksStop(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/guardian/status".equals(path)) {
                handleGuardianStatus(exchange);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/guardian/port".equals(path)) {
                handleGuardianPort(exchange, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && "/api/status".equals(path)) {
                handleStatus(exchange);
                return;
            }

            sendError(exchange, 404, "Ruta no encontrada: " + method + " " + path);
        } catch (RepoPathGuard.PathSecurityException e) {
            sendError(exchange, 403, e.getMessage());
        } catch (AgentSessionManager.BusyException e) {
            sendError(exchange, 409, e.getMessage());
        } catch (RepoFileService.FileConflictException e) {
            String json = new JsonWriter()
                    .beginObject()
                    .field("error", e.getMessage())
                    .field("status", 409)
                    .field("actualMtime", e.actualMtime())
                    .endObject()
                    .toString();
            sendJson(exchange, 409, json);
        } catch (PayloadTooLargeException e) {
            exchange.getResponseHeaders().set("Connection", "close");
            sendError(exchange, 413, e.getMessage());
        } catch (RepoFileService.UnsupportedMediaException e) {
            sendError(exchange, 415, e.getMessage());
        } catch (NoSuchFileException | NoSuchElementException e) {
            sendError(exchange, 404, e.getMessage());
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (Exception e) {
            sendError(exchange, 500, e.getMessage() == null ? "Error interno" : e.getMessage());
        } finally {
            exchange.close();
        }
    }

    private void handleRepos(HttpExchange exchange) throws IOException {
        List<RepoConfig> repos = repoStore.listAll();
        JsonWriter jw = new JsonWriter().beginObject().name("repos").beginArray();
        for (RepoConfig repo : repos) {
            Path handoff = config.handoffFile(repo.id());
            long bytes = Files.isRegularFile(handoff) ? Files.size(handoff) : 0L;
            String updatedAt = Files.isRegularFile(handoff)
                    ? Files.getLastModifiedTime(handoff).toInstant().toString()
                    : Instant.EPOCH.toString();
            String branch = "";
            if (Files.isDirectory(repo.path())) {
                try {
                    branch = git.currentBranch(repo.path());
                } catch (Exception ignored) {
                    branch = "";
                }
            }
            int jdk = JavaLevelResolver.resolve(repo.path(), repo, config);
            String model = firstNonBlank(repo.model(), config.agentModel(), config.agentCommand());
            jw.beginObject()
                    .field("id", repo.id())
                    .field("path", repo.path().toString())
                    .field("javaHome", repo.javaHome())
                    .field("jdk", jdk)
                    .field("branch", branch)
                    .field("model", model)
                    .field("handoffBytes", bytes)
                    .field("handoffUpdatedAt", updatedAt)
                    .field("pendingHandoff", agentManager.hasPendingProposal(repo.id()))
                    .endObject();
        }
        jw.endArray().endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private void handleFilesTree(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String relDir = firstParam(query, "path");
        List<RepoFileService.TreeEntry> entries = fileService.listTree(repo.path(), relDir);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("path", relDir == null ? "" : relDir)
                .name("entries").beginArray();
        for (RepoFileService.TreeEntry entry : entries) {
            jw.beginObject()
                    .field("name", entry.name())
                    .field("path", entry.path())
                    .field("dir", entry.dir())
                    .field("size", entry.size())
                    .field("mtime", entry.mtime())
                    .endObject();
        }
        jw.endArray().endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private void handleFilesRead(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String relPath = firstParam(query, "path");
        RepoFileService.FileContent file = fileService.readFile(repo.path(), relPath);
        String json = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("path", file.path())
                .field("mtime", file.mtime())
                .field("size", file.size())
                .field("encoding", file.encoding())
                .field("eol", file.eol())
                .field("lines", file.lines())
                .field("content", file.content())
                .endObject()
                .toString();
        sendJson(exchange, 200, json);
    }

    private void handleFilesWrite(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String relPath = firstParam(query, "path");
        String expectedRaw = firstParam(query, "expectedMtime");
        Long expectedMtime = null;
        if (expectedRaw != null && !expectedRaw.isBlank()) {
            try {
                expectedMtime = Long.parseLong(expectedRaw.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("expectedMtime invalido: " + expectedRaw);
            }
        }
        String encoding = firstParam(query, "encoding");
        String eol = firstParam(query, "eol");
        boolean force = parseBooleanParam(firstParam(query, "force"), false);
        String content = readBodyText(exchange, MAX_BODY_BYTES);

        RepoFileService.WriteResult res = fileService.writeFile(
                repo.path(), relPath, content, expectedMtime, encoding, eol, force);
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("path", res.path())
                .field("mtime", res.mtime())
                .field("size", res.size())
                .field("encoding", res.encoding())
                .field("eol", res.eol())
                .endObject()
                .toString();
        sendJson(exchange, 200, json);
    }

    private void handleFilesSearch(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String q = firstParam(query, "q");
        String mode = firstParam(query, "mode");
        if (mode == null || mode.isBlank()) {
            mode = "name";
        }
        int limit = parseIntParam(firstParam(query, "limit"), 100, "limit");
        RepoFileService.SearchResult res = switch (mode) {
            case "name" -> fileService.searchByName(repo.path(), q, limit);
            case "text" -> fileService.searchByText(repo.path(), q, limit);
            default -> throw new IllegalArgumentException("mode invalido (use name o text): " + mode);
        };
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("mode", mode)
                .field("query", q)
                .field("truncated", res.truncated())
                .name("matches").beginArray();
        for (RepoFileService.SearchMatch m : res.matches()) {
            jw.beginObject()
                    .field("path", m.path())
                    .field("line", m.line())
                    .field("snippet", m.snippet())
                    .endObject();
        }
        jw.endArray().endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private void handleNavOutline(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String file = firstParam(query, "file");
        FileOutline outline = navService.outline(repo, file);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("file", NavService.normalizePath(outline.file()))
                .field("packageName", outline.packageName())
                .name("types").beginArray();
        for (TypeSymbol t : outline.types()) {
            writeTypeJson(jw, t);
        }
        jw.endArray().name("methods").beginArray();
        for (MethodSymbol m : outline.methods()) {
            writeMethodJson(jw, m);
        }
        jw.endArray().name("fields").beginArray();
        for (FieldSymbol f : outline.fields()) {
            jw.beginObject()
                    .field("name", f.name())
                    .field("ownerQualifiedName", f.ownerQualifiedName())
                    .field("type", f.type())
                    .name("annotations").stringArray(f.annotations())
                    .field("file", NavService.normalizePath(f.file()))
                    .field("line", f.line())
                    .endObject();
        }
        jw.endArray().endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private void handleNavDefinition(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String file = firstParam(query, "file");
        int line = parseIntParam(firstParam(query, "line"), -1, "line");
        int column = parseIntParam(firstParam(query, "column"), -1, "column");
        List<DefinitionCandidate> candidates = navService.definitionAt(repo, file, line, column);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("file", file == null ? "" : file)
                .field("line", line)
                .field("column", column)
                .name("candidates").beginArray();
        for (DefinitionCandidate c : candidates) {
            jw.beginObject()
                    .field("file", NavService.normalizePath(c.file()))
                    .field("line", c.line())
                    .field("qualifiedName", c.qualifiedName())
                    .field("kind", c.kind().name())
                    .field("signature", c.signature())
                    .endObject();
        }
        jw.endArray().endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private void handleNavSymbols(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String q = firstParam(query, "q");
        String kind = firstParam(query, "kind");
        int limit = parseIntParam(firstParam(query, "limit"), 100, "limit");
        NavService.SymbolsResult res = navService.searchSymbols(repo, q, kind, limit);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("query", q)
                .name("types").beginArray();
        for (TypeSymbol t : res.types()) {
            writeTypeJson(jw, t);
        }
        jw.endArray().name("methods").beginArray();
        for (MethodSymbol m : res.methods()) {
            writeMethodJson(jw, m);
        }
        jw.endArray().endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private void handleNavUsages(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String name = firstParam(query, "name");
        int limit = parseIntParam(firstParam(query, "limit"), 200, "limit");
        List<Usage> usages = navService.usages(repo, name, limit);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("name", name.trim())
                .name("usages").beginArray();
        for (Usage u : usages) {
            jw.beginObject()
                    .field("file", NavService.normalizePath(u.file()))
                    .field("line", u.line())
                    .field("column", u.column())
                    .field("snippet", u.snippet())
                    .endObject();
        }
        jw.endArray().endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private static void writeTypeJson(JsonWriter jw, TypeSymbol t) {
        jw.beginObject()
                .field("simpleName", t.simpleName())
                .field("qualifiedName", t.qualifiedName())
                .field("kind", t.kind().name())
                .field("packageName", t.packageName())
                .field("enclosingType", t.enclosingType())
                .name("annotations").stringArray(t.annotations())
                .field("file", NavService.normalizePath(t.file()))
                .field("line", t.line())
                .field("endLine", t.endLine())
                .endObject();
    }

    private static void writeMethodJson(JsonWriter jw, MethodSymbol m) {
        jw.beginObject()
                .field("name", m.name())
                .field("ownerQualifiedName", m.ownerQualifiedName())
                .field("signature", m.signature())
                .field("returnType", m.returnType())
                .name("parameters").stringArray(m.parameters())
                .name("annotations").stringArray(m.annotations())
                .field("file", NavService.normalizePath(m.file()))
                .field("startLine", m.startLine())
                .field("endLine", m.endLine())
                .endObject();
    }

    private void handleAgentAsk(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        boolean write = parseBooleanParam(firstParam(query, "write"), false);
        String model = firstParam(query, "model");
        String effort = firstParam(query, "effort");
        boolean noUpdate = parseBooleanParam(firstParam(query, "noUpdate"), false);
        String taskText = readBodyText(exchange, MAX_ASK_BODY_BYTES);

        AgentSessionManager.AskLaunch launched = agentManager.startAsk(
                repo, taskText, write, model, effort, noUpdate);
        String json = new JsonWriter()
                .beginObject()
                .field("runId", launched.runId())
                .field("repo", launched.repoId())
                .field("status", "running")
                .field("redactions", launched.redactions())
                .endObject()
                .toString();
        sendJson(exchange, 202, json);
    }

    private void handleAgentOutput(HttpExchange exchange, String runId, Map<String, List<String>> query)
            throws IOException {
        long offset = parseLongParam(firstParam(query, "offset"), 0L, "offset");
        int maxBytes = parseIntParam(firstParam(query, "maxBytes"), LogTailReader.DEFAULT_MAX_BYTES, "maxBytes");
        AgentSessionManager.OutputSnapshot snap = agentManager.readOutput(runId, offset, maxBytes);
        LogTailReader.Chunk c = snap.chunk();
        String json = new JsonWriter()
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
                .endObject()
                .toString();
        sendJson(exchange, 200, json);
    }

    private void handleAgentCancel(HttpExchange exchange, String runId) throws IOException {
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
        sendJson(exchange, 200, jw.toString());
    }

    private void handleAgentContext(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        AgentSessionManager.ContextSnapshot ctx = agentManager.readContext(repo);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", ctx.repoId())
                .field("model", ctx.model())
                .field("globalInstructions", ctx.globalInstructions())
                .field("globalUpdatedAt", ctx.globalUpdatedAt())
                .field("repoInstructions", ctx.repoInstructions())
                .field("repoInstructionsUpdatedAt", ctx.repoInstructionsUpdatedAt())
                .field("handoff", ctx.handoff())
                .field("handoffUpdatedAt", ctx.handoffUpdatedAt())
                .name("chat").beginArray();
        for (ChatStore.Turn t : ctx.chat()) {
            jw.beginObject()
                    .field("timestamp", t.timestamp())
                    .field("user", t.user())
                    .field("assistant", t.assistant())
                    .endObject();
        }
        jw.endArray()
                .field("pendingHandoff", ctx.pendingHandoff())
                .endObject();
        sendJson(exchange, 200, jw.toString());
    }

    private void handleWebAsset(HttpExchange exchange, String rawAsset) throws IOException {
        if (WebAssetStore.hasTraversal(rawAsset)) {
            sendError(exchange, 403, "Ruta no permitida");
            return;
        }
        WebAssetStore.Asset asset = WebAssetStore.load(rawAsset).orElse(null);
        if (asset == null) {
            sendError(exchange, 404, "Recurso no encontrado");
            return;
        }
        sendBytes(exchange, 200, asset.contentType(), asset.bytes());
    }

    private static String buildCleanRedirectTarget(Map<String, List<String>> query) {
        StringBuilder sb = new StringBuilder("/");
        boolean first = true;
        for (Map.Entry<String, List<String>> entry : query.entrySet()) {
            if ("token".equals(entry.getKey())) {
                continue;
            }
            for (String val : entry.getValue()) {
                sb.append(first ? '?' : '&');
                first = false;
                sb.append(java.net.URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                        .append('=')
                        .append(java.net.URLEncoder.encode(val, StandardCharsets.UTF_8));
            }
        }
        return sb.toString();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private void handleAgentChatNew(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        Path archived = agentManager.resetChat(repo.id());
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("archivedFile", archived == null ? "" : archived.getFileName().toString())
                .endObject()
                .toString();
        sendJson(exchange, 200, json);
    }

    private void handleHandoffPending(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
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
            sendJson(exchange, 200, json);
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
        sendJson(exchange, 200, json);
    }

    private void handleHandoffUpdate(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        AgentSessionManager.AskLaunch launched = agentManager.startHandoffUpdate(repo);
        String json = new JsonWriter()
                .beginObject()
                .field("runId", launched.runId())
                .field("repo", launched.repoId())
                .field("status", "running")
                .endObject()
                .toString();
        sendJson(exchange, 202, json);
    }

    private void handleHandoffApply(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        agentManager.applyPending(repo.id());
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("applied", true)
                .endObject()
                .toString();
        sendJson(exchange, 200, json);
    }

    private void handleHandoffDiscard(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        boolean discarded = agentManager.discardPending(repo.id());
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("repo", repo.id())
                .field("discarded", discarded)
                .endObject()
                .toString();
        sendJson(exchange, 200, json);
    }

    private void handleTasksList(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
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
        sendJson(exchange, 200, jw.toString());
    }

    private void handleTasksRun(HttpExchange exchange, Map<String, List<String>> query)
            throws IOException, InterruptedException {
        RepoConfig repo = requireRepo(query);
        String task = firstParam(query, "task");
        List<String> args = query.getOrDefault("arg", List.of());
        boolean noWait = parseBooleanParam(firstParam(query, "noWait"), false);
        boolean portAuto = parseBooleanParam(firstParam(query, "portAuto"), false);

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
        sendJson(exchange, 202, json);
    }

    private void handleTasksOutput(HttpExchange exchange, String runId, Map<String, List<String>> query)
            throws IOException {
        long offset = parseLongParam(firstParam(query, "offset"), 0L, "offset");
        int maxBytes = parseIntParam(firstParam(query, "maxBytes"), LogTailReader.DEFAULT_MAX_BYTES, "maxBytes");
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
        sendJson(exchange, 200, json);
    }

    private void handleTasksStop(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        String runId = firstParam(query, "runId");
        String repoId = firstParam(query, "repo");
        String task = firstParam(query, "task");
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
        sendJson(exchange, 200, jw.toString());
    }

    private void handleGuardianStatus(HttpExchange exchange) throws IOException {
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
        sendJson(exchange, 200, jw.toString());
    }

    private void handleGuardianPort(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        int portNum = parseIntParam(firstParam(query, "port"), -1, "port");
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
        sendJson(exchange, 200, json);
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

    private void handleStatus(HttpExchange exchange) throws IOException {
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
        sendJson(exchange, 200, json);
    }

    private RepoConfig requireRepo(Map<String, List<String>> query) throws IOException {
        String id = firstParam(query, "repo");
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Falta el parametro 'repo'");
        }
        return repoStore.load(id);
    }

    private static Map<String, List<String>> parseQuery(String rawQuery) {
        Map<String, List<String>> params = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String rawKey = eq >= 0 ? pair.substring(0, eq) : pair;
            String rawVal = eq >= 0 ? pair.substring(eq + 1) : "";
            String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
            String val = URLDecoder.decode(rawVal, StandardCharsets.UTF_8);
            params.computeIfAbsent(key, k -> new ArrayList<>()).add(val);
        }
        return params;
    }

    private static String firstParam(Map<String, List<String>> query, String key) {
        List<String> values = query.get(key);
        return (values == null || values.isEmpty()) ? null : values.get(0);
    }

    private static boolean parseBooleanParam(String raw, boolean fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return "true".equalsIgnoreCase(raw.trim()) || "1".equals(raw.trim());
    }

    private static int parseIntParam(String raw, int fallback, String name) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Parametro numerico invalido '" + name + "': " + raw);
        }
    }

    private static long parseLongParam(String raw, long fallback, String name) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Parametro numerico invalido '" + name + "': " + raw);
        }
    }

    private static String extractRunId(String path, String prefix, String suffix) {
        String id = path.substring(prefix.length(), path.length() - suffix.length());
        if (id.isBlank() || id.indexOf('/') >= 0) {
            throw new IllegalArgumentException("runId invalido");
        }
        return URLDecoder.decode(id, StandardCharsets.UTF_8);
    }

    private static String readBodyText(HttpExchange exchange, int maxBytes) throws IOException {
        String contentLengthHeader = exchange.getRequestHeaders().getFirst("Content-Length");
        if (contentLengthHeader != null && !contentLengthHeader.isBlank()) {
            try {
                long declared = Long.parseLong(contentLengthHeader.trim());
                if (declared > maxBytes) {
                    throw new PayloadTooLargeException(
                            "Cuerpo demasiado grande (max " + (maxBytes / (1024 * 1024)) + " MB)");
                }
            } catch (NumberFormatException ignored) {
            }
        }
        try (InputStream in = exchange.getRequestBody()) {
            byte[] data = in.readNBytes(maxBytes + 1);
            if (data.length > maxBytes) {
                throw new PayloadTooLargeException(
                        "Cuerpo demasiado grande (max " + (maxBytes / (1024 * 1024)) + " MB)");
            }
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    private static void sendError(HttpExchange exchange, int status, String message) throws IOException {
        String json = new JsonWriter()
                .beginObject()
                .field("error", message == null ? "Error" : message)
                .field("status", status)
                .endObject()
                .toString();
        sendJson(exchange, status, json);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        sendBytes(exchange, status, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] payload)
            throws IOException {
        Headers respHeaders = exchange.getResponseHeaders();
        respHeaders.set("Content-Type", contentType);
        respHeaders.set("X-Content-Type-Options", "nosniff");
        respHeaders.set("Cache-Control", "no-store");
        if (payload.length == 0) {
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        exchange.sendResponseHeaders(status, payload.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(payload);
        }
    }

    private static void openInBrowser(String url, PrintStream err) {
        try {
            List<String> cmd;
            String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
            if (CommandLine.isWindows()) {
                cmd = List.of("rundll32", "url.dll,FileProtocolHandler", url);
            } else if (os.contains("mac")) {
                cmd = List.of("open", url);
            } else {
                cmd = List.of("xdg-open", url);
            }
            Process proc = new ProcessBuilder(cmd)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            proc.waitFor(2, TimeUnit.SECONDS);
        } catch (Exception e) {
            err.println("AVISO: No se pudo abrir el navegador automaticamente: " + e.getMessage());
        }
    }
}
