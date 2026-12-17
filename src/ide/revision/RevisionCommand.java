package ide.revision;

import ide.AppConfig;
import ide.EscrituraLock;
import ide.RepoConfig;
import ide.RepoStore;
import ide.pr.PrRepoResolver;

import java.io.IOException;
import java.io.PrintStream;
import java.util.Map;

/**
 * Comando CLI: ide revisar &lt;repo&gt; [--json] [--ultimo].
 * Lanza la revisión y espera, o con --ultimo enseña la última sin lanzar nada.
 * Códigos: 1 con hallazgos, 0 sin hallazgos, 3 no vale, parada o fallo interno, 2 rechazo (el agente no se llama).
 */
public final class RevisionCommand {

    private static final String USO = "Uso: ide revisar <repo> [--json] [--ultimo]";

    private RevisionCommand() {}

    /** El 1 es solo «con hallazgos»: un fallo interno sale con 3, como una revisión que no vale. */
    public static int handle(String[] args, AppConfig config, RepoStore repoStore, PrintStream out, PrintStream err) {
        try {
            return ejecutar(args, config, repoStore, out, err);
        } catch (IOException | RuntimeException e) {
            err.println("Error interno: " + e);
            return 3;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("Error interno: interrumpida");
            return 3;
        }
    }

    private static int ejecutar(String[] args, AppConfig config, RepoStore repoStore, PrintStream out, PrintStream err)
            throws IOException, InterruptedException {
        boolean json = false;
        boolean ultimo = false;
        String repoTarget = "";
        for (int i = 1; i < args.length; i++) {
            String tok = args[i];
            if ("--json".equals(tok)) {
                json = true;
            } else if ("--ultimo".equals(tok)) {
                ultimo = true;
            } else if ("-h".equals(tok) || "--help".equals(tok)) {
                out.println(USO);
                return 0;
            } else if (tok.startsWith("-")) {
                err.println("Opción desconocida en revisar: " + tok);
                err.println(USO);
                return 2;
            } else if (repoTarget.isEmpty()) {
                repoTarget = tok;
            } else {
                err.println("Argumento inesperado en revisar: " + tok);
                err.println(USO);
                return 2;
            }
        }
        if (repoTarget.isEmpty()) {
            err.println("Falta <repo>. " + USO);
            return 2;
        }
        RepoConfig repo = PrRepoResolver.resolve(repoStore, repoTarget);
        if (repo == null) {
            err.println("Repositorio no encontrado: " + repoTarget);
            return 2;
        }

        RevisionService service = new RevisionService(config);
        if (ultimo) {
            Map<String, Object> actual = service.current(repo, false);
            if (!Boolean.TRUE.equals(actual.get("hay"))) {
                err.println("No hay ninguna revisión guardada de este repositorio. Lánzala con: ide revisar " + repoTarget);
                return 2;
            }
            return mostrar(actual, json, out);
        }

        RevisionService.Control control = new RevisionService.Control();
        Thread parar = new Thread(control::cancel, "idefalso-revision-parar");
        RevisionService.Prepared prepared;
        try {
            prepared = service.prepare(repo);
        } catch (IllegalArgumentException | EscrituraLock.BusyException e) {
            err.println(e.getMessage());
            err.println("El agente no se ha llamado y la última revisión guardada no cambia.");
            return 2;
        }
        Runtime.getRuntime().addShutdownHook(parar);
        try {
            service.run(prepared, control);
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(parar);
            } catch (IllegalStateException ignored) {
                // la JVM ya se está cerrando: el gancho hace lo suyo
            }
        }
        return mostrar(service.current(repo, false), json, out);
    }

    private static int mostrar(Map<String, Object> resultado, boolean json, PrintStream out) {
        out.print(json ? RevisionStore.toJson(resultado) + "\n" : RevisionText.render(resultado));
        return RevisionService.exitCode(resultado.get("estado"));
    }
}
