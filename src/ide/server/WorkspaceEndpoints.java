package ide.server;

import com.sun.net.httpserver.HttpExchange;
import ide.AgentWorkflow;
import ide.AppConfig;
import ide.FotoStore;
import ide.GitClient;
import ide.RepoConfig;
import ide.RepoStore;
import ide.SkillCatalog;
import ide.SurefireReportReader;
import ide.TaskRegistry;
import ide.TaskRunner;
import ide.VeredictoService;
import ide.mapa.MapaQueryService;
import ide.nav.DefinitionCandidate;
import ide.nav.FieldSymbol;
import ide.nav.FileOutline;
import ide.nav.JavaLevelResolver;
import ide.nav.MethodSymbol;
import ide.nav.TypeSymbol;
import ide.nav.Usage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Handlers HTTP para repositorios, ficheros, navegacion AST y catalogo de skills.
 */
final class WorkspaceEndpoints {

    private final AppConfig config;
    private final RepoStore repoStore;
    private final GitClient git;
    private final RepoFileService fileService;
    private final NavService navService;
    private final AgentSessionManager agentManager;
    private final GitWorkspaceService gitWorkspace;
    private final SystemStatusService statusService;

    WorkspaceEndpoints(
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            RepoFileService fileService,
            NavService navService,
            AgentSessionManager agentManager,
            GitWorkspaceService gitWorkspace,
            SystemStatusService statusService) {
        this.config = config;
        this.repoStore = repoStore;
        this.git = git;
        this.fileService = fileService;
        this.navService = navService;
        this.agentManager = agentManager;
        this.gitWorkspace = gitWorkspace;
        this.statusService = statusService;
    }

    void handleRepos(HttpExchange exchange) throws IOException {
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
            int jdk = JavaLevelResolver.resolve(repo.path(), repo.javaHome(), config.jdks());
            String model = AgentWorkflow.firstNonBlank(repo.model(), config.agentModel(), config.agentCommand());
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
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleSkills(HttpExchange exchange) throws IOException {
        List<SkillCatalog.SkillInfo> skills = agentManager.listSkills();
        JsonWriter jw = new JsonWriter().beginObject().name("skills").beginArray();
        for (SkillCatalog.SkillInfo s : skills) {
            jw.beginObject()
                    .field("id", s.id())
                    .field("title", s.title())
                    .field("sha12", s.sha12())
                    .field("source", s.source())
                    .endObject();
        }
        jw.endArray().endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleFilesTree(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String relDir = IdeServer.firstParam(query, "path");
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
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleFilesRead(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String relPath = IdeServer.firstParam(query, "path");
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
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleFilesWrite(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String relPath = IdeServer.firstParam(query, "path");
        String expectedRaw = IdeServer.firstParam(query, "expectedMtime");
        Long expectedMtime = null;
        if (expectedRaw != null && !expectedRaw.isBlank()) {
            try {
                expectedMtime = Long.parseLong(expectedRaw.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("expectedMtime invalido: " + expectedRaw);
            }
        }
        String encoding = IdeServer.firstParam(query, "encoding");
        String eol = IdeServer.firstParam(query, "eol");
        boolean force = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "force"), false);
        String content = IdeServer.readBodyText(exchange, IdeServer.MAX_BODY_BYTES);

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
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleFilesSearch(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String q = IdeServer.firstParam(query, "q");
        String mode = IdeServer.firstParam(query, "mode");
        if (mode == null || mode.isBlank()) {
            mode = "name";
        }
        int limit = IdeServer.parseIntParam(IdeServer.firstParam(query, "limit"), 100, "limit");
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
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleNavOutline(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String file = IdeServer.firstParam(query, "file");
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
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleNavDefinition(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String file = IdeServer.firstParam(query, "file");
        int line = IdeServer.parseIntParam(IdeServer.firstParam(query, "line"), -1, "line");
        int column = IdeServer.parseIntParam(IdeServer.firstParam(query, "column"), -1, "column");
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
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleNavSymbols(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String q = IdeServer.firstParam(query, "q");
        String kind = IdeServer.firstParam(query, "kind");
        int limit = IdeServer.parseIntParam(IdeServer.firstParam(query, "limit"), 100, "limit");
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
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleNavUsages(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String name = IdeServer.firstParam(query, "name");
        int limit = IdeServer.parseIntParam(IdeServer.firstParam(query, "limit"), 200, "limit");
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
        IdeServer.sendJson(exchange, 200, jw.toString());
    }


    void handleFilesDelete(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String relPath = IdeServer.firstParam(query, "path");
        boolean deleted = fileService.deleteFile(repo.path(), relPath);
        String json = new JsonWriter()
                .beginObject()
                .field("ok", true)
                .field("deleted", deleted)
                .field("path", relPath == null ? "" : relPath.replace('\\', '/'))
                .endObject()
                .toString();
        IdeServer.sendJson(exchange, 200, json);
    }

    void handleNavMapa(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String from = IdeServer.firstParam(query, "from");
        String to = IdeServer.firstParam(query, "to");
        if (from != null && !from.isBlank() && to != null && !to.isBlank()) {
            MapaQueryService.PathResult pathRes = navService.mapaPath(repo, from, to);
            JsonWriter jw = new JsonWriter()
                    .beginObject()
                    .field("repo", repo.id())
                    .field("mode", "path")
                    .field("found", pathRes.found())
                    .field("from", pathRes.fromSpec())
                    .field("to", pathRes.toSpec())
                    .name("steps").beginArray();
            for (MapaQueryService.MethodRef ref : pathRes.steps()) {
                writeMapaMethodJson(jw, ref);
            }
            jw.endArray().endObject();
            IdeServer.sendJson(exchange, 200, jw.toString());
            return;
        }
        String spec = IdeServer.firstParam(query, "spec");
        String file = IdeServer.firstParam(query, "file");
        int line = IdeServer.parseIntParam(IdeServer.firstParam(query, "line"), 0, "line");
        MapaQueryService.NeighborhoodResult n = navService.mapaNeighborhood(repo, spec, file, line);
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repo.id())
                .field("mode", "neighborhood")
                .field("found", n.found())
                .field("spec", n.spec())
                .name("seeds").beginArray();
        for (MapaQueryService.MethodRef ref : n.seeds()) {
            writeMapaMethodJson(jw, ref);
        }
        jw.endArray().name("callers").beginArray();
        for (MapaQueryService.MethodRef ref : n.callers()) {
            writeMapaMethodJson(jw, ref);
        }
        jw.endArray().name("callees").beginArray();
        for (MapaQueryService.MethodRef ref : n.callees()) {
            writeMapaMethodJson(jw, ref);
        }
        jw.endArray().name("impactCallers").beginArray();
        for (MapaQueryService.MethodRef ref : n.impactCallers()) {
            writeMapaMethodJson(jw, ref);
        }
        jw.endArray().name("tests").beginArray();
        for (MapaQueryService.TestRef t : n.tests()) {
            jw.beginObject()
                    .field("name", t.name())
                    .field("qualifiedName", t.qualifiedName())
                    .field("path", t.path())
                    .field("line", t.line())
                    .field("certain", t.certain())
                    .endObject();
        }
        jw.endArray().endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleGitStatus(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        try {
            GitWorkspaceService.GitStatusResult status = gitWorkspace.status(repo);
            JsonWriter jw = new JsonWriter()
                    .beginObject()
                    .field("repo", repo.id())
                    .field("gitRepo", status.gitRepo())
                    .field("branch", status.branch())
                    .field("headSha", status.headSha())
                    .name("snapshot");
            writeSnapshotJson(jw, status.snapshot());
            jw.name("files").beginArray();
            for (GitWorkspaceService.GitFileStatus f : status.files()) {
                jw.beginObject()
                        .field("path", f.path())
                        .field("code", f.code())
                        .field("xy", f.xy())
                        .field("inSnapshotDelta", f.inSnapshotDelta())
                        .field("origPath", f.origPath())
                        .endObject();
            }
            jw.endArray().endObject();
            IdeServer.sendJson(exchange, 200, jw.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Operacion Git interrumpida", e);
        }
    }

    void handleGitDiff(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String path = IdeServer.firstParam(query, "path");
        String mode = IdeServer.firstParam(query, "mode");
        try {
            GitWorkspaceService.GitDiffResult diff = gitWorkspace.diff(repo, path, mode);
            String json = new JsonWriter()
                    .beginObject()
                    .field("repo", repo.id())
                    .field("gitRepo", diff.gitRepo())
                    .field("path", diff.path())
                    .field("mode", diff.mode())
                    .field("hasSnapshot", diff.hasSnapshot())
                    .field("diff", diff.diff())
                    .endObject()
                    .toString();
            IdeServer.sendJson(exchange, 200, json);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Operacion Git interrumpida", e);
        }
    }

    void handleGitSnapshot(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        GitWorkspaceService.SnapshotSummary summary = gitWorkspace.captureSnapshot(repo, "");
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("ok", summary.hasSnapshot())
                .field("repo", repo.id())
                .name("snapshot");
        writeSnapshotJson(jw, summary);
        jw.endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    void handleGitAccept(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String path = IdeServer.firstParam(query, "path");
        try {
            GitWorkspaceService.GitActionResult res = gitWorkspace.accept(repo, path);
            writeGitActionJson(exchange, repo.id(), res);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Operacion Git interrumpida", e);
        }
    }

    void handleGitDiscard(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        String path = IdeServer.firstParam(query, "path");
        try {
            GitWorkspaceService.GitActionResult res = gitWorkspace.discard(repo, path);
            if (path == null || path.isBlank()) {
                // Descartar todo deja los ficheros como estaban: el resultado de la tarea ya no describe nada
                agentManager.olvidarUltimo(repo.id());
            }
            writeGitActionJson(exchange, repo.id(), res);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Operacion Git interrumpida", e);
        }
    }

    void handleGitVeredicto(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        try {
            VeredictoService vs = new VeredictoService(config, new FotoStore(config),
                    new TaskRunner(config, new TaskRegistry(config)));
            VeredictoService.ParteASummary sum = vs.summarize(repo);
            IdeServer.sendJson(exchange, 200, parteAJson(repo.id(), sum));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Operacion Git interrumpida", e);
        }
    }

    void handleGitVerificar(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireRepo(query);
        boolean noWait = IdeServer.parseBooleanParam(IdeServer.firstParam(query, "noWait"), false);
        statusService.invalidateProcessCache();
        try {
            VeredictoService vs = new VeredictoService(config, new FotoStore(config),
                    new TaskRunner(config, new TaskRegistry(config)));
            var nullReader = new java.io.BufferedReader(new java.io.StringReader(""));
            var nullOut = new java.io.PrintStream(java.io.OutputStream.nullOutputStream(), false, java.nio.charset.StandardCharsets.UTF_8);
            TaskRunner.RunHooks hooks = new TaskRunner.RunHooks(
                    h -> statusService.invalidateProcessCache(),
                    ext -> statusService.invalidateProcessCache(),
                    statusService::invalidateProcessCache,
                    (pid, port) -> statusService.invalidateProcessCache());
            VeredictoService.VeredictoRecord rec = vs.verify(repo, noWait, nullReader, nullOut, nullOut, hooks);
            IdeServer.sendJson(exchange, 200, veredictoJson(repo.id(), rec));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Verificacion interrumpida", e);
        } finally {
            statusService.invalidateProcessCache();
        }
    }

    private RepoConfig requireExistingRepo(Map<String, List<String>> query) throws IOException {
        return requireExistingRepo(repoStore, query);
    }

    static RepoConfig requireExistingRepo(RepoStore repoStore, Map<String, List<String>> query) throws IOException {
        String repoId = IdeServer.firstParam(query, "repo");
        if (repoId == null || repoId.isBlank()) {
            throw new IllegalArgumentException("Falta el parámetro 'repo'");
        }
        if (!repoStore.exists(repoId)) {
            throw new java.util.NoSuchElementException("Repositorio no registrado: '" + repoId + "'");
        }
        return repoStore.load(repoId);
    }

    void handlePrPrepush(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        String titulo = IdeServer.firstParam(query, "titulo");
        try {
            ide.pr.PrepushReport report = new ide.pr.PrepushService(config, git).evaluate(repo, titulo);
            IdeServer.sendJson(exchange, 200, ide.pr.PrepushJson.toJson(report));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Comprobación prepush interrumpida", e);
        }
    }

    void handlePrChecks(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        try {
            ide.pr.PrChecksReport report = new ide.pr.PrChecksService(config, git, new ide.pr.GhClient(config))
                    .inspect(repo);
            IdeServer.sendJson(exchange, 200, ide.pr.PrChecksJson.toJson(report));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Consulta de checks PR interrumpida", e);
        }
    }

    void handlePrEnvio(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        try {
            ide.pr.PrDeliveryService svc = new ide.pr.PrDeliveryService(config, git, new ide.pr.GhClient(config));
            IdeServer.sendJson(exchange, 200, ide.pr.PrDeliveryJson.previewToJson(svc.preview(repo)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Previsualización de envío interrumpida", e);
        }
    }

    void handlePrCommit(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        String body = IdeServer.readBodyText(exchange, IdeServer.MAX_BODY_BYTES);
        Map<String, Object> obj = body.isBlank() ? Map.of() : ide.pr.SimpleJson.parseObject(body);
        String msg = ide.pr.SimpleJson.str(obj, "message");
        List<String> files = ide.pr.SimpleJson.strList(obj, "files");
        try {
            ide.pr.PrDeliveryService svc = new ide.pr.PrDeliveryService(config, git, new ide.pr.GhClient(config));
            IdeServer.sendJson(exchange, 200, ide.pr.PrDeliveryJson.actionToJson(svc.commit(repo, msg, files)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Commit interrumpido", e);
        }
    }

    void handlePrPush(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        String body = IdeServer.readBodyText(exchange, IdeServer.MAX_BODY_BYTES);
        Map<String, Object> obj = body.isBlank() ? Map.of() : ide.pr.SimpleJson.parseObject(body);
        String visto = ide.pr.SimpleJson.str(obj, "visto");
        String remoto = ide.pr.SimpleJson.str(obj, "remoto");
        boolean confirmarMal = ide.pr.SimpleJson.bool(obj, "confirmarMal");
        try {
            ide.pr.PrDeliveryService svc = new ide.pr.PrDeliveryService(config, git, new ide.pr.GhClient(config));
            IdeServer.sendJson(exchange, 200,
                    ide.pr.PrDeliveryJson.actionToJson(svc.push(repo, visto, remoto, confirmarMal)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Push interrumpido", e);
        }
    }

    void handlePrCrear(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        String body = IdeServer.readBodyText(exchange, IdeServer.MAX_BODY_BYTES);
        Map<String, Object> obj = body.isBlank() ? Map.of() : ide.pr.SimpleJson.parseObject(body);
        String visto = ide.pr.SimpleJson.str(obj, "visto");
        String titulo = ide.pr.SimpleJson.str(obj, "titulo");
        String cuerpo = ide.pr.SimpleJson.str(obj, "cuerpo");
        try {
            ide.pr.PrDeliveryService svc = new ide.pr.PrDeliveryService(config, git, new ide.pr.GhClient(config));
            IdeServer.sendJson(exchange, 200,
                    ide.pr.PrDeliveryJson.actionToJson(svc.createDraftPr(repo, visto, titulo, null, cuerpo)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Creación de PR interrumpida", e);
        }
    }

    void handleSonarCargar(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        byte[] bytes = IdeServer.readBodyBytes(exchange, IdeServer.MAX_SONAR_BODY_BYTES);
        if (bytes.length == 0) {
            throw new IllegalArgumentException("Cuerpo vacío: adjunta el fichero .xlsx");
        }
        String rawName = IdeServer.firstParam(query, "filename");
        if (rawName == null || rawName.isBlank()) {
            rawName = IdeServer.firstParam(query, "file");
        }
        if (rawName == null || rawName.isBlank()) {
            rawName = exchange.getRequestHeaders().getFirst("X-Filename");
        }
        String displayName = ide.pr.SonarService.sanitizeDisplayName(rawName);
        try {
            ide.pr.SonarService svc = new ide.pr.SonarService(config);
            ide.pr.SonarReport report = svc.uploadAndAnalyze(repo, bytes, displayName);
            IdeServer.sendJsonStream(exchange, 200, out -> ide.pr.SonarJson.write(report, out));
        } catch (ide.pr.XlsxReader.InvalidXlsxException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Carga de Sonar interrumpida", e);
        }
    }

    void handleSonarGet(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = requireExistingRepo(query);
        try {
            ide.pr.SonarService.OptionalReport opt = new ide.pr.SonarService(config).loadLatestIfPresent(repo);
            if (!opt.loaded()) {
                IdeServer.sendJson(exchange, 200,
                        new JsonWriter().beginObject().field("repo", repo.id()).field("loaded", false).endObject().toString());
                return;
            }
            IdeServer.sendJsonStream(exchange, 200, out -> ide.pr.SonarJson.write(opt.report(), out));
        } catch (ide.pr.XlsxReader.InvalidXlsxException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Lectura de Sonar interrumpida", e);
        }
    }

    private static String parteAJson(String repoId, VeredictoService.ParteASummary s) {
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repoId)
                .field("hasFoto", s.hasFoto())
                .field("fotoId", s.fotoId())
                .field("codeCount", s.codeCount())
                .field("newTestsCount", s.newTestsCount())
                .field("otherCount", s.otherCount())
                .field("deltaHash", s.deltaHash())
                .name("warnings").beginArray();
        for (VeredictoService.WarningItem w : s.warnings()) {
            writeWarningItem(jw, w);
        }
        jw.endArray();
        if (s.lastVeredicto() != null) {
            jw.name("veredicto");
            writeVeredictoObject(jw, s.lastVeredicto());
        }
        return jw.endObject().toString();
    }

    private static String veredictoJson(String repoId, VeredictoService.VeredictoRecord r) {
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("repo", repoId)
                .name("veredicto");
        writeVeredictoObject(jw, r);
        return jw.endObject().toString();
    }

    private static void writeVeredictoObject(JsonWriter jw, VeredictoService.VeredictoRecord r) {
        jw.beginObject()
                .field("status", r.status())
                .field("passed", r.passed())
                .field("summary", r.summary())
                .field("executedTests", r.executedTests())
                .field("skippedTests", r.skippedTests())
                .field("failedTests", r.failedTests())
                .field("firstCompileError", r.firstCompileError())
                .field("deltaHash", r.deltaHash())
                .field("updatedAt", r.updatedAt())
                .field("desactualizado", r.outdated())
                .name("affectedTests").stringArray(r.affectedTests())
                .name("warnings").beginArray();
        for (VeredictoService.WarningItem w : r.warnings()) {
            writeWarningItem(jw, w);
        }
        jw.endArray()
                .name("failures").beginArray();
        for (SurefireReportReader.FailureDetail f : r.failures()) {
            jw.beginObject()
                    .field("test", f.displayName())
                    .field("message", f.message())
                    .field("file", f.file())
                    .field("line", f.line())
                    .endObject();
        }
        jw.endArray()
                .endObject();
    }

    private static void writeWarningItem(JsonWriter jw, VeredictoService.WarningItem w) {
        jw.beginObject()
                .field("code", w.code())
                .field("message", w.message())
                .name("paths").stringArray(w.paths())
                .endObject();
    }

    private static void writeGitActionJson(
            HttpExchange exchange, String repoId, GitWorkspaceService.GitActionResult res) throws IOException {
        JsonWriter jw = new JsonWriter()
                .beginObject()
                .field("ok", res.ok())
                .field("repo", repoId)
                .field("message", res.message())
                .name("affectedPaths").stringArray(res.affectedPaths())
                .name("snapshot");
        writeSnapshotJson(jw, res.snapshot());
        jw.endObject();
        IdeServer.sendJson(exchange, 200, jw.toString());
    }

    private static void writeSnapshotJson(JsonWriter jw, GitWorkspaceService.SnapshotSummary s) {
        jw.beginObject()
                .field("hasSnapshot", s.hasSnapshot())
                .field("id", s.id())
                .field("createdAt", s.createdAt())
                .field("headSha", s.headSha())
                .field("changedCount", s.changedCount())
                .endObject();
    }

    private static void writeMapaMethodJson(JsonWriter jw, MapaQueryService.MethodRef ref) {
        jw.beginObject()
                .field("label", ref.label())
                .field("owner", ref.owner())
                .field("name", ref.name())
                .field("path", ref.path())
                .field("line", ref.line())
                .field("certain", ref.certain())
                .endObject();
    }

    private RepoConfig requireRepo(Map<String, List<String>> query) throws IOException {
        return IdeServer.requireRepo(repoStore, query);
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
}
