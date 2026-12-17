package ide.server;

import com.sun.net.httpserver.HttpExchange;
import ide.RepoConfig;
import ide.RepoStore;
import ide.revision.RevisionStore;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Los tres puntos de la revisión antes del push. Los POST piden lo mismo que los otros POST (token y origen); la
 * revisión solo avisa: no cambia el push ni llama a gh.
 */
final class RevisionEndpoints {

    private final RepoStore repoStore;
    private final RevisionManager manager;

    RevisionEndpoints(RepoStore repoStore, RevisionManager manager) {
        this.repoStore = repoStore;
        this.manager = manager;
    }

    void handleLanzar(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = WorkspaceEndpoints.requireExistingRepo(repoStore, query);
        try {
            manager.lanzar(repo);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Lanzamiento de la revisión interrumpido", e);
        }
        IdeServer.sendJson(exchange, 202, new JsonWriter().beginObject().field("ok", true).field("estado", "EN_CURSO")
                .endObject().toString());
    }

    void handleGet(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = WorkspaceEndpoints.requireExistingRepo(repoStore, query);
        try {
            IdeServer.sendJson(exchange, 200, RevisionStore.toJson(manager.service().current(repo, true)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Lectura de la revisión interrumpida", e);
        }
    }

    void handleParar(HttpExchange exchange, Map<String, List<String>> query) throws IOException {
        RepoConfig repo = WorkspaceEndpoints.requireExistingRepo(repoStore, query);
        manager.parar(repo.id());
        IdeServer.sendJson(exchange, 200, new JsonWriter().beginObject().field("ok", true).endObject().toString());
    }
}
