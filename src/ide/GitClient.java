package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

public final class GitClient {

    private record GitResult(int exitCode, String stdout, String stderr) {}

    public String currentBranch(Path repoDir) {
        try {
            GitResult r = run(repoDir, "git", "rev-parse", "--abbrev-ref", "HEAD");
            if (r.exitCode() == 0) {
                String branch = r.stdout().trim();
                if (!branch.isEmpty() && !"HEAD".equals(branch)) {
                    return branch;
                }
            }
            GitResult sym = run(repoDir, "git", "symbolic-ref", "--short", "HEAD");
            if (sym.exitCode() == 0 && !sym.stdout().isBlank()) {
                return sym.stdout().trim();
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

    private static void deleteTreeQuietly(Path root) {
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
