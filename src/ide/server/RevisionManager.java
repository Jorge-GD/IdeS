package ide.server;

import ide.AppConfig;
import ide.RepoConfig;
import ide.revision.RevisionService;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Las revisiones que lanza la ventana: una por repo, en un hilo propio. Aquí se rechaza en el mismo momento
 * (ocupado, árbol sucio…) y lo que sigue pasa en segundo plano; la ventana lo lee con GET.
 */
final class RevisionManager {

    private record Activa(RevisionService.Control control, Thread hilo) {}

    private final RevisionService service;
    private final Map<String, Activa> activas = new ConcurrentHashMap<>();

    RevisionManager(AppConfig config) {
        this.service = new RevisionService(config);
    }

    RevisionService service() {
        return service;
    }

    /** Rechaza con EscrituraLock.BusyException (409) o IllegalArgumentException (400); si acepta, sigue en segundo plano. */
    void lanzar(RepoConfig repo) throws IOException, InterruptedException {
        RevisionService.Prepared prepared = service.prepare(repo);
        RevisionService.Control control = new RevisionService.Control();
        Thread hilo = Thread.ofPlatform().name("idefalso-revision-" + repo.id()).daemon(true).unstarted(() -> {
            try {
                service.run(prepared, control);
            } catch (IOException | RuntimeException e) {
                // run deja el resultado guardado; si ni eso se pudo, el aviso EN_CURSO pasa a PARADA al leerlo
            } finally {
                activas.values().removeIf(a -> a.control() == control);
            }
        });
        activas.put(repo.id(), new Activa(control, hilo));
        hilo.start();
    }

    void parar(String repoId) {
        Activa activa = activas.get(repoId);
        if (activa == null) {
            throw new IllegalArgumentException("no hay ninguna revisión en curso en este servidor");
        }
        activa.control().cancel();
    }

    /** El servidor se cierra: las revisiones en curso se paran como «el servidor se reinició» y se espera a que lo dejen guardado. */
    void shutdownAll() {
        List<Activa> en = List.copyOf(activas.values());
        en.forEach(a -> a.control().cancelarPorCierre());
        for (Activa a : en) {
            try {
                a.hilo().join(5_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
