package ide.pr;

import ide.AppConfig;
import ide.RepoConfig;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Comando CLI: ide prepush <repo> [--json] [--titulo "<texto>"].
 */
public final class PrepushCommand {

    private PrepushCommand() {}

    public static int handle(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        boolean json = false;
        String titulo = "";
        String repoTarget = "";

        for (int i = 1; i < args.length; i++) {
            String tok = args[i];
            if ("--json".equals(tok)) {
                json = true;
            } else if ("--titulo".equals(tok)) {
                if (i + 1 >= args.length) {
                    err.println("Uso: ide prepush <repo> [--json] [--titulo \"<texto>\"]");
                    return 2;
                }
                titulo = args[++i];
            } else if ("-h".equals(tok) || "--help".equals(tok)) {
                out.println("Uso: ide prepush <repo> [--json] [--titulo \"<texto>\"]");
                return 0;
            } else if (tok.startsWith("-")) {
                err.println("Opción desconocida en prepush: " + tok);
                err.println("Uso: ide prepush <repo> [--json] [--titulo \"<texto>\"]");
                return 2;
            } else if (repoTarget.isEmpty()) {
                repoTarget = tok;
            } else {
                err.println("Argumento inesperado en prepush: " + tok);
                err.println("Uso: ide prepush <repo> [--json] [--titulo \"<texto>\"]");
                return 2;
            }
        }

        if (repoTarget.isEmpty()) {
            err.println("Falta <repo>. Uso: ide prepush <repo> [--json] [--titulo \"<texto>\"]");
            return 2;
        }

        RepoConfig repo = resolveRepo(repoStore, repoTarget);
        if (repo == null) {
            err.println("Repositorio no encontrado: " + repoTarget);
            return 2;
        }

        PrepushReport report = new PrepushService(config).evaluate(repo, titulo);
        if (json) {
            out.println(PrepushJson.toJson(report));
        } else {
            for (PrepushReport.Check c : report.checks()) {
                StringBuilder line = new StringBuilder();
                line.append(c.estado().name()).append('\t').append(c.id()).append('\t').append(c.detalle());
                if (!c.ubicacion().isBlank()) {
                    line.append(" [").append(c.ubicacion()).append(']');
                }
                out.println(line);
            }
            out.println();
            out.println("Título propuesto: " + report.tituloPropuesto());
            out.println("Cuerpo propuesto:");
            out.print(report.cuerpoPropuesto());
        }
        return report.exitCode();
    }

    private static RepoConfig resolveRepo(RepoStore repoStore, String target) throws IOException {
        if (repoStore != null && repoStore.exists(target)) {
            return repoStore.load(target);
        }
        Path asPath = Path.of(target).toAbsolutePath().normalize();
        if (Files.isDirectory(asPath)) {
            if (repoStore != null) {
                Optional<RepoConfig> registered = repoStore.findByDirectory(asPath);
                if (registered.isPresent()) {
                    return registered.get();
                }
            }
            Path real = asPath.toRealPath();
            String name = real.getFileName() == null ? "repo" : real.getFileName().toString();
            return new RepoConfig(name, real, "", "", "", "");
        }
        return null;
    }
}
