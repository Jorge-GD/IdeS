package ide.pr;

import ide.AppConfig;
import ide.RepoConfig;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Comandos CLI de PR1b: ide commit, ide push e ide pr crear.
 */
public final class PrDeliveryCommand {

    private PrDeliveryCommand() {}

    public static int handleCommit(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        String repoTarget = "";
        String message = "";
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            String tok = args[i];
            if ("-m".equals(tok)) {
                if (i + 1 >= args.length) {
                    err.println("Falta mensaje tras -m.");
                    return 2;
                }
                message = args[++i];
            } else if ("--no-verify".equals(tok) || "-A".equals(tok) || "--all".equals(tok)) {
                err.println("Opción no permitida en commit: " + tok);
                return 2;
            } else if (tok.startsWith("-")) {
                err.println("Opción desconocida en commit: " + tok);
                return 2;
            } else if (repoTarget.isEmpty()) {
                repoTarget = tok;
            } else {
                files.add(tok);
            }
        }
        if (repoTarget.isEmpty()) {
            err.println("Uso: ide commit <repo> -m \"<mensaje>\" <fichero>...");
            return 2;
        }
        RepoConfig repo = PrRepoResolver.resolve(repoStore, repoTarget);
        if (repo == null) {
            err.println("Repositorio no encontrado: " + repoTarget);
            return 2;
        }
        return printResult(new PrDeliveryService(config).commit(repo, message, files), out, err);
    }

    public static int handlePush(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        String repoTarget = "";
        String visto = "";
        String remoto = "";
        boolean confirmarMal = false;
        for (int i = 1; i < args.length; i++) {
            String tok = args[i];
            if ("--visto".equals(tok)) {
                if (i + 1 >= args.length) {
                    err.println("Falta hash tras --visto.");
                    return 2;
                }
                visto = args[++i];
            } else if ("--remoto".equals(tok)) {
                if (i + 1 >= args.length) {
                    err.println("Falta nombre tras --remoto.");
                    return 2;
                }
                remoto = args[++i];
            } else if ("--confirmar-mal".equals(tok)) {
                confirmarMal = true;
            } else if ("--force".equals(tok) || "-f".equals(tok) || "--force-with-lease".equals(tok)) {
                err.println("Push forzado no permitido.");
                return 2;
            } else if (tok.startsWith("-")) {
                err.println("Opción desconocida en push: " + tok);
                return 2;
            } else if (repoTarget.isEmpty()) {
                repoTarget = tok;
            } else {
                err.println("Argumento inesperado en push: " + tok);
                return 2;
            }
        }
        if (repoTarget.isEmpty() || visto.isEmpty()) {
            err.println("Uso: ide push <repo> --visto <hash> [--remoto <nombre>] [--confirmar-mal]");
            return 2;
        }
        RepoConfig repo = PrRepoResolver.resolve(repoStore, repoTarget);
        if (repo == null) {
            err.println("Repositorio no encontrado: " + repoTarget);
            return 2;
        }
        return printResult(new PrDeliveryService(config).push(repo, visto, remoto, confirmarMal), out, err);
    }

    public static int handlePrCreate(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        String repoTarget = "";
        String visto = "";
        String titulo = "";
        Path cuerpoFichero = null;
        for (int i = 2; i < args.length; i++) {
            String tok = args[i];
            if ("--visto".equals(tok)) {
                if (i + 1 >= args.length) {
                    err.println("Falta hash tras --visto.");
                    return 2;
                }
                visto = args[++i];
            } else if ("--titulo".equals(tok)) {
                if (i + 1 >= args.length) {
                    err.println("Falta texto tras --titulo.");
                    return 2;
                }
                titulo = args[++i];
            } else if ("--cuerpo-fichero".equals(tok)) {
                if (i + 1 >= args.length) {
                    err.println("Falta ruta tras --cuerpo-fichero.");
                    return 2;
                }
                cuerpoFichero = Path.of(args[++i]);
            } else if (tok.startsWith("-")) {
                err.println("Opción desconocida en pr crear: " + tok);
                return 2;
            } else if (repoTarget.isEmpty()) {
                repoTarget = tok;
            } else {
                err.println("Argumento inesperado en pr crear: " + tok);
                return 2;
            }
        }
        if (repoTarget.isEmpty() || visto.isEmpty()) {
            err.println("Uso: ide pr crear <repo> --visto <hash> [--titulo \"<texto>\"] [--cuerpo-fichero <ruta>]");
            return 2;
        }
        RepoConfig repo = PrRepoResolver.resolve(repoStore, repoTarget);
        if (repo == null) {
            err.println("Repositorio no encontrado: " + repoTarget);
            return 2;
        }
        return printResult(
                new PrDeliveryService(config).createDraftPr(repo, visto, titulo, cuerpoFichero, null),
                out, err);
    }

    private static int printResult(PrDeliveryService.ActionResult r, PrintStream out, PrintStream err) {
        if (r.hecho()) {
            if (!r.salida().isBlank()) {
                out.println(r.salida());
            }
            return 0;
        }
        err.println(r.motivo() + ": " + r.salida());
        return 1;
    }
}
