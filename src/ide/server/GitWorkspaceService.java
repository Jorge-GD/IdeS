package ide.server;

import ide.AppConfig;
import ide.FotoStore;
import ide.GitClient;
import ide.RepoConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Adapta {@link FotoStore} al servidor HTTP: estado Git, diff lado a lado,
 * captura manual, aceptacion y descarte (sin descarte contra HEAD cuando no hay foto).
 */
public final class GitWorkspaceService {

    public record SnapshotSummary(
            boolean hasSnapshot,
            String id,
            String createdAt,
            String headSha,
            int changedCount) {}

    public record GitFileStatus(
            String path,
            String code,
            String xy,
            boolean inSnapshotDelta,
            String origPath) {}

    public record GitStatusResult(
            boolean gitRepo,
            String branch,
            String headSha,
            SnapshotSummary snapshot,
            List<GitFileStatus> files) {}

    public record GitDiffResult(
            boolean gitRepo,
            String path,
            String mode,
            String diff,
            boolean hasSnapshot) {}

    public record GitActionResult(
            boolean ok,
            String message,
            List<String> affectedPaths,
            SnapshotSummary snapshot) {}

    private final GitClient git;
    private final FotoStore fotoStore;

    public GitWorkspaceService(AppConfig config, GitClient git) {
        this.git = git;
        this.fotoStore = new FotoStore(config);
    }

    public GitWorkspaceService(GitClient git) throws IOException {
        this(AppConfig.load(), git);
    }

    public SnapshotSummary captureSnapshot(RepoConfig repo, String snapshotId) {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            return emptySummary();
        }
        try {
            FotoStore.CaptureOutcome out = fotoStore.capture(repo, snapshotId);
            if (!out.captured()) {
                return emptySummary();
            }
            FotoStore.FotoMeta meta = fotoStore.latestActive(repo);
            return meta == null ? emptySummary() : new SnapshotSummary(true, meta.id(), meta.createdAt(), meta.head(), 0);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return emptySummary();
        }
    }

    public GitStatusResult status(RepoConfig repo) throws IOException, InterruptedException {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            return new GitStatusResult(false, "", "", emptySummary(), List.of());
        }
        String branch = git.currentBranch(repo.path());
        String head = GitClient.headSha(repo.path());
        List<GitClient.StatusEntry> working = GitClient.statusEntries(repo.path());
        FotoStore.FotoMeta foto = fotoStore.latestActive(repo);
        Set<String> deltaPaths = foto != null ? fotoStore.computeDeltaPaths(repo, foto) : Set.of();

        Map<String, GitFileStatus> byPath = new LinkedHashMap<>();
        for (GitClient.StatusEntry entry : working) {
            String code = simplifyStatusCode(entry.xy());
            boolean inDelta = deltaPaths.contains(entry.path());
            byPath.put(entry.path(), new GitFileStatus(entry.path(), code, entry.xy(), inDelta, entry.origPath()));
        }
        for (String deltaPath : deltaPaths) {
            if (!byPath.containsKey(deltaPath)) {
                byPath.put(deltaPath, new GitFileStatus(deltaPath, "M", " M", true, ""));
            }
        }
        SnapshotSummary summary = foto == null
                ? emptySummary()
                : new SnapshotSummary(true, foto.id(), foto.createdAt(), foto.head(), deltaPaths.size());
        return new GitStatusResult(true, branch, head, summary, List.copyOf(byPath.values()));
    }

    public GitDiffResult diff(RepoConfig repo, String rawPath, String rawMode)
            throws IOException, InterruptedException {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            return new GitDiffResult(false, "", "head", "", false);
        }
        String relPath = normalizeSafePath(repo.path(), rawPath);
        FotoStore.FotoMeta foto = fotoStore.latestActive(repo);
        String mode = (rawMode == null || rawMode.isBlank())
                ? (foto != null ? "snapshot" : "head")
                : rawMode.trim().toLowerCase();
        if ("snapshot".equals(mode) && foto == null) {
            mode = "head";
        }

        String diffText = "";
        Path root = repo.path().toRealPath();
        Path target = root.resolve(relPath);
        if ("snapshot".equals(mode) && foto != null) {
            Path backup = foto.ficherosDir().resolve(relPath);
            if (Files.isRegularFile(backup)) {
                byte[] oldBytes = Files.readAllBytes(backup);
                diffText = GitClient.diffBytesAgainstFile(root, oldBytes, target, relPath);
            } else {
                Map<String, GitClient.TreeEntry> indexMap = GitClient.lsTreeAll(root, foto.indexTree());
                if (indexMap.containsKey(relPath)) {
                    diffText = GitClient.diffUnifiedAgainst(root, foto.indexTree(), relPath);
                } else if (Files.isRegularFile(target)) {
                    diffText = GitClient.diffBytesAgainstFile(root, new byte[0], target, relPath);
                }
            }
        } else {
            List<String> untracked = GitClient.untrackedFiles(root);
            String head = GitClient.headSha(root);
            if (!head.isEmpty() && !untracked.contains(relPath)) {
                diffText = GitClient.diffUnifiedAgainst(root, "HEAD", relPath);
            }
            if (diffText.isEmpty() && Files.isRegularFile(target)) {
                diffText = GitClient.diffBytesAgainstFile(root, new byte[0], target, relPath);
            }
        }

        return new GitDiffResult(true, relPath, mode, diffText, foto != null);
    }

    public GitActionResult accept(RepoConfig repo, String rawPath) throws IOException, InterruptedException {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            throw new IllegalArgumentException("El repositorio no usa Git.");
        }
        FotoStore.FotoMeta before = fotoStore.latestActive(repo);
        if (before == null) {
            return new GitActionResult(true, "No habia foto activa.", List.of(), emptySummary());
        }
        String relPath = (rawPath == null || rawPath.isBlank()) ? "" : normalizeSafePath(repo.path(), rawPath);
        Set<String> deltaBefore = relPath.isEmpty() ? fotoStore.computeDeltaPaths(repo, before) : Set.of(relPath);
        FotoStore.FotoMeta after = fotoStore.accept(repo, relPath);
        if (after == null || !after.active()) {
            return new GitActionResult(true,
                    relPath.isEmpty() ? "Cambios aceptados." : "Cambio aceptado: " + relPath,
                    List.copyOf(deltaBefore),
                    emptySummary());
        }
        int remaining = fotoStore.computeDeltaPaths(repo, after).size();
        return new GitActionResult(
                true,
                "Cambio aceptado: " + relPath,
                List.of(relPath),
                new SnapshotSummary(true, after.id(), after.createdAt(), after.head(), remaining));
    }

    public GitActionResult discard(RepoConfig repo, String rawPath) throws IOException, InterruptedException {
        FotoStore.DiscardResult res = fotoStore.discard(repo, rawPath == null ? "" : rawPath);
        SnapshotSummary summary = emptySummary();
        if (res.fotoStillActive()) {
            FotoStore.FotoMeta meta = fotoStore.latestActive(repo);
            if (meta != null) {
                summary = new SnapshotSummary(true, meta.id(), meta.createdAt(), meta.head(),
                        fotoStore.computeDeltaPaths(repo, meta).size());
            }
        }
        return new GitActionResult(true, res.message(), res.affectedPaths(), summary);
    }

    private static SnapshotSummary emptySummary() {
        return new SnapshotSummary(false, "", "", "", 0);
    }

    private static String normalizeSafePath(Path repoRoot, String rawPath) throws IOException {
        if (rawPath == null || rawPath.isBlank()) {
            throw new IllegalArgumentException("Ruta requerida.");
        }
        Path resolved = RepoPathGuard.resolveInside(repoRoot, rawPath, false);
        Path normRoot = repoRoot.toRealPath();
        String rel = normRoot.relativize(resolved).toString().replace('\\', '/');
        if (rel.isEmpty() || rel.equals(".git") || rel.startsWith(".git/")) {
            throw new RepoPathGuard.PathSecurityException("Ruta no permitida: " + rawPath);
        }
        return rel;
    }

    private static String simplifyStatusCode(String xy) {
        if (xy == null || xy.length() < 2) {
            return "M";
        }
        if ("??".equals(xy)) {
            return "?";
        }
        char x = xy.charAt(0);
        char y = xy.charAt(1);
        if (x == 'A' || y == 'A') {
            return "A";
        }
        if (x == 'D' || y == 'D') {
            return "D";
        }
        if (x == 'R' || y == 'R') {
            return "R";
        }
        return "M";
    }
}
