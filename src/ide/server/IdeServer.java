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
import ide.RepoConfig;
import ide.RepoStore;
import ide.TaskRegistry;
import ide.TaskRunner;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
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
 * Servidor HTTP local de IdeFalso en 127.0.0.1 con seguridad de Host/Origin/token y tabla declarativa de rutas.
 */
public final class IdeServer {

    static final int MAX_BODY_BYTES = 5 * 1024 * 1024;
    static final int MAX_SONAR_BODY_BYTES = 15 * 1024 * 1024;
    static final int MAX_ASK_BODY_BYTES = 2 * 1024 * 1024;
    private static final int MAX_QUERY_LENGTH = 16 * 1024;
    private static final int MAX_QUERY_PARAMS = 64;
    private static final String CSP_POLICY =
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                    + "img-src 'self' data:; connect-src 'self'; object-src 'none'; "
                    + "frame-ancestors 'none'; base-uri 'none'; form-action 'none'";

    private static final class PayloadTooLargeException extends RuntimeException {
        PayloadTooLargeException(String message) {
            super(message);
        }
    }

    @FunctionalInterface
    private interface RouteHandler {
        void handle(HttpExchange exchange, Map<String, List<String>> query, String pathParam) throws Exception;
    }

    private record Route(
            String method,
            String docPath,
            String exactPath,
            String prefix,
            String suffix,
            RouteHandler handler) {

        static Route exact(String method, String path, RouteHandler handler) {
            return new Route(method, path, path, null, null, handler);
        }

        static Route withRunId(String method, String docPath, String prefix, String suffix, RouteHandler handler) {
            return new Route(method, docPath, null, prefix, suffix, handler);
        }

        boolean matches(String reqMethod, String reqPath) {
            if (!method.equalsIgnoreCase(reqMethod)) {
                return false;
            }
            if (exactPath != null) {
                return exactPath.equals(reqPath);
            }
            return reqPath.startsWith(prefix) && reqPath.endsWith(suffix);
        }

        String extractParam(String reqPath) {
            return exactPath != null ? "" : extractRunId(reqPath, prefix, suffix);
        }
    }

    private final AppConfig config;
    private final AgentSessionManager agentManager;
    private final TaskSessionManager taskManager;
    private final RevisionManager revisionManager;
    private final HttpRequestSecurity security;
    private final List<Route> apiRoutes;
    private final AtomicBoolean shutdownDone = new AtomicBoolean(false);
    private volatile int port;
    private volatile HttpServer server;

    public IdeServer(AppConfig config) {
        this.config = config;
        RepoStore repoStore = new RepoStore(config);
        GitClient git = new GitClient();
        RepoFileService fileService = new RepoFileService();
        NavService navService = new NavService(config);
        GitWorkspaceService gitWorkspaceService = new GitWorkspaceService(config, git);
        this.agentManager = new AgentSessionManager(
                config,
                new HandoffStore(config),
                new ChatStore(config),
                git,
                new AgentRunner(config),
                gitWorkspaceService
        );
        TaskRegistry registry = new TaskRegistry(config);
        SystemStatusService statusService = new SystemStatusService(registry);
        this.taskManager = new TaskSessionManager(config, registry, new TaskRunner(config, registry), statusService);
        this.security = HttpRequestSecurity.generate();

        WorkspaceEndpoints workspace = new WorkspaceEndpoints(
                config, repoStore, git, fileService, navService, agentManager, gitWorkspaceService, statusService);
        ExecutionEndpoints execution = new ExecutionEndpoints(
                repoStore, agentManager, taskManager, statusService);
        this.revisionManager = new RevisionManager(config);
        RevisionEndpoints revision = new RevisionEndpoints(repoStore, revisionManager);

        this.apiRoutes = buildApiRoutes(workspace, execution, revision);
    }

    private static List<Route> buildApiRoutes(WorkspaceEndpoints ws, ExecutionEndpoints ex, RevisionEndpoints rv) {
        return List.of(
                Route.exact("GET", "/api/repos", (e, q, _) -> ws.handleRepos(e)),
                Route.exact("GET", "/api/skills", (e, q, _) -> ws.handleSkills(e)),
                Route.exact("GET", "/api/files/tree", (e, q, _) -> ws.handleFilesTree(e, q)),
                Route.exact("GET", "/api/files/read", (e, q, _) -> ws.handleFilesRead(e, q)),
                Route.exact("PUT", "/api/files/write", (e, q, _) -> ws.handleFilesWrite(e, q)),
                Route.exact("DELETE", "/api/files/delete", (e, q, _) -> ws.handleFilesDelete(e, q)),
                Route.exact("GET", "/api/files/search", (e, q, _) -> ws.handleFilesSearch(e, q)),
                Route.exact("GET", "/api/nav/outline", (e, q, _) -> ws.handleNavOutline(e, q)),
                Route.exact("GET", "/api/nav/definition", (e, q, _) -> ws.handleNavDefinition(e, q)),
                Route.exact("GET", "/api/nav/symbols", (e, q, _) -> ws.handleNavSymbols(e, q)),
                Route.exact("GET", "/api/nav/usages", (e, q, _) -> ws.handleNavUsages(e, q)),
                Route.exact("GET", "/api/nav/mapa", (e, q, _) -> ws.handleNavMapa(e, q)),
                Route.exact("GET", "/api/git/status", (e, q, _) -> ws.handleGitStatus(e, q)),
                Route.exact("GET", "/api/git/diff", (e, q, _) -> ws.handleGitDiff(e, q)),
                Route.exact("POST", "/api/git/snapshot", (e, q, _) -> ws.handleGitSnapshot(e, q)),
                Route.exact("POST", "/api/git/accept", (e, q, _) -> ws.handleGitAccept(e, q)),
                Route.exact("POST", "/api/git/discard", (e, q, _) -> ws.handleGitDiscard(e, q)),
                Route.exact("GET", "/api/git/veredicto", (e, q, _) -> ws.handleGitVeredicto(e, q)),
                Route.exact("POST", "/api/git/verificar", (e, q, _) -> ws.handleGitVerificar(e, q)),
                Route.exact("GET", "/api/pr/prepush", (e, q, _) -> ws.handlePrPrepush(e, q)),
                Route.exact("GET", "/api/pr/checks", (e, q, _) -> ws.handlePrChecks(e, q)),
                Route.exact("GET", "/api/pr/envio", (e, q, _) -> ws.handlePrEnvio(e, q)),
                Route.exact("POST", "/api/pr/commit", (e, q, _) -> ws.handlePrCommit(e, q)),
                Route.exact("POST", "/api/pr/push", (e, q, _) -> ws.handlePrPush(e, q)),
                Route.exact("POST", "/api/pr/crear", (e, q, _) -> ws.handlePrCrear(e, q)),
                Route.exact("POST", "/api/pr/revision/lanzar", (e, q, _) -> rv.handleLanzar(e, q)),
                Route.exact("GET", "/api/pr/revision", (e, q, _) -> rv.handleGet(e, q)),
                Route.exact("POST", "/api/pr/revision/parar", (e, q, _) -> rv.handleParar(e, q)),
                Route.exact("POST", "/api/sonar/cargar", (e, q, _) -> ws.handleSonarCargar(e, q)),
                Route.exact("GET", "/api/sonar", (e, q, _) -> ws.handleSonarGet(e, q)),
                Route.exact("POST", "/api/agent/ask", (e, q, _) -> ex.handleAgentAsk(e, q)),
                Route.withRunId("GET", "/api/agent/runs/<runId>/output", "/api/agent/runs/", "/output",
                        (e, q, id) -> ex.handleAgentOutput(e, id, q)),
                Route.withRunId("POST", "/api/agent/runs/<runId>/cancel", "/api/agent/runs/", "/cancel",
                        (e, q, id) -> ex.handleAgentCancel(e, id)),
                Route.exact("GET", "/api/agent/escritura", (e, q, _) -> ex.handleAgentEscritura(e, q)),
                Route.exact("GET", "/api/agent/ultimo", (e, q, _) -> ex.handleAgentUltimo(e, q)),
                Route.exact("DELETE", "/api/agent/ultimo", (e, q, _) -> ex.handleAgentUltimoOlvidar(e, q)),
                Route.exact("GET", "/api/agent/context", (e, q, _) -> ex.handleAgentContext(e, q)),
                Route.exact("PUT", "/api/agent/doc", (e, q, _) -> ex.handleAgentDocSave(e, q)),
                Route.exact("POST", "/api/agent/chat/new", (e, q, _) -> ex.handleAgentChatNew(e, q)),
                Route.exact("GET", "/api/handoff/pending", (e, q, _) -> ex.handleHandoffPending(e, q)),
                Route.exact("POST", "/api/handoff/update", (e, q, _) -> ex.handleHandoffUpdate(e, q)),
                Route.exact("POST", "/api/handoff/pending/apply", (e, q, _) -> ex.handleHandoffApply(e, q)),
                Route.exact("POST", "/api/handoff/pending/discard", (e, q, _) -> ex.handleHandoffDiscard(e, q)),
                Route.exact("GET", "/api/tasks", (e, q, _) -> ex.handleTasksList(e, q)),
                Route.exact("POST", "/api/tasks/run", (e, q, _) -> ex.handleTasksRun(e, q)),
                Route.withRunId("GET", "/api/tasks/runs/<runId>/output", "/api/tasks/runs/", "/output",
                        (e, q, id) -> ex.handleTasksOutput(e, id, q)),
                Route.exact("POST", "/api/tasks/stop", (e, q, _) -> ex.handleTasksStop(e, q)),
                Route.exact("GET", "/api/guardian/status", (e, q, _) -> ex.handleGuardianStatus(e)),
                Route.exact("GET", "/api/guardian/port", (e, q, _) -> ex.handleGuardianPort(e, q)),
                Route.exact("GET", "/api/status", (e, q, _) -> ex.handleStatus(e))
        );
    }

    public static List<String> registeredRoutes() {
        List<String> out = new ArrayList<>();
        out.add("GET /");
        out.add("GET /web/<archivo>");
        for (Route r : buildApiRoutes(null, null, null)) {
            out.add(r.method() + " " + r.docPath());
        }
        return List.copyOf(out);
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
        try {
            revisionManager.shutdownAll();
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
                handleIndex(exchange, auth, query);
                return;
            }
            if ("GET".equalsIgnoreCase(method) && path.startsWith("/web/")) {
                handleWebAsset(exchange, path.substring("/web/".length()));
                return;
            }

            for (Route route : apiRoutes) {
                if (route.matches(method, path)) {
                    route.handler().handle(exchange, query, route.extractParam(path));
                    return;
                }
            }

            sendError(exchange, 404, "Ruta no encontrada: " + method + " " + path);
        } catch (RepoPathGuard.PathSecurityException e) {
            sendErrorIfOpen(exchange, 403, e.getMessage());
        } catch (AgentSessionManager.BusyException | ide.EscrituraLock.BusyException | ide.FotoStore.FotoException e) {
            sendErrorIfOpen(exchange, 409, e.getMessage());
        } catch (RepoFileService.FileConflictException e) {
            if (exchange.getResponseCode() == -1) {
                String json = new JsonWriter()
                        .beginObject()
                        .field("error", e.getMessage())
                        .field("status", 409)
                        .field("actualMtime", e.actualMtime())
                        .endObject()
                        .toString();
                sendJson(exchange, 409, json);
            }
        } catch (PayloadTooLargeException e) {
            if (exchange.getResponseCode() == -1) {
                exchange.getResponseHeaders().set("Connection", "close");
                sendError(exchange, 413, e.getMessage());
            }
        } catch (RepoFileService.UnsupportedMediaException e) {
            sendErrorIfOpen(exchange, 415, e.getMessage());
        } catch (NoSuchFileException | NoSuchElementException e) {
            sendErrorIfOpen(exchange, 404, e.getMessage());
        } catch (IllegalArgumentException e) {
            sendErrorIfOpen(exchange, 400, e.getMessage());
        } catch (Exception e) {
            sendErrorIfOpen(exchange, 500, e.getMessage() == null ? "Error interno" : e.getMessage());
        } finally {
            exchange.close();
        }
    }

    private void handleIndex(
            HttpExchange exchange,
            HttpRequestSecurity.AuthOutcome auth,
            Map<String, List<String>> query) throws IOException {
        if (auth == HttpRequestSecurity.AuthOutcome.AUTHENTICATED_VIA_QUERY) {
            String redirectTarget = buildCleanRedirectTarget(query);
            exchange.getResponseHeaders().set("Location", redirectTarget);
            sendBytes(exchange, 302, "text/plain; charset=utf-8", new byte[0]);
            return;
        }
        WebAssetStore.Asset html = WebAssetStore.load("index.html")
                .orElseThrow(() -> new NoSuchFileException("No se encontro index.html"));
        exchange.getResponseHeaders().set("Content-Security-Policy", CSP_POLICY);
        sendBytes(exchange, 200, html.contentType(), html.bytes());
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

    static RepoConfig requireRepo(RepoStore repoStore, Map<String, List<String>> query) throws IOException {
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
        if (rawQuery.length() > MAX_QUERY_LENGTH) {
            throw new IllegalArgumentException("Query demasiado larga");
        }
        int count = 0;
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            if (++count > MAX_QUERY_PARAMS) {
                throw new IllegalArgumentException("Demasiados parametros en query");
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

    static String firstParam(Map<String, List<String>> query, String key) {
        List<String> values = query.get(key);
        return (values == null || values.isEmpty()) ? null : values.get(0);
    }

    static boolean parseBooleanParam(String raw, boolean fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return "true".equalsIgnoreCase(raw.trim()) || "1".equals(raw.trim());
    }

    static int parseIntParam(String raw, int fallback, String name) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Parametro numerico invalido '" + name + "': " + raw);
        }
    }

    static long parseLongParam(String raw, long fallback, String name) {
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
        String rawId = path.substring(prefix.length(), path.length() - suffix.length());
        String decoded = URLDecoder.decode(rawId, StandardCharsets.UTF_8);
        if (decoded.isBlank() || decoded.indexOf('/') >= 0 || decoded.indexOf('\\') >= 0 || decoded.contains("..")) {
            throw new IllegalArgumentException("runId invalido");
        }
        return decoded;
    }

    static String readBodyText(HttpExchange exchange, int maxBytes) throws IOException {
        return new String(readBodyBytes(exchange, maxBytes), StandardCharsets.UTF_8);
    }

    static byte[] readBodyBytes(HttpExchange exchange, int maxBytes) throws IOException {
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
            return data;
        }
    }

    private static void sendErrorIfOpen(HttpExchange exchange, int status, String message) throws IOException {
        if (exchange.getResponseCode() == -1) {
            sendError(exchange, status, message);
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

    static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        sendBytes(exchange, status, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    /** Cuerpo JSON que se escribe por trozos, para respuestas que no caben enteras en la memoria de la ventana. */
    interface JsonBody {
        void writeTo(Writer out) throws IOException;
    }

    static void sendJsonStream(HttpExchange exchange, int status, JsonBody body) throws IOException {
        setResponseHeaders(exchange.getResponseHeaders(), "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, 0);
        try (Writer out = new BufferedWriter(new OutputStreamWriter(exchange.getResponseBody(), StandardCharsets.UTF_8))) {
            body.writeTo(out);
        }
    }

    private static void setResponseHeaders(Headers respHeaders, String contentType) {
        respHeaders.set("Content-Type", contentType);
        respHeaders.set("X-Content-Type-Options", "nosniff");
        respHeaders.set("X-Frame-Options", "DENY");
        respHeaders.set("Referrer-Policy", "no-referrer");
        respHeaders.set("Cache-Control", "no-store");
    }

    private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] payload)
            throws IOException {
        setResponseHeaders(exchange.getResponseHeaders(), contentType);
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
