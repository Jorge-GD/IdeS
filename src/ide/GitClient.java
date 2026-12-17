package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public final class GitClient {

    public static final String BRANCH_REF_PREFIX = "refs/heads/";

    public record GitResult(int exitCode, String stdout, String stderr) {}

    public String currentBranch(Path repoDir) {
        try {
            String branch = symbolicBranch(repoDir);
            if (!branch.isEmpty()) {
                return branch;
            }
            GitResult sha = run(repoDir, "git", "rev-parse", "--short", "HEAD");
            if (sha.exitCode() == 0 && !sha.stdout().isBlank()) {
                return "detached@" + sha.stdout().trim();
            }
        } catch (IOException | InterruptedException ignored) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
        }
        return "(sin git)";
    }

    /**
     * La rama de HEAD, leida entera y sin abreviar: --short (y rev-parse --abbrev-ref) dan «heads/v1» si hay una etiqueta v1.
     * Vacia si el HEAD esta suelto o no es un repositorio.
     */
    private static String symbolicBranch(Path repoDir) throws IOException, InterruptedException {
        GitResult sym = run(repoDir, "git", "symbolic-ref", "-q", "HEAD");
        String ref = sym.stdout().trim();
        if (sym.exitCode() != 0 || ref.isEmpty()) {
            return "";
        }
        return ref.startsWith(BRANCH_REF_PREFIX) ? ref.substring(BRANCH_REF_PREFIX.length()) : ref;
    }

    public String diffStat(Path repoDir) {
        try {
            GitResult r = run(repoDir, "git", "diff", "--stat");
            if (r.exitCode() == 0) {
                return r.stdout().isBlank() ? "(sin cambios en working tree)" : r.stdout();
            }
        } catch (IOException | InterruptedException ignored) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
        }
        return "(sin cambios o no es repo git)";
    }

    public String diffNoIndex(Path oldFile, Path newFile) throws IOException, InterruptedException {
        GitResult r = run(
                oldFile.getParent(),
                "git", "diff", "--no-index", "--",
                oldFile.toAbsolutePath().normalize().toString(),
                newFile.toAbsolutePath().normalize().toString()
        );
        if (r.exitCode() == 0) {
            return "";
        }
        if (r.exitCode() == 1) {
            return r.stdout();
        }
        throw new IOException("git diff --no-index falló (exit " + r.exitCode() + "): " + r.stderr());
    }

    public boolean addToInfoExclude(Path repoDir, String relativeEntry) throws IOException {
        Path gitDir = resolveGitDir(repoDir);
        Path excludeFile = gitDir.resolve("info").resolve("exclude");
        Files.createDirectories(excludeFile.getParent());

        List<String> lines = Files.exists(excludeFile)
                ? new ArrayList<>(Files.readAllLines(excludeFile, StandardCharsets.UTF_8))
                : new ArrayList<>();
        String normalized = relativeEntry.replace('\\', '/').trim();
        for (String line : lines) {
            if (line.trim().equals(normalized)) {
                return false;
            }
        }
        lines.add(normalized);
        String content = String.join(System.lineSeparator(), lines) + System.lineSeparator();
        Files.writeString(excludeFile, content, StandardCharsets.UTF_8);
        return true;
    }

    public String resolveCommit(Path repoDir, String rev) throws IOException, InterruptedException {
        if (rev == null || rev.isBlank()) {
            throw new IllegalArgumentException("Falta el hash o referencia del commit");
        }
        GitResult r = run(repoDir, "git", "rev-parse", "--verify", rev.trim() + "^{commit}");
        if (r.exitCode() != 0) {
            throw new IllegalArgumentException("Commit no encontrado '" + rev + "': " + r.stderr().trim());
        }
        return r.stdout().trim();
    }

    public String parentCommit(Path repoDir, String commitSha) throws IOException, InterruptedException {
        GitResult r = run(repoDir, "git", "rev-parse", "--verify", commitSha + "^1^{commit}");
        if (r.exitCode() != 0) {
            throw new IllegalArgumentException("El commit " + commitSha + " no tiene commit padre: " + r.stderr().trim());
        }
        return r.stdout().trim();
    }

    public String commitMessage(Path repoDir, String commitSha) throws IOException, InterruptedException {
        GitResult r = run(repoDir, "git", "log", "-1", "--format=%B", commitSha);
        if (r.exitCode() != 0) {
            throw new IOException("No se pudo leer el mensaje del commit " + commitSha + ": " + r.stderr().trim());
        }
        return r.stdout().trim();
    }

    public List<String> changedNonDeletedFiles(Path repoDir, String parentSha, String commitSha)
            throws IOException, InterruptedException {
        GitResult r = run(repoDir, "git", "-c", "core.quotepath=false",
                "diff", "--name-status", "--no-renames", parentSha, commitSha);
        if (r.exitCode() != 0) {
            throw new IOException("git diff fallo entre " + parentSha + " y " + commitSha + ": " + r.stderr().trim());
        }
        List<String> files = new ArrayList<>();
        for (String line : r.stdout().split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            int tab = line.indexOf('\t');
            if (tab <= 0 || tab + 1 >= line.length()) {
                continue;
            }
            String status = line.substring(0, tab).trim();
            if (status.startsWith("D")) {
                continue;
            }
            String path = line.substring(tab + 1).trim().replace('\\', '/');
            if (!path.isEmpty()) {
                files.add(path);
            }
        }
        return files;
    }

    public void addDetachedWorktree(Path repoDir, Path worktreeDir, String commitSha)
            throws IOException, InterruptedException {
        Files.createDirectories(worktreeDir.getParent());
        GitResult r = runWithTimeout(repoDir, 30_000L,
                "git", "worktree", "add", "--detach", worktreeDir.toAbsolutePath().normalize().toString(), commitSha);
        if (r.exitCode() != 0) {
            throw new IOException("No se pudo crear worktree para " + commitSha + ": " + r.stderr().trim());
        }
    }

    public void checkoutFilesFromCommit(Path worktreeDir, String commitSha, List<String> files)
            throws IOException, InterruptedException {
        if (files == null || files.isEmpty()) {
            return;
        }
        List<String> cmd = new ArrayList<>(4 + files.size());
        cmd.add("git");
        cmd.add("checkout");
        cmd.add(commitSha);
        cmd.add("--");
        cmd.addAll(files);
        GitResult r = runList(worktreeDir, 30_000L, cmd);
        if (r.exitCode() != 0) {
            throw new IOException("git checkout fallo para " + commitSha + ": " + r.stderr().trim());
        }
    }

    public String commitAllBaseline(Path worktreeDir, String message) throws IOException, InterruptedException {
        GitResult add = runWithTimeout(worktreeDir, 30_000L, "git", "add", "-A");
        if (add.exitCode() != 0) {
            throw new IOException("git add -A fallo en worktree: " + add.stderr().trim());
        }
        String effectiveMsg = (message == null || message.isBlank()) ? "bench-base" : message;
        GitResult commit = runWithTimeout(
                worktreeDir,
                30_000L,
                "git", "-c", "user.name=IdeFalso", "-c", "user.email=idefalso@local",
                "-c", "commit.gpgsign=false",
                "commit", "--no-verify", "--allow-empty", "-q", "-m", effectiveMsg);
        if (commit.exitCode() != 0) {
            throw new IOException("git commit base fallo en worktree: " + commit.stderr().trim());
        }
        GitResult head = runWithTimeout(worktreeDir, 15_000L, "git", "rev-parse", "HEAD");
        if (head.exitCode() != 0) {
            throw new IOException("git rev-parse HEAD fallo en worktree: " + head.stderr().trim());
        }
        return head.stdout().trim();
    }

    public List<String> touchedFilesSince(Path worktreeDir, String baselineSha)
            throws IOException, InterruptedException {
        TreeSet<String> touched = new TreeSet<>();
        GitResult status = runWithTimeout(
                worktreeDir,
                30_000L,
                "git", "-c", "core.quotepath=false", "status", "--porcelain=v1", "-uall", "-z");
        if (status.exitCode() != 0) {
            throw new IOException("git status fallo en worktree: " + status.stderr().trim());
        }
        touched.addAll(parsePorcelainStatusZ(status.stdout()));

        if (baselineSha != null && !baselineSha.isBlank()) {
            GitResult diff = runWithTimeout(
                    worktreeDir,
                    30_000L,
                    "git", "-c", "core.quotepath=false",
                    "diff", "--name-only", "--no-renames", "-z", baselineSha.trim());
            if (diff.exitCode() != 0) {
                throw new IOException("git diff fallo respecto a base en worktree: " + diff.stderr().trim());
            }
            for (String token : diff.stdout().split("\0")) {
                String norm = normalizeRelPath(token);
                if (!norm.isEmpty()) {
                    touched.add(norm);
                }
            }
        }
        return List.copyOf(touched);
    }

    public static List<String> parsePorcelainStatusZ(String raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        TreeSet<String> out = new TreeSet<>();
        int i = 0;
        int len = raw.length();
        while (i < len) {
            int nul = raw.indexOf('\0', i);
            if (nul < 0) {
                break;
            }
            if (nul - i >= 4) {
                char x = raw.charAt(i);
                char y = raw.charAt(i + 1);
                String path = normalizeRelPath(raw.substring(i + 3, nul));
                if (!path.isEmpty()) {
                    out.add(path);
                }
                i = nul + 1;
                if ((x == 'R' || x == 'C' || y == 'R' || y == 'C') && i < len) {
                    int origNul = raw.indexOf('\0', i);
                    if (origNul < 0) {
                        break;
                    }
                    String origPath = normalizeRelPath(raw.substring(i, origNul));
                    if (!origPath.isEmpty()) {
                        out.add(origPath);
                    }
                    i = origNul + 1;
                }
            } else {
                i = nul + 1;
            }
        }
        return List.copyOf(out);
    }

    public record StatusEntry(String xy, String path, String origPath) {}

    public static boolean isGitRepo(Path repoRoot) {
        if (repoRoot == null || !java.nio.file.Files.isDirectory(repoRoot)) {
            return false;
        }
        try {
            GitResult res = run(repoRoot, "git", "rev-parse", "--is-inside-work-tree");
            return res.exitCode() == 0 && "true".equals(res.stdout().trim());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    public static String headSha(Path repoRoot) throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "rev-parse", "--verify", "HEAD");
        return res.exitCode() == 0 ? res.stdout().trim() : "";
    }

    public static String stashCreate(Path repoRoot) throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "stash", "create");
        return res.exitCode() == 0 ? res.stdout().trim() : "";
    }

    public static List<String> untrackedFiles(Path repoRoot) throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "-c", "core.quotepath=false", "ls-files", "--others", "--exclude-standard", "-z");
        if (res.exitCode() != 0 || res.stdout().isEmpty()) {
            return List.of();
        }
        List<String> out = new java.util.ArrayList<>();
        for (String part : res.stdout().split("\0")) {
            String norm = normalizeRelPath(part);
            if (!norm.isEmpty()) {
                out.add(norm);
            }
        }
        return java.util.Collections.unmodifiableList(out);
    }

    public static List<StatusEntry> statusEntries(Path repoRoot) throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "-c", "core.quotepath=false", "status", "--porcelain=v1", "-z", "-uall");
        if (res.exitCode() != 0 || res.stdout().isEmpty()) {
            return List.of();
        }
        String[] parts = res.stdout().split("\0");
        List<StatusEntry> entries = new java.util.ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            String token = parts[i];
            if (token.length() < 4 || token.charAt(2) != ' ') {
                continue;
            }
            String xy = token.substring(0, 2);
            String path = normalizeRelPath(token.substring(3));
            String orig = "";
            if ((xy.charAt(0) == 'R' || xy.charAt(0) == 'C' || xy.charAt(1) == 'R' || xy.charAt(1) == 'C')
                    && i + 1 < parts.length) {
                orig = normalizeRelPath(parts[++i]);
            }
            if (!path.isEmpty()) {
                entries.add(new StatusEntry(xy, path, orig));
            }
        }
        return java.util.Collections.unmodifiableList(entries);
    }

    public static boolean objectExists(Path repoRoot, String revOrObj) throws IOException, InterruptedException {
        if (revOrObj == null || revOrObj.isBlank()) {
            return false;
        }
        GitResult res = run(repoRoot, "git", "cat-file", "-e", revOrObj);
        return res.exitCode() == 0;
    }

    public static List<StatusEntry> diffNameStatusAgainst(Path repoRoot, String baseRef)
            throws IOException, InterruptedException {
        if (baseRef == null || baseRef.isBlank()) {
            return List.of();
        }
        GitResult res = run(repoRoot, "git", "-c", "core.quotepath=false", "diff", "--name-status", "-z", baseRef);
        if (res.exitCode() != 0 || res.stdout().isEmpty()) {
            return List.of();
        }
        String[] parts = res.stdout().split("\0");
        List<StatusEntry> out = new java.util.ArrayList<>();
        for (int i = 0; i + 1 < parts.length; i += 2) {
            String code = parts[i];
            if (code.isEmpty()) {
                continue;
            }
            if ((code.startsWith("R") || code.startsWith("C")) && i + 2 < parts.length) {
                String oldPath = normalizeRelPath(parts[i + 1]);
                String newPath = normalizeRelPath(parts[i + 2]);
                out.add(new StatusEntry(code, newPath, oldPath));
                i += 1;
            } else {
                String path = normalizeRelPath(parts[i + 1]);
                if (!path.isEmpty()) {
                    out.add(new StatusEntry(code, path, ""));
                }
            }
        }
        return java.util.Collections.unmodifiableList(out);
    }

    public static String diffUnifiedAgainst(Path repoRoot, String baseRef, String relPath)
            throws IOException, InterruptedException {
        if (baseRef == null || baseRef.isBlank() || relPath == null || relPath.isBlank()) {
            return "";
        }
        GitResult res = run(repoRoot, "git", "diff", "--no-color", "-U3", baseRef, "--", relPath);
        return (res.exitCode() == 0 || res.exitCode() == 1) ? res.stdout() : "";
    }

    public static String diffBytesAgainstFile(Path repoRoot, byte[] oldBytes, Path currentFile, String label)
            throws IOException, InterruptedException {
        Path tmpOld = java.nio.file.Files.createTempFile("ide-diff-old-", ".tmp");
        Path tmpNew = null;
        try {
            java.nio.file.Files.write(tmpOld, oldBytes != null ? oldBytes : new byte[0]);
            Path right = currentFile;
            if (right == null || !java.nio.file.Files.exists(right)) {
                tmpNew = java.nio.file.Files.createTempFile("ide-diff-new-", ".tmp");
                right = tmpNew;
            }
            GitResult res = run(
                    repoRoot,
                    "git",
                    "diff",
                    "--no-index",
                    "--no-color",
                    "-U3",
                    "--",
                    tmpOld.toAbsolutePath().toString(),
                    right.toAbsolutePath().toString());
            String out = res.stdout();
            if (out.isEmpty()) {
                return "";
            }
            String normLabel = normalizeRelPath(label);
            String oldName = tmpOld.toAbsolutePath().toString().replace('\\', '/');
            String newName = right.toAbsolutePath().toString().replace('\\', '/');
            return out.replace(oldName, "a/" + normLabel)
                    .replace(newName, "b/" + normLabel)
                    .replace(tmpOld.toAbsolutePath().toString(), "a/" + normLabel)
                    .replace(right.toAbsolutePath().toString(), "b/" + normLabel);
        } finally {
            java.nio.file.Files.deleteIfExists(tmpOld);
            if (tmpNew != null) {
                java.nio.file.Files.deleteIfExists(tmpNew);
            }
        }
    }

    public static String restorePathFromRefOrError(Path repoRoot, String ref, String relPath)
            throws IOException, InterruptedException {
        if (ref == null || ref.isBlank() || relPath == null || relPath.isBlank()) {
            return "Referencia o ruta vacia.";
        }
        GitResult res = run(repoRoot, "git", "checkout", ref, "--", relPath);
        return res.exitCode() == 0 ? "" : formatGitError("git checkout", res);
    }

    public static boolean unstagePath(Path repoRoot, String relPath) throws IOException, InterruptedException {
        if (relPath == null || relPath.isBlank()) {
            return false;
        }
        GitResult res = run(repoRoot, "git", "reset", "-q", "HEAD", "--", relPath);
        if (res.exitCode() == 0) {
            return true;
        }
        GitResult rmRes = run(repoRoot, "git", "rm", "--cached", "-q", "--ignore-unmatch", "--", relPath);
        return rmRes.exitCode() == 0;
    }

    public record TreeEntry(String mode, String sha) {}

    public static String statusPorcelainZ(Path repoRoot) throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "-c", "core.quotepath=false", "status", "--porcelain=v1", "-z", "-uall");
        if (res.exitCode() != 0) {
            throw new IOException("git status fallo: " + res.stderr());
        }
        return res.stdout();
    }

    public static boolean hasUnmergedConflicts(List<StatusEntry> entries) {
        for (StatusEntry e : entries) {
            String xy = e.xy();
            if (xy == null || xy.length() < 2) {
                continue;
            }
            char x = xy.charAt(0);
            char y = xy.charAt(1);
            if (x == 'U' || y == 'U' || (x == 'D' && y == 'D') || (x == 'A' && y == 'A')) {
                return true;
            }
        }
        return false;
    }

    public static String writeTree(Path repoRoot) throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "write-tree");
        if (res.exitCode() != 0) {
            throw new IOException("git write-tree fallo: " + res.stderr());
        }
        return res.stdout().trim();
    }

    public static String commitTree(Path repoRoot, String treeSha, String parentSha, String message)
            throws IOException, InterruptedException {
        List<String> cmd = new java.util.ArrayList<>();
        cmd.add("git");
        cmd.add("-c");
        cmd.add("user.name=IdeFalso");
        cmd.add("-c");
        cmd.add("user.email=idefalso@local");
        cmd.add("-c");
        cmd.add("commit.gpgsign=false");
        cmd.add("commit-tree");
        cmd.add(treeSha);
        if (parentSha != null && !parentSha.isBlank()) {
            cmd.add("-p");
            cmd.add(parentSha.trim());
        }
        cmd.add("-m");
        cmd.add(message == null ? "idefalso foto" : message);
        GitResult res = runList(repoRoot, 15_000L, cmd);
        if (res.exitCode() != 0) {
            throw new IOException("git commit-tree fallo: " + res.stderr());
        }
        return res.stdout().trim();
    }

    public static void updateRef(Path repoRoot, String ref, String sha) throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "update-ref", ref, sha);
        if (res.exitCode() != 0) {
            throw new IOException("git update-ref fallo: " + res.stderr());
        }
    }

    public static void deleteRef(Path repoRoot, String ref) {
        if (ref == null || ref.isBlank()) {
            return;
        }
        try {
            run(repoRoot, "git", "update-ref", "-d", ref);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static java.util.Map<String, TreeEntry> lsTreeAll(Path repoRoot, String treeSha)
            throws IOException, InterruptedException {
        java.util.Map<String, TreeEntry> out = new java.util.LinkedHashMap<>();
        if (treeSha == null || treeSha.isBlank()) {
            return out;
        }
        GitResult res = run(repoRoot, "git", "-c", "core.quotepath=false", "ls-tree", "-r", "-z", treeSha);
        if (res.exitCode() != 0 || res.stdout().isEmpty()) {
            return out;
        }
        for (String record : res.stdout().split("\0")) {
            if (record.isEmpty()) {
                continue;
            }
            int tab = record.indexOf('\t');
            if (tab <= 0) {
                continue;
            }
            String meta = record.substring(0, tab);
            String path = normalizeRelPath(record.substring(tab + 1));
            String[] parts = meta.split("\\s+");
            if (parts.length >= 3 && !path.isEmpty()) {
                out.put(path, new TreeEntry(parts[0], parts[2]));
            }
        }
        return out;
    }

    public static String updateIndexCacheInfoOrError(Path repoRoot, String mode, String sha, String relPath)
            throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "update-index", "--add", "--cacheinfo", mode + "," + sha + "," + relPath);
        return res.exitCode() == 0 ? "" : formatGitError("git update-index", res);
    }

    public static String removeFromIndexOrError(Path repoRoot, String relPath)
            throws IOException, InterruptedException {
        GitResult res = run(repoRoot, "git", "rm", "--cached", "-f", "-q", "--ignore-unmatch", "--", relPath);
        return res.exitCode() == 0 ? "" : formatGitError("git rm --cached", res);
    }

    private static String formatGitError(String cmd, GitResult res) {
        String err = res.stderr() == null ? "" : res.stderr().trim();
        if (err.isEmpty()) {
            err = res.stdout() == null ? "" : res.stdout().trim();
        }
        return cmd + " fallo (exit=" + res.exitCode() + ")" + (err.isEmpty() ? "" : ": " + err);
    }

    private static String normalizeRelPath(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replace('\\', '/').trim();
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    public static String diffUnifiedRange(Path repoRoot, String rangeSpec, String pathspec)
            throws IOException, InterruptedException {
        return diffUnifiedRange(repoRoot, rangeSpec, pathspec, false);
    }

    public static String diffUnifiedRangeWithRenames(Path repoRoot, String rangeSpec, String pathspec)
            throws IOException, InterruptedException {
        return diffUnifiedRange(repoRoot, rangeSpec, pathspec, true);
    }

    private static String diffUnifiedRange(Path repoRoot, String rangeSpec, String pathspec, boolean detectRenames)
            throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.add("-c");
        cmd.add("core.quotepath=false");
        cmd.add("diff");
        cmd.add(detectRenames ? "-M35%" : "--no-renames");
        cmd.add("-U0");
        cmd.add(rangeSpec);
        if (pathspec != null && !pathspec.isBlank()) {
            cmd.add("--");
            cmd.add(pathspec);
        }
        GitResult r = runList(repoRoot, 15_000L, cmd);
        if (r.exitCode() != 0) {
            throw new IOException("git diff fallo: " + r.stderr().trim());
        }
        return r.stdout();
    }

    public static List<StatusEntry> diffNameStatusRange(Path repoRoot, String rangeSpec)
            throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "-c", "core.quotepath=false",
                "diff", "--name-status", "--no-renames", "-z", rangeSpec);
        if (r.exitCode() != 0) {
            throw new IOException("git diff --name-status fallo: " + r.stderr().trim());
        }
        List<StatusEntry> entries = new ArrayList<>();
        String[] tokens = r.stdout().split("\0");
        for (int i = 0; i + 1 < tokens.length; i += 2) {
            String xy = tokens[i].trim();
            String path = normalizeRelPath(tokens[i + 1]);
            if (!xy.isEmpty() && !path.isEmpty()) {
                entries.add(new StatusEntry(xy, path, ""));
            }
        }
        return List.copyOf(entries);
    }

    public static List<StatusEntry> diffNameStatusRangeWithRenames(Path repoRoot, String rangeSpec)
            throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "-c", "core.quotepath=false",
                "diff", "--name-status", "-M35%", "-z", rangeSpec);
        if (r.exitCode() != 0) {
            throw new IOException("git diff --name-status fallo: " + r.stderr().trim());
        }
        List<StatusEntry> entries = new ArrayList<>();
        String[] tokens = r.stdout().split("\0");
        int i = 0;
        while (i + 1 < tokens.length) {
            String xy = tokens[i].trim();
            if (xy.isEmpty()) {
                i++;
                continue;
            }
            if ((xy.startsWith("R") || xy.startsWith("C")) && i + 2 < tokens.length) {
                String origPath = normalizeRelPath(tokens[i + 1]);
                String newPath = normalizeRelPath(tokens[i + 2]);
                if (!newPath.isEmpty()) {
                    entries.add(new StatusEntry(xy, newPath, origPath));
                }
                i += 3;
            } else {
                String path = normalizeRelPath(tokens[i + 1]);
                if (!path.isEmpty()) {
                    entries.add(new StatusEntry(xy, path, ""));
                }
                i += 2;
            }
        }
        return List.copyOf(entries);
    }

    /**
     * Resuelve una rama base priorizando la referencia remota (<remoto>/<rama>) sin ejecutar git fetch.
     */
    public static String resolveBaseRef(Path repoRoot, String baseBranch)
            throws IOException, InterruptedException {
        if (baseBranch == null || baseBranch.isBlank() || !isGitRepo(repoRoot)) {
            return "";
        }
        String base = baseBranch.trim();
        if (base.contains("/")) {
            return objectExists(repoRoot, base) ? base : "";
        }
        String curBranch = symbolicBranch(repoRoot);
        if (!curBranch.isBlank()) {
            GitResult cfgRemote = run(repoRoot, "git", "config", "--get", "branch." + curBranch + ".remote");
            if (cfgRemote.exitCode() == 0) {
                String rem = cfgRemote.stdout().trim();
                if (!rem.isBlank() && objectExists(repoRoot, "refs/remotes/" + rem + "/" + base)) {
                    return rem + "/" + base;
                }
            }
        }
        if (objectExists(repoRoot, "refs/remotes/origin/" + base)) {
            return "origin/" + base;
        }
        GitResult remotesRes = run(repoRoot, "git", "remote");
        if (remotesRes.exitCode() == 0 && !remotesRes.stdout().isBlank()) {
            for (String rem : remotesRes.stdout().split("\\R")) {
                String r = rem.trim();
                if (!r.isEmpty() && objectExists(repoRoot, "refs/remotes/" + r + "/" + base)) {
                    return r + "/" + base;
                }
            }
        }
        if (objectExists(repoRoot, "refs/heads/" + base) || objectExists(repoRoot, base)) {
            return base;
        }
        return "";
    }

    public static String mergeBase(Path repoRoot, String refA, String refB)
            throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "merge-base", refA, refB);
        return r.exitCode() == 0 ? r.stdout().trim() : "";
    }

    public static java.util.Optional<String> showFileAtRef(Path repoRoot, String ref, String relPath)
            throws IOException, InterruptedException {
        if (ref == null || ref.isBlank() || relPath == null || relPath.isBlank()) {
            return java.util.Optional.empty();
        }
        GitResult r = run(repoRoot, "git", "show", ref + ":" + relPath);
        if (r.exitCode() != 0) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(r.stdout());
    }

    /** El contenido exacto de un fichero en una referencia (git cat-file blob), sin pasar por el disco. Vacío si git no lo da o pasa de maxBytes. */
    public static java.util.Optional<byte[]> blobAtRef(Path repoRoot, String ref, String relPath, int maxBytes)
            throws IOException, InterruptedException {
        if (ref == null || ref.isBlank() || relPath == null || relPath.isBlank()) {
            return java.util.Optional.empty();
        }
        Path tmp = Files.createTempFile("idefalso-blob", ".bin");
        try {
            ExternalProcess.Result r = ExternalProcess.run(new ExternalProcess.Options(
                    List.of("git", "cat-file", "blob", ref + ":" + relPath), repoRoot, null, null, tmp, null,
                    1024, 15_000L), null);
            if (r.timedOut() || r.exitCode() != 0 || Files.size(tmp) > maxBytes) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(Files.readAllBytes(tmp));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * El diff de un rango (5 líneas de contexto y renombrados) escrito en out, igual para todos: sin color, sin diff
     * externo ni textconv, con los prefijos a/ y b/, sin quitar la línea de contexto vacía y sin tocar los submódulos.
     * La configuración de git de quien lo lee no cambia el texto. Falso si pasa de maxBytes (el fichero queda en out).
     */
    public static boolean diffToFile(Path repoRoot, String rangeSpec, Path out, long maxBytes)
            throws IOException, InterruptedException {
        ExternalProcess.Result r = ExternalProcess.run(new ExternalProcess.Options(
                List.of("git", "--no-pager", "-c", "core.quotepath=false", "-c", "diff.noprefix=false",
                        "-c", "diff.mnemonicPrefix=false", "-c", "diff.suppressBlankEmpty=false", "diff", "--no-color",
                        "--no-ext-diff", "--no-textconv", "--submodule=short", "--src-prefix=a/", "--dst-prefix=b/",
                        "-M35%", "-U5", rangeSpec),
                repoRoot, null, null, out, null, 8192, 60_000L), null);
        if (r.timedOut() || r.exitCode() != 0) {
            throw new IOException("git diff fallo: " + r.stderr().trim());
        }
        return Files.size(out) <= maxBytes;
    }

    /** La referencia simbólica de HEAD (refs/heads/rama), o vacío con HEAD suelta. */
    public static String headSymbolicRef(Path repoRoot) throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "symbolic-ref", "-q", "HEAD");
        return r.exitCode() == 0 ? r.stdout().trim() : "";
    }

    /** El sha al que apunta una referencia completa (refs/heads/main), o vacío si no existe. */
    public static String refValue(Path repoRoot, String fullRef) throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "rev-parse", "--verify", "-q", fullRef);
        return r.exitCode() == 0 ? r.stdout().trim() : "";
    }

    /**
     * El estado del árbol como lo ve el usuario: lo que cambia y lo que no sigue git, con las carpetas nuevas enteras y sin
     * los ignorados, pase lo que pase con status.showUntrackedFiles.
     */
    public static String statusSinIgnorados(Path repoRoot) throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "-c", "core.quotepath=false", "-c", "status.showUntrackedFiles=normal",
                "status", "--porcelain=v1", "-z", "-unormal", "--ignored=no");
        if (r.exitCode() != 0) {
            throw new IOException("git status fallo: " + r.stderr().trim());
        }
        return r.stdout();
    }

    /**
     * La config del repo (.git/config) como lista «clave=valor», ordenada. Sin lo que un push deja al subir una rama por
     * primera vez (branch.*.remote y branch.*.merge). Los valores se quedan: son lo que hay que comparar.
     */
    public static List<String> localConfigEntries(Path repoRoot) throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "config", "--local", "--list", "-z");
        if (r.exitCode() != 0) {
            return List.of();
        }
        TreeSet<String> out = new TreeSet<>();
        for (String entry : r.stdout().split("\0")) {
            int nl = entry.indexOf('\n');
            String key = nl < 0 ? entry : entry.substring(0, nl);
            if (key.isEmpty() || (key.startsWith("branch.") && (key.endsWith(".remote") || key.endsWith(".merge")))) {
                continue;
            }
            out.add(key + "=" + (nl < 0 ? "" : entry.substring(nl + 1)));
        }
        return List.copyOf(out);
    }

    /** Los ganchos de .git/hooks (sin los .sample): «nombre huella» de cada fichero, ordenados. */
    public static List<String> hooksDigest(Path repoRoot) throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "rev-parse", "--git-common-dir");
        if (r.exitCode() != 0) {
            return List.of();
        }
        Path dir = repoRoot.resolve(r.stdout().trim()).resolve("hooks");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        TreeSet<String> out = new TreeSet<>();
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String name = f.getFileName().toString();
                if (Files.isRegularFile(f) && !name.endsWith(".sample")) {
                    out.add(name + " " + sha256Hex(Files.readAllBytes(f)));
                }
            }
        }
        return List.copyOf(out);
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Los asuntos de los commits de un rango, del más viejo al más nuevo, hasta max. */
    public static List<String> commitSubjects(Path repoRoot, String rangeSpec, int max)
            throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "log", "--reverse", "--max-count=" + max, "--format=%s", rangeSpec);
        if (r.exitCode() != 0) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String line : r.stdout().split("\\R")) {
            if (!line.isBlank()) {
                out.add(line.trim());
            }
        }
        return List.copyOf(out);
    }

    public static int commitCount(Path repoRoot, String rangeSpec) throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "rev-list", "--count", rangeSpec);
        try {
            return r.exitCode() == 0 ? Integer.parseInt(r.stdout().trim()) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static String branchRemote(Path repoRoot, String branch) throws IOException, InterruptedException {
        if (branch == null || branch.isBlank()) {
            return "";
        }
        GitResult r = run(repoRoot, "git", "config", "--get", "branch." + branch.trim() + ".remote");
        return r.exitCode() == 0 ? r.stdout().trim() : "";
    }

    public static String remoteTrackingRefForBranch(Path repoRoot, String branch)
            throws IOException, InterruptedException {
        if (branch == null || branch.isBlank()) {
            return "";
        }
        String b = branch.trim();
        GitResult mergeRes = run(repoRoot, "git", "config", "--get", "branch." + b + ".merge");
        String merge = mergeRes.exitCode() == 0 ? mergeRes.stdout().trim() : "";
        if (!merge.isEmpty() && (merge.equals("refs/heads/" + b) || merge.endsWith("/" + b))) {
            GitResult upRes = run(repoRoot, "git", "rev-parse", "--verify", "--symbolic-full-name", "@{u}");
            if (upRes.exitCode() == 0) {
                String upstream = upRes.stdout().trim();
                if (!upstream.isEmpty() && objectExists(repoRoot, upstream)) {
                    return upstream;
                }
            }
        }
        String trackedRemote = branchRemote(repoRoot, b);
        if (!trackedRemote.isBlank()) {
            String candidate = "refs/remotes/" + trackedRemote + "/" + b;
            if (objectExists(repoRoot, candidate)) {
                return candidate;
            }
        }
        for (String remote : listRemotes(repoRoot)) {
            String candidate = "refs/remotes/" + remote + "/" + b;
            if (objectExists(repoRoot, candidate)) {
                return candidate;
            }
        }
        return "";
    }

    /**
     * La copia local de la rama en el remoto (refs/remotes/&lt;remoto&gt;/&lt;rama&gt;), o vacio si no se ha subido.
     */
    public static String remoteBranchRef(Path repoRoot, String remote, String branch)
            throws IOException, InterruptedException {
        if (remote == null || remote.isBlank() || branch == null || branch.isBlank()) {
            return "";
        }
        String ref = "refs/remotes/" + remote.trim() + "/" + branch.trim();
        return objectExists(repoRoot, ref) ? ref : "";
    }

    public static int commitsAheadOf(Path repoRoot, String remoteRef)
            throws IOException, InterruptedException {
        if (remoteRef == null || remoteRef.isBlank() || !objectExists(repoRoot, remoteRef)) {
            return -1;
        }
        GitResult res = run(repoRoot, "git", "rev-list", "--count", remoteRef + "..HEAD");
        if (res.exitCode() != 0 || res.stdout().isBlank()) {
            return -1;
        }
        try {
            return Integer.parseInt(res.stdout().trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static List<String> listRemotes(Path repoRoot) throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "remote");
        if (r.exitCode() != 0 || r.stdout().isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String line : r.stdout().split("\\R")) {
            String t = line.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return List.copyOf(out);
    }

    /**
     * La rama por defecto de cada remoto, si git la conoce (refs/remotes/<remoto>/HEAD). Sin ese ref no devuelve nada
     * de ese remoto: no hace red ni lo adivina.
     */
    public static Set<String> remoteDefaultBranches(Path repoRoot) throws IOException, InterruptedException {
        Set<String> out = new LinkedHashSet<>();
        for (String remote : listRemotes(repoRoot)) {
            GitResult r = run(repoRoot, "git", "symbolic-ref", "-q", "refs/remotes/" + remote + "/HEAD");
            String prefix = "refs/remotes/" + remote + "/";
            String ref = r.exitCode() == 0 ? r.stdout().trim() : "";
            if (ref.startsWith(prefix) && ref.length() > prefix.length()) {
                out.add(ref.substring(prefix.length()));
            }
        }
        return Set.copyOf(out);
    }

    public static List<String> commitsToPush(Path repoRoot, String baseRef)
            throws IOException, InterruptedException {
        String range = (baseRef != null && !baseRef.isBlank() && objectExists(repoRoot, baseRef))
                ? baseRef + "..HEAD"
                : "-n 10 HEAD";
        GitResult r = baseRef != null && !baseRef.isBlank() && objectExists(repoRoot, baseRef)
                ? run(repoRoot, "git", "log", "--oneline", "--no-decorate", range)
                : run(repoRoot, "git", "log", "--oneline", "--no-decorate", "-n", "10", "HEAD");
        if (r.exitCode() != 0 || r.stdout().isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String line : r.stdout().split("\\R")) {
            String t = line.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return List.copyOf(out);
    }

    public static GitResult addFilesAndCommit(Path repoRoot, String message, List<String> files)
            throws IOException, InterruptedException {
        // Un fichero que ya no esta en disco (borrado, git rm, mitad vieja de un git mv) no se anade:
        // git add rechaza una ruta que no esta en el arbol ni en el indice, y el commit con ruta recoge el borrado.
        List<String> present = files.stream()
                .filter(f -> Files.exists(repoRoot.resolve(f), LinkOption.NOFOLLOW_LINKS))
                .toList();
        if (!present.isEmpty()) {
            List<String> addCmd = new ArrayList<>();
            addCmd.add("git");
            addCmd.add("--literal-pathspecs");
            addCmd.add("add");
            addCmd.add("--");
            addCmd.addAll(present);
            GitResult addRes = runList(repoRoot, 15_000L, addCmd);
            if (addRes.exitCode() != 0) {
                return addRes;
            }
        }
        List<String> commitCmd = new ArrayList<>();
        commitCmd.add("git");
        commitCmd.add("--literal-pathspecs");
        commitCmd.add("commit");
        commitCmd.add("-m");
        commitCmd.add(message);
        commitCmd.add("--");
        commitCmd.addAll(files);
        return runList(repoRoot, 30_000L, commitCmd);
    }

    /**
     * Lee el nombre de la rama desde .git/HEAD sin invocar el ejecutable git.
     */
    public static String readBranchFromDotGitHead(Path repoRoot) {
        if (repoRoot == null) {
            return "";
        }
        try {
            Path dotGit = repoRoot.resolve(".git");
            Path gitDir = dotGit;
            if (Files.isRegularFile(dotGit)) {
                String content = Files.readString(dotGit, StandardCharsets.UTF_8).trim();
                if (content.startsWith("gitdir:")) {
                    Path p = Path.of(content.substring("gitdir:".length()).trim());
                    gitDir = p.isAbsolute() ? p : repoRoot.resolve(p).normalize();
                }
            }
            Path headFile = gitDir.resolve("HEAD");
            if (!Files.isRegularFile(headFile)) {
                return "";
            }
            String head = Files.readString(headFile, StandardCharsets.UTF_8).trim();
            String prefix = "ref: refs/heads/";
            return head.startsWith(prefix) ? head.substring(prefix.length()).trim() : "";
        } catch (IOException e) {
            return "";
        }
    }

    /** Lo que se dice cuando el HEAD no apunta a ninguna rama: el push, la PR en borrador y el prepush dicen lo mismo. */
    public static final String HEAD_SUELTO = "HEAD suelto (detached): no hay ninguna rama que subir."
            + " Crea o elige una rama (git switch -c <nombre>) y vuelve a hacer push.";

    /** El HEAD apunta a un commit y no a una rama (git checkout --detach, o un checkout de una etiqueta). */
    public static boolean isDetachedHead(Path repoRoot) throws IOException, InterruptedException {
        return isGitRepo(repoRoot) && run(repoRoot, "git", "symbolic-ref", "-q", "HEAD").exitCode() == 1;
    }

    /**
     * Referencia completa a la que sube un push de la rama: no depende de push.default, de remote.*.push ni del upstream.
     */
    public static String pushDestination(String branch) {
        return BRANCH_REF_PREFIX + branch.trim();
    }

    /**
     * Push seguro sin --force ni --force-with-lease y con GIT_TERMINAL_PROMPT=0. Lleva origen y destino completos
     * (refs/heads/rama:refs/heads/rama, sin '+'), asi que git no consulta la configuracion para decidir adonde va.
     */
    public static GitResult pushBranch(Path repoRoot, String remote, String branch)
            throws IOException, InterruptedException {
        if (remote == null || remote.isBlank() || remote.trim().startsWith("-")) {
            throw new IllegalArgumentException("Remoto inválido para push: " + remote);
        }
        if (branch == null || branch.isBlank() || branch.trim().startsWith("-")) {
            throw new IllegalArgumentException("Rama inválida para push: " + branch);
        }
        String ref = pushDestination(branch);
        List<String> cmd = List.of("git", "push", "-u", remote.trim(), ref + ":" + ref);
        ExternalProcess.Result r = ExternalProcess.run(new ExternalProcess.Options(
                cmd,
                repoRoot,
                env -> env.put("GIT_TERMINAL_PROMPT", "0"),
                null,
                null,
                null,
                ExternalProcess.DEFAULT_MAX_MEMORY_BYTES,
                60_000L), null);
        return new GitResult(r.exitCode(), r.stdout(), r.stderr());
    }

    public static List<String> changedFilesRange(Path repoRoot, String rangeSpec)
            throws IOException, InterruptedException {
        GitResult r = run(repoRoot, "git", "-c", "core.quotepath=false",
                "diff", "--name-only", "--no-renames", "-z", rangeSpec);
        if (r.exitCode() != 0) {
            return List.of();
        }
        List<String> files = new ArrayList<>();
        for (String tok : r.stdout().split("\0")) {
            String norm = normalizeRelPath(tok);
            if (!norm.isEmpty()) {
                files.add(norm);
            }
        }
        return List.copyOf(files);
    }

    public static boolean hasOwnCommits(Path repoRoot, String baseBranch) {
        try {
            if (baseBranch != null && !baseBranch.isBlank() && objectExists(repoRoot, baseBranch)) {
                GitResult r = run(repoRoot, "git", "rev-list", "--count", baseBranch + "..HEAD");
                if (r.exitCode() == 0 && !r.stdout().isBlank()) {
                    return Integer.parseInt(r.stdout().trim()) > 0;
                }
                return false;
            }
            return objectExists(repoRoot, "HEAD");
        } catch (IOException | InterruptedException | NumberFormatException ignored) {
            if (ignored instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
        return false;
    }

    public static String firstCommitSubject(Path repoRoot, String baseBranch) {
        try {
            if (baseBranch != null && !baseBranch.isBlank() && objectExists(repoRoot, baseBranch)) {
                GitResult r = run(repoRoot, "git", "log", baseBranch + "..HEAD", "--reverse", "--format=%s");
                if (r.exitCode() == 0 && !r.stdout().isBlank()) {
                    for (String line : r.stdout().split("\\R")) {
                        if (!line.isBlank()) {
                            return line.trim();
                        }
                    }
                }
                return "";
            }
            GitResult head = run(repoRoot, "git", "log", "-1", "--format=%s", "HEAD");
            if (head.exitCode() == 0 && !head.stdout().isBlank()) {
                return head.stdout().trim();
            }
        } catch (IOException | InterruptedException ignored) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
        }
        return "";
    }

    public void removeWorktreeForce(Path repoDir, Path worktreeDir) {
        if (worktreeDir == null) {
            return;
        }
        Path absWt = worktreeDir.toAbsolutePath().normalize();
        try {
            GitResult r = runWithTimeout(repoDir, 30_000L,
                    "git", "worktree", "remove", "--force", absWt.toString());
            if (r.exitCode() == 0 && !Files.exists(absWt)) {
                return;
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
        deleteTreeQuietly(absWt);
        try {
            runWithTimeout(repoDir, 15_000L, "git", "worktree", "prune");
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static void deleteTreeQuietly(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    private static Path resolveGitDir(Path repoDir) throws IOException {
        Path dotGit = repoDir.resolve(".git");
        if (Files.isDirectory(dotGit)) {
            return dotGit;
        }
        if (Files.isRegularFile(dotGit)) {
            String firstLine = Files.readString(dotGit, StandardCharsets.UTF_8).trim();
            if (firstLine.startsWith("gitdir:")) {
                Path target = Path.of(firstLine.substring("gitdir:".length()).trim());
                return target.isAbsolute() ? target : repoDir.resolve(target).normalize();
            }
        }
        throw new IllegalArgumentException("El repositorio no tiene directorio .git: " + repoDir);
    }

    private static GitResult run(Path workingDir, String... command) throws IOException, InterruptedException {
        return runWithTimeout(workingDir, 15_000L, command);
    }

    private static GitResult runWithTimeout(Path workingDir, long timeoutMs, String... command)
            throws IOException, InterruptedException {
        return runList(workingDir, timeoutMs, List.of(command));
    }

    private static GitResult runList(Path workingDir, long timeoutMs, List<String> command)
            throws IOException, InterruptedException {
        ExternalProcess.Result res = ExternalProcess.run(command, workingDir, timeoutMs);
        if (res.timedOut()) {
            throw new IOException("Timeout ejecutando " + String.join(" ", command));
        }
        return new GitResult(res.exitCode(), res.stdout(), res.stderr());
    }
}
