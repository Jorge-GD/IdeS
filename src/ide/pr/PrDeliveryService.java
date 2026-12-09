package ide.pr;

import ide.AppConfig;
import ide.ExternalProcess;
import ide.GitClient;
import ide.RepoConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Servicio de entrega (PR1b): previsualizacion, commit selectivo, push seguro y creacion de PR en borrador.
 */
public final class PrDeliveryService {

    public record EnvPreview(
            String repo,
            String branch,
            String headSha,
            String remote,
            List<String> remotes,
            List<String> commits,
            String commitsModo,
            String commitsFrente,
            List<String> pendingFiles,
            List<PrepushReport.Check> pr1Mal,
            String tituloPropuesto,
            String cuerpoPropuesto,
            String baseBranch,
            boolean protectedBranch,
            String ramaSueltaMotivo) {

        /** Con el HEAD suelto no hay rama que subir; la ventana lo lee aqui y la orden lo dice al hacer push. */
        public boolean ramaSuelta() {
            return !ramaSueltaMotivo.isEmpty();
        }
    }

    /** Frente a que se cuentan los commits: la rama del remoto, la base, o nada (solo los ultimos de HEAD). */
    public static final String MODO_REMOTO = "remoto";
    public static final String MODO_BASE = "base";
    public static final String MODO_SIN_REFERENCIA = "sin_referencia";

    public record ActionResult(boolean hecho, String motivo, String salida) {
        public int exitCode() {
            return hecho ? 0 : 1;
        }
    }

    private final AppConfig config;
    private final GitClient git;
    private final GhClient gh;

    public PrDeliveryService(AppConfig config) {
        this(config, new GitClient(), new GhClient(config));
    }

    public PrDeliveryService(AppConfig config, GitClient git, GhClient gh) {
        this.config = config;
        this.git = git;
        this.gh = gh;
    }

    /** Cualquier valor no vacio de IDEFALSO_AGENTE cuenta como agente: no hay un valor «bueno» que acertar. */
    public static boolean isAgentProcess() {
        String value = System.getenv("IDEFALSO_AGENTE");
        return value != null && !value.isEmpty();
    }

    public EnvPreview preview(RepoConfig repo) throws IOException, InterruptedException {
        Path root = repo.path().toRealPath();
        PrConfig prConfig = PrConfig.load(root);
        String branch = GitClient.isGitRepo(root) ? git.currentBranch(root) : "";
        String head = GitClient.isGitRepo(root) ? GitClient.headSha(root) : "";
        List<String> remotes = GitClient.isGitRepo(root) ? GitClient.listRemotes(root) : List.of();
        String trackingRemote = GitClient.isGitRepo(root) ? GitClient.branchRemote(root, branch) : "";
        String resolvedRemote = (!trackingRemote.isBlank() && remotes.contains(trackingRemote))
                ? trackingRemote
                : (remotes.size() == 1 ? remotes.get(0) : "");

        String remoteBranchRef = GitClient.isGitRepo(root) && !resolvedRemote.isBlank()
                ? GitClient.remoteBranchRef(root, resolvedRemote, branch)
                : "";
        String baseRef = GitClient.resolveBaseRef(root, prConfig.ramaBase());
        String commitsModo = !remoteBranchRef.isBlank() ? MODO_REMOTO : !baseRef.isBlank() ? MODO_BASE : MODO_SIN_REFERENCIA;
        String commitsFrente = switch (commitsModo) {
            case MODO_REMOTO -> resolvedRemote + "/" + branch;
            case MODO_BASE -> baseRef;
            default -> "";
        };
        List<String> commits = GitClient.isGitRepo(root)
                ? GitClient.commitsToPush(root, MODO_REMOTO.equals(commitsModo) ? remoteBranchRef : baseRef)
                : List.of();

        List<String> pendingFiles = new ArrayList<>();
        if (GitClient.isGitRepo(root)) {
            for (GitClient.StatusEntry e : GitClient.statusEntries(root)) {
                pendingFiles.add(e.path());
            }
        }

        PrepushReport prepush = new PrepushService(config, git).evaluate(repo, "");
        List<PrepushReport.Check> mal = prepush.checks().stream()
                .filter(c -> c.estado() == PrepushReport.Status.MAL)
                .toList();

        boolean prot = prConfig.esRamaProtegida(root, branch);
        return new EnvPreview(
                repo.id(),
                branch,
                head,
                resolvedRemote,
                remotes,
                commits,
                commitsModo,
                commitsFrente,
                List.copyOf(pendingFiles),
                mal,
                prepush.tituloPropuesto(),
                prepush.cuerpoPropuesto(),
                prConfig.ramaBase(),
                prot,
                GitClient.isDetachedHead(root) ? GitClient.HEAD_SUELTO : "");
    }

    public ActionResult commit(RepoConfig repo, String message, List<String> files)
            throws IOException, InterruptedException {
        if (isAgentProcess()) {
            return new ActionResult(false, "agente",
                    "Bloqueado: el proceso del agente (IDEFALSO_AGENTE) no puede hacer commit.");
        }
        if (files == null || files.isEmpty()) {
            return new ActionResult(false, "vacia", "La lista de ficheros para commit está vacía.");
        }
        if (message == null || message.isBlank()) {
            return new ActionResult(false, "vacia", "El mensaje de commit está vacío.");
        }
        Path root = repo.path().toRealPath();
        ActionResult invalidFile = validateCommitFiles(root, files);
        if (invalidFile != null) {
            return invalidFile;
        }
        GitClient.GitResult res = GitClient.addFilesAndCommit(root, message.trim(), files);
        if (res.exitCode() != 0) {
            String out = combineGitOutput(res);
            return new ActionResult(false, "fallo_git", out);
        }
        return new ActionResult(true, "", combineGitOutput(res));
    }

    public ActionResult push(RepoConfig repo, String vistoHash, String remoteOpt, boolean confirmarMal)
            throws IOException, InterruptedException {
        if (isAgentProcess()) {
            return new ActionResult(false, "agente",
                    "Bloqueado: el proceso del agente (IDEFALSO_AGENTE) no puede hacer push.");
        }
        Path root = repo.path().toRealPath();
        PrConfig prConfig = PrConfig.load(root);

        if (GitClient.isDetachedHead(root)) {
            return new ActionResult(false, "sin_rama", GitClient.HEAD_SUELTO);
        }

        // Comprobar rama protegida antes de invocar git: se mira el destino del push, no el nombre de la rama
        String dotBranch = GitClient.readBranchFromDotGitHead(root);
        if (!dotBranch.isBlank() && isProtectedDestination(root, GitClient.pushDestination(dotBranch), prConfig)) {
            return new ActionResult(false, "protegida",
                    "Rama protegida: '" + dotBranch + "'. No se permite push a ramas protegidas.");
        }

        String branch = git.currentBranch(root);
        if (isProtectedDestination(root, GitClient.pushDestination(branch), prConfig)) {
            return new ActionResult(false, "protegida",
                    "Rama protegida: '" + branch + "'. No se permite push a ramas protegidas.");
        }

        if (vistoHash == null || vistoHash.isBlank()) {
            return new ActionResult(false, "hash", "Falta --visto <hash> para confirmar el estado de la rama.");
        }
        String currentHead = GitClient.headSha(root);
        if (!hashesMatch(vistoHash.trim(), currentHead)) {
            return new ActionResult(false, "hash",
                    "La rama cambió desde que la viste (visto=" + vistoHash.trim()
                            + ", actual=" + currentHead + "). Vuelve a comprobar antes de enviar.");
        }

        List<String> remotes = GitClient.listRemotes(root);
        if (remoteOpt != null && !remoteOpt.isBlank()) {
            String cand = remoteOpt.trim();
            if (cand.startsWith("-") || !remotes.contains(cand)) {
                return new ActionResult(false, "remoto",
                        "Remoto no válido o desconocido: '" + cand + "'. Remotos configurados: "
                                + (remotes.isEmpty() ? "(ninguno)" : String.join(", ", remotes)) + ".");
            }
        }
        String remote = resolveRemote(root, branch, remoteOpt, remotes);
        if (remote == null) {
            if (remotes.isEmpty()) {
                return new ActionResult(false, "remoto", "El repositorio no tiene ningún remoto configurado.");
            }
            return new ActionResult(false, "remoto",
                    "Hay varios remotos (" + String.join(", ", remotes) + "). Indica --remoto <nombre>.");
        }

        PrepushReport prepush = new PrepushService(config, git).evaluate(repo, "");
        List<PrepushReport.Check> mal = prepush.checks().stream()
                .filter(c -> c.estado() == PrepushReport.Status.MAL)
                .toList();
        if (!mal.isEmpty() && !confirmarMal) {
            List<String> names = new ArrayList<>(mal.size());
            for (PrepushReport.Check c : mal) {
                names.add(c.id() + ": " + c.detalle());
            }
            return new ActionResult(false, "confirmar",
                    "Hay comprobaciones en MAL (" + String.join("; ", names)
                            + "). Confirma con --confirmar-mal si quieres subir igualmente.");
        }

        GitClient.GitResult res = GitClient.pushBranch(root, remote, branch);
        if (res.exitCode() != 0) {
            String out = combineGitOutput(res);
            if (looksLikeCredentialPrompt(out)) {
                return new ActionResult(false, "credenciales",
                        "git pide credenciales: haz el push una vez en tu terminal\n" + out);
            }
            return new ActionResult(false, "fallo_git", out);
        }
        return new ActionResult(true, "", combineGitOutput(res));
    }

    public ActionResult createDraftPr(
            RepoConfig repo,
            String vistoHash,
            String titleOverride,
            Path bodyFileOverride,
            String bodyTextOverride) throws IOException, InterruptedException {
        if (isAgentProcess()) {
            return new ActionResult(false, "agente",
                    "Bloqueado: el proceso del agente (IDEFALSO_AGENTE) no puede crear PRs.");
        }
        Path root = repo.path().toRealPath();
        // Sin rama no hay nada que subir ni sobre lo que abrir una PR: se dice lo mismo que el push, y no «haz push primero»
        if (GitClient.isDetachedHead(root)) {
            return new ActionResult(false, "sin_rama", GitClient.HEAD_SUELTO);
        }
        if (vistoHash == null || vistoHash.isBlank()) {
            return new ActionResult(false, "hash", "Falta --visto <hash> para confirmar el estado de la rama.");
        }
        String currentHead = GitClient.headSha(root);
        if (!hashesMatch(vistoHash.trim(), currentHead)) {
            return new ActionResult(false, "hash",
                    "La rama cambió desde que la viste (visto=" + vistoHash.trim()
                            + ", actual=" + currentHead + ").");
        }
        String branch = git.currentBranch(root);
        String remoteRef = GitClient.remoteTrackingRefForBranch(root, branch);
        if (remoteRef.isBlank()) {
            return new ActionResult(false, "sin_subir",
                    "La rama '" + branch + "' no está subida al remoto: haz push primero.");
        }
        int ahead = GitClient.commitsAheadOf(root, remoteRef);
        if (ahead != 0) {
            return new ActionResult(false, "sin_subir",
                    "Hay " + (ahead > 0 ? ahead + " commit(s)" : "commits")
                            + " sin subir respecto a " + remoteRef + ": haz push primero.");
        }

        try {
            Optional<GhClient.PrInfo> existing = gh.viewPr(root);
            if (existing.isPresent() && "OPEN".equalsIgnoreCase(existing.get().state())) {
                GhClient.PrInfo pr = existing.get();
                return new ActionResult(false, "pr_existe",
                        "Ya existe una PR abierta (#" + pr.number() + "): " + pr.url());
            }
            String previous = existing.map(PrDeliveryService::previousPrNote).orElse("");

            PrConfig prConfig = PrConfig.load(root);
            PrepushReport prepush = new PrepushService(config, git).evaluate(repo, titleOverride);
            String title = (titleOverride != null && !titleOverride.isBlank())
                    ? titleOverride.trim()
                    : prepush.tituloPropuesto();
            String bodyText = bodyTextOverride != null && !bodyTextOverride.isBlank()
                    ? bodyTextOverride
                    : prepush.cuerpoPropuesto();

            Path tempBody = null;
            Path bodyFile = bodyFileOverride;
            try {
                if (bodyFile == null) {
                    tempBody = Files.createTempFile("idefalso-pr-body-", ".md");
                    Files.writeString(tempBody, bodyText, StandardCharsets.UTF_8);
                    bodyFile = tempBody;
                }
                ExternalProcess.Result res = gh.createDraftPr(root, title, bodyFile, prConfig.ramaBase());
                String out = (res.stdout() + "\n" + res.stderr()).trim();
                if (res.exitCode() != 0) {
                    return new ActionResult(false, "fallo_gh", out);
                }
                return new ActionResult(true, "", previous + out);
            } finally {
                if (tempBody != null) {
                    Files.deleteIfExists(tempBody);
                }
            }
        } catch (GhClient.GhUnavailableException e) {
            return new ActionResult(false, "fallo_gh", e.getMessage());
        }
    }

    /** Solo bloquea una PR abierta; con una cerrada o fusionada se crea la nueva y se dice. */
    private static String previousPrNote(GhClient.PrInfo pr) {
        String estado = "MERGED".equalsIgnoreCase(pr.state()) ? "fusionada" : "cerrada";
        return "La PR anterior (#" + pr.number() + ") estaba " + estado + ": esta es una nueva.\n";
    }

    private static boolean isProtectedDestination(Path root, String destinationRef, PrConfig prConfig)
            throws IOException, InterruptedException {
        return prConfig.esRamaProtegida(root, destinationRef.substring(GitClient.BRANCH_REF_PREFIX.length()));
    }

    private static boolean hashesMatch(String visto, String actual) {
        if (visto.isEmpty() || actual.isEmpty()) {
            return false;
        }
        return actual.equalsIgnoreCase(visto)
                || (visto.length() >= 7 && actual.toLowerCase(Locale.ROOT).startsWith(visto.toLowerCase(Locale.ROOT)));
    }

    private static ActionResult validateCommitFiles(Path root, List<String> files)
            throws IOException, InterruptedException {
        List<GitClient.StatusEntry> entries = GitClient.statusEntries(root);
        Set<String> allowed = new HashSet<>();
        for (GitClient.StatusEntry entry : entries) {
            if (entry.path() != null && !entry.path().isEmpty()) {
                allowed.add(entry.path());
            }
            if (entry.xy() != null && entry.xy().contains("R")
                    && entry.origPath() != null && !entry.origPath().isEmpty()) {
                allowed.add(entry.origPath());
            }
        }
        for (String raw : files) {
            if (raw == null || raw.isBlank() || hasForbiddenPathSyntax(raw)) {
                return new ActionResult(false, "fichero",
                        "Ruta de fichero no permitida para commit: " + raw);
            }
            Path candidate = root.resolve(raw).normalize();
            if (!candidate.startsWith(root) || candidate.equals(root) || Files.isDirectory(candidate)) {
                return new ActionResult(false, "fichero",
                        "No se permite commitear directorios ni rutas fuera del repositorio: " + raw);
            }
            if (Files.isSymbolicLink(candidate)) {
                Path targetReal = Files.exists(candidate)
                        ? candidate.toRealPath()
                        : resolveSymlinkTarget(candidate);
                if (targetReal == null || !targetReal.startsWith(root)) {
                    return new ActionResult(false, "fichero",
                            "El enlace simbólico apunta fuera del repositorio: " + raw);
                }
            }
            if (!allowed.contains(raw)) {
                return new ActionResult(false, "fichero",
                        "El fichero no tiene cambios pendientes en git status: " + raw);
            }
        }
        return null;
    }

    private static boolean hasForbiddenPathSyntax(String raw) {
        if (".".equals(raw) || "..".equals(raw)
                || raw.startsWith("/") || raw.startsWith("\\")
                || raw.endsWith("/") || raw.endsWith("\\")) {
            return true;
        }
        if (raw.contains(":") || raw.contains("*") || raw.contains("?")
                || raw.contains("[") || raw.contains("]")) {
            return true;
        }
        try {
            if (Path.of(raw).isAbsolute()) {
                return true;
            }
        } catch (java.nio.file.InvalidPathException e) {
            return true;
        }
        for (String seg : raw.split("[/\\\\]", -1)) {
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) {
                return true;
            }
        }
        return false;
    }

    private static Path resolveSymlinkTarget(Path link) {
        try {
            Path target = Files.readSymbolicLink(link);
            return target.isAbsolute()
                    ? target.normalize()
                    : link.getParent().resolve(target).normalize();
        } catch (IOException e) {
            return null;
        }
    }

    private static String resolveRemote(Path root, String branch, String remoteOpt, List<String> remotes)
            throws IOException, InterruptedException {
        if (remoteOpt != null && !remoteOpt.isBlank()) {
            String cand = remoteOpt.trim();
            return (!cand.startsWith("-") && remotes.contains(cand)) ? cand : null;
        }
        String tracking = GitClient.branchRemote(root, branch);
        if (!tracking.isBlank() && !tracking.startsWith("-") && remotes.contains(tracking)) {
            return tracking;
        }
        return remotes.size() == 1 ? remotes.get(0) : null;
    }

    private static boolean looksLikeCredentialPrompt(String out) {
        String lower = out == null ? "" : out.toLowerCase(Locale.ROOT);
        return lower.contains("terminal prompts disabled")
                || lower.contains("could not read username")
                || lower.contains("could not read password")
                || lower.contains("authentication failed");
    }

    private static String combineGitOutput(GitClient.GitResult res) {
        String out = res.stdout() == null ? "" : res.stdout().trim();
        String err = res.stderr() == null ? "" : res.stderr().trim();
        if (out.isEmpty()) {
            return err;
        }
        if (err.isEmpty()) {
            return out;
        }
        return out + "\n" + err;
    }
}
