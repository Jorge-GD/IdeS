package ide;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * Gestiona fotos persistentes del repositorio en IDEFALSO_HOME/repos/<id>/fotos/<fotoId>/
 * antes de ejecutar el agente con --write, y el descarte o aceptacion posterior.
 */
public final class FotoStore {

    private static final int MAX_KEPT_FOTOS = 5;
    private static final DateTimeFormatter FOTO_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC);
    private static final AtomicLong SEQ = new AtomicLong();

    public static class FotoException extends RuntimeException {
        public FotoException(String message) {
            super(message);
        }
    }

    public static final class NoFotoException extends FotoException {
        public NoFotoException(String message) {
            super(message);
        }
    }

    public static final class HeadChangedException extends FotoException {
        public HeadChangedException(String message) {
            super(message);
        }
    }

    public record CaptureOutcome(
            boolean gitRepo,
            boolean captured,
            String fotoId,
            int fileCount,
            String warning) {
        public static CaptureOutcome notGitRepo() {
            return new CaptureOutcome(false, false, "", 0,
                    "Aviso: el repositorio no usa Git; no se ha guardado foto previa.");
        }
    }

    public record FotoMeta(
            String id,
            String repoId,
            String head,
            String createdAt,
            String runId,
            String indexRef,
            String indexTree,
            int fileCount,
            boolean active,
            String statusZ,
            Set<String> acceptedPaths,
            Path dir) {

        public Path ficherosDir() {
            return dir.resolve("ficheros");
        }
    }

    public record DiscardResult(
            List<String> restoredPaths,
            List<String> deletedPaths,
            List<String> affectedPaths,
            boolean fotoStillActive,
            String message) {}

    private record SizedFile(String path, long size) {}

    private final AppConfig config;

    public FotoStore(AppConfig config) {
        this.config = config;
    }

    public CaptureOutcome capture(RepoConfig repo, String runId) throws IOException, InterruptedException {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            return CaptureOutcome.notGitRepo();
        }
        Path root = repo.path().toRealPath();
        List<GitClient.StatusEntry> entries = GitClient.statusEntries(root);
        if (GitClient.hasUnmergedConflicts(entries)) {
            throw new FotoException(
                    "Hay conflictos sin resolver en el indice Git. Resuelvelos antes de ejecutar --write.");
        }

        List<SizedFile> toCopy = new ArrayList<>();
        long totalBytes = 0L;
        for (GitClient.StatusEntry entry : entries) {
            Path file = root.resolve(entry.path());
            if (Files.isRegularFile(file)) {
                long size = Files.size(file);
                totalBytes += size;
                toCopy.add(new SizedFile(entry.path(), size));
            }
        }
        if (totalBytes > config.fotoMaxBytes()) {
            toCopy.sort(Comparator.comparingLong(SizedFile::size).reversed().thenComparing(SizedFile::path));
            StringBuilder names = new StringBuilder();
            int limit = Math.min(5, toCopy.size());
            for (int i = 0; i < limit; i++) {
                if (i > 0) {
                    names.append(", ");
                }
                SizedFile sf = toCopy.get(i);
                names.append(sf.path()).append(" (").append(sf.size()).append(" B)");
            }
            throw new FotoException("La foto supera el cupo de " + config.fotoMaxBytes()
                    + " bytes (" + totalBytes + " B). Ficheros mas grandes: " + names);
        }

        FotoMeta prevActive = latestActive(repo);
        String warning = prevActive != null
                ? "Había cambios sin decidir de la foto " + prevActive.id() + ". Descartar ya solo deshace esta ejecución"
                : "";

        String fotoId = FOTO_TS.format(Instant.now()) + "-" + String.format("%04d", SEQ.incrementAndGet());
        String headSha = GitClient.headSha(root);
        String indexTree = GitClient.writeTree(root);
        String indexCommit = GitClient.commitTree(root, indexTree, headSha, "IdeFalso foto " + fotoId);
        String indexRef = "refs/idefalso/fotos/" + fotoId;
        GitClient.updateRef(root, indexRef, indexCommit);
        String statusZ = GitClient.statusPorcelainZ(root);

        Path fotosRoot = config.fotosDir(repo.id());
        Files.createDirectories(fotosRoot);
        Path fotoDir = fotosRoot.resolve(fotoId);
        Path ficherosDir = fotoDir.resolve("ficheros");
        Files.createDirectories(ficherosDir);

        for (SizedFile sf : toCopy) {
            Path src = root.resolve(sf.path());
            Path dst = ficherosDir.resolve(sf.path());
            if (dst.getParent() != null) {
                Files.createDirectories(dst.getParent());
            }
            Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
        }

        FotoMeta meta = new FotoMeta(
                fotoId,
                repo.id(),
                headSha,
                Instant.now().toString(),
                runId == null ? "" : runId,
                indexRef,
                indexTree,
                toCopy.size(),
                true,
                statusZ,
                Set.of(),
                fotoDir);
        writeMeta(meta);
        pruneOldFotos(fotosRoot, root);
        return new CaptureOutcome(true, true, fotoId, toCopy.size(), warning);
    }

    public FotoMeta latestActive(RepoConfig repo) throws IOException {
        if (repo == null) {
            return null;
        }
        Path fotosRoot = config.fotosDir(repo.id());
        if (!Files.isDirectory(fotosRoot)) {
            return null;
        }
        List<Path> dirs;
        try (Stream<Path> s = Files.list(fotosRoot)) {
            dirs = s.filter(Files::isDirectory)
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .toList();
        }
        for (Path dir : dirs) {
            Path propsFile = dir.resolve("foto.properties");
            if (!Files.isRegularFile(propsFile)) {
                continue;
            }
            FotoMeta meta = readMeta(repo.id(), dir, propsFile);
            if (meta.active()) {
                return meta;
            }
            return null;
        }
        return null;
    }

    public Set<String> computeDeltaPaths(RepoConfig repo, FotoMeta foto) throws IOException, InterruptedException {
        if (repo == null || foto == null) {
            return Set.of();
        }
        Path root = repo.path().toRealPath();
        Map<String, String> fotoStatus = parseStatusZMap(foto.statusZ());
        Map<String, GitClient.TreeEntry> fotoIndex = GitClient.lsTreeAll(root, foto.indexTree());
        List<GitClient.StatusEntry> currentEntries = GitClient.statusEntries(root);
        Map<String, String> currentStatus = new LinkedHashMap<>();
        for (GitClient.StatusEntry e : currentEntries) {
            currentStatus.put(e.path(), e.xy());
        }

        Set<String> candidates = new LinkedHashSet<>();
        candidates.addAll(currentStatus.keySet());
        candidates.addAll(fotoStatus.keySet());

        Set<String> delta = new LinkedHashSet<>();
        for (String p : candidates) {
            if (foto.acceptedPaths().contains(p)) {
                continue;
            }
            if (hasChangedSinceFoto(root, foto, fotoStatus, fotoIndex, currentStatus, p)) {
                delta.add(p);
            }
        }
        return delta;
    }

    public FotoMeta accept(RepoConfig repo, String rawPath) throws IOException, InterruptedException {
        FotoMeta foto = latestActive(repo);
        if (foto == null) {
            return null;
        }
        if (rawPath == null || rawPath.isBlank()) {
            FotoMeta closed = withAcceptedAndActive(foto, foto.acceptedPaths(), false);
            writeMeta(closed);
            return closed;
        }
        String rel = normalizeRel(rawPath);
        Set<String> nextAccepted = new LinkedHashSet<>(foto.acceptedPaths());
        nextAccepted.add(rel);
        FotoMeta updated = withAcceptedAndActive(foto, nextAccepted, true);
        boolean stillHasDelta = !computeDeltaPaths(repo, updated).isEmpty();
        if (!stillHasDelta) {
            updated = withAcceptedAndActive(updated, nextAccepted, false);
        }
        writeMeta(updated);
        return updated;
    }

    public DiscardResult discard(RepoConfig repo, String relPathOrEmpty) throws IOException, InterruptedException {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            throw new NoFotoException("El repositorio no usa Git o no tiene foto activa.");
        }
        FotoMeta foto = latestActive(repo);
        if (foto == null) {
            throw new NoFotoException("No hay foto activa para descartar.");
        }
        Path root = repo.path().toRealPath();
        String currentHead = GitClient.headSha(root);
        if (!currentHead.equals(foto.head())) {
            throw new HeadChangedException("HEAD cambio tras la foto (foto=" + foto.head()
                    + ", actual=" + currentHead + "). Para volver: git reset --soft " + foto.head());
        }

        Map<String, String> fotoStatus = parseStatusZMap(foto.statusZ());
        Map<String, GitClient.TreeEntry> fotoIndex = GitClient.lsTreeAll(root, foto.indexTree());
        Set<String> delta = computeDeltaPaths(repo, foto);

        List<String> targets;
        if (relPathOrEmpty != null && !relPathOrEmpty.isBlank()) {
            String raw = relPathOrEmpty.trim();
            if (Path.of(raw).isAbsolute() || hasParentTraversal(raw)) {
                throw new FotoException("Ruta fuera del repositorio no permitida: " + relPathOrEmpty);
            }
            String normalized = normalizeRel(raw);
            if (normalized.isEmpty() || !delta.contains(normalized)) {
                throw new FotoException("La ruta '" + normalized + "' no tiene cambios pendientes en la foto activa.");
            }
            targets = List.of(normalized);
        } else {
            targets = new ArrayList<>(delta);
        }

        List<String> restored = new ArrayList<>();
        List<String> deleted = new ArrayList<>();
        List<String> affected = new ArrayList<>();

        for (String p : targets) {
            Path target = root.resolve(p);
            Path backup = foto.ficherosDir().resolve(p);
            String fotoXy = fotoStatus.get(p);
            boolean deletedInFoto = fotoXy != null && (fotoXy.charAt(0) == 'D' || fotoXy.charAt(1) == 'D');

            if (Files.isRegularFile(backup)) {
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.copy(backup, target, StandardCopyOption.REPLACE_EXISTING);
                restored.add(p);
            } else if (deletedInFoto) {
                if (Files.deleteIfExists(target)) {
                    pruneEmptyParents(root, target);
                    deleted.add(p);
                }
            } else if (fotoIndex.containsKey(p)) {
                String restoreErr = GitClient.restorePathFromRefOrError(root, foto.indexTree(), p);
                if (!restoreErr.isEmpty()) {
                    throw new FotoException("No se pudo restaurar '" + p + "': " + restoreErr);
                }
                restored.add(p);
            } else {
                if (Files.deleteIfExists(target)) {
                    pruneEmptyParents(root, target);
                    deleted.add(p);
                }
            }

            GitClient.TreeEntry te = fotoIndex.get(p);
            if (te != null) {
                String idxErr = GitClient.updateIndexCacheInfoOrError(root, te.mode(), te.sha(), p);
                if (!idxErr.isEmpty()) {
                    throw new FotoException("No se pudo restaurar el indice para '" + p + "': " + idxErr);
                }
            } else {
                String rmErr = GitClient.removeFromIndexOrError(root, p);
                if (!rmErr.isEmpty()) {
                    throw new FotoException("No se pudo limpiar el indice para '" + p + "': " + rmErr);
                }
            }
            affected.add(p);
        }

        Set<String> nextAccepted = new LinkedHashSet<>(foto.acceptedPaths());
        if (relPathOrEmpty != null && !relPathOrEmpty.isBlank()) {
            nextAccepted.remove(normalizeRel(relPathOrEmpty));
        }
        boolean stillActive = relPathOrEmpty != null && !relPathOrEmpty.isBlank()
                && !computeDeltaPaths(repo, withAcceptedAndActive(foto, nextAccepted, true)).isEmpty();
        writeMeta(withAcceptedAndActive(foto, nextAccepted, stillActive));

        String msg = "Restaurados: " + restored.size() + ", borrados: " + deleted.size() + ".";
        return new DiscardResult(List.copyOf(restored), List.copyOf(deleted), List.copyOf(affected), stillActive, msg);
    }

    private static boolean hasParentTraversal(String raw) {
        String slash = raw.replace('\\', '/');
        for (String seg : slash.split("/")) {
            if ("..".equals(seg)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasChangedSinceFoto(
            Path root,
            FotoMeta foto,
            Map<String, String> fotoStatus,
            Map<String, GitClient.TreeEntry> fotoIndex,
            Map<String, String> currentStatus,
            String path) throws IOException {
        String oldXy = fotoStatus.get(path);
        String curXy = currentStatus.get(path);
        if (oldXy == null && curXy == null) {
            return false;
        }
        if ((oldXy == null) != (curXy == null)) {
            return true;
        }
        if (!oldXy.equals(curXy)) {
            return true;
        }
        Path backup = foto.ficherosDir().resolve(path);
        Path current = root.resolve(path);
        if (Files.isRegularFile(backup) && Files.isRegularFile(current)) {
            return !java.util.Arrays.equals(Files.readAllBytes(backup), Files.readAllBytes(current));
        }
        if (Files.exists(backup) != Files.exists(current)) {
            return true;
        }
        return !fotoIndex.containsKey(path) && curXy != null;
    }

    static Map<String, String> parseStatusZMap(String statusZ) {
        Map<String, String> map = new LinkedHashMap<>();
        if (statusZ == null || statusZ.isEmpty()) {
            return map;
        }
        String[] parts = statusZ.split("\0");
        for (int i = 0; i < parts.length; i++) {
            String tok = parts[i];
            if (tok.length() < 4 || tok.charAt(2) != ' ') {
                continue;
            }
            String xy = tok.substring(0, 2);
            String path = normalizeRel(tok.substring(3));
            if ((xy.charAt(0) == 'R' || xy.charAt(0) == 'C' || xy.charAt(1) == 'R' || xy.charAt(1) == 'C')
                    && i + 1 < parts.length) {
                i++;
            }
            if (!path.isEmpty()) {
                map.put(path, xy);
            }
        }
        return map;
    }

    private static FotoMeta withAcceptedAndActive(FotoMeta foto, Set<String> accepted, boolean active) {
        return new FotoMeta(
                foto.id(),
                foto.repoId(),
                foto.head(),
                foto.createdAt(),
                foto.runId(),
                foto.indexRef(),
                foto.indexTree(),
                foto.fileCount(),
                active,
                foto.statusZ(),
                Set.copyOf(accepted),
                foto.dir());
    }

    private static void writeMeta(FotoMeta meta) throws IOException {
        Properties props = new Properties();
        props.setProperty("id", meta.id());
        props.setProperty("head", meta.head());
        props.setProperty("createdAt", meta.createdAt());
        props.setProperty("runId", meta.runId());
        props.setProperty("indexRef", meta.indexRef());
        props.setProperty("indexTree", meta.indexTree());
        props.setProperty("fileCount", Integer.toString(meta.fileCount()));
        props.setProperty("active", Boolean.toString(meta.active()));
        props.setProperty("statusZBase64", Base64.getEncoder().encodeToString(
                meta.statusZ().getBytes(StandardCharsets.UTF_8)));
        List<String> acc = new ArrayList<>(meta.acceptedPaths());
        props.setProperty("accepted.count", Integer.toString(acc.size()));
        for (int i = 0; i < acc.size(); i++) {
            props.setProperty("accepted." + i, acc.get(i));
        }
        StringWriter sw = new StringWriter();
        props.store(sw, "IdeFalso foto");
        Path target = meta.dir().resolve("foto.properties");
        Files.writeString(target, sw.toString(), StandardCharsets.UTF_8);
    }

    private static FotoMeta readMeta(String repoId, Path dir, Path propsFile) throws IOException {
        Properties props = new Properties();
        props.load(new StringReader(Files.readString(propsFile, StandardCharsets.UTF_8)));
        int accCount = Integer.parseInt(props.getProperty("accepted.count", "0"));
        Set<String> accepted = new LinkedHashSet<>();
        for (int i = 0; i < accCount; i++) {
            String v = props.getProperty("accepted." + i, "");
            if (!v.isBlank()) {
                accepted.add(v);
            }
        }
        String b64 = props.getProperty("statusZBase64", "");
        String statusZ = b64.isEmpty()
                ? ""
                : new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        return new FotoMeta(
                props.getProperty("id", dir.getFileName().toString()),
                repoId,
                props.getProperty("head", ""),
                props.getProperty("createdAt", ""),
                props.getProperty("runId", ""),
                props.getProperty("indexRef", ""),
                props.getProperty("indexTree", ""),
                Integer.parseInt(props.getProperty("fileCount", "0")),
                Boolean.parseBoolean(props.getProperty("active", "false")),
                statusZ,
                Set.copyOf(accepted),
                dir);
    }

    private static void pruneOldFotos(Path fotosRoot, Path repoRoot) throws IOException {
        List<Path> dirs;
        try (Stream<Path> s = Files.list(fotosRoot)) {
            dirs = s.filter(Files::isDirectory)
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .toList();
        }
        for (int i = MAX_KEPT_FOTOS; i < dirs.size(); i++) {
            Path oldDir = dirs.get(i);
            Path propsFile = oldDir.resolve("foto.properties");
            if (Files.isRegularFile(propsFile)) {
                try {
                    FotoMeta old = readMeta("", oldDir, propsFile);
                    GitClient.deleteRef(repoRoot, old.indexRef());
                } catch (Exception ignored) {
                }
            }
            GitClient.deleteTreeQuietly(oldDir);
        }
    }

    private static void pruneEmptyParents(Path repoRoot, Path target) throws IOException {
        Path normRoot = repoRoot.toAbsolutePath().normalize();
        Path cur = target.toAbsolutePath().normalize().getParent();
        while (cur != null && !cur.equals(normRoot) && cur.startsWith(normRoot)) {
            try (Stream<Path> children = Files.list(cur)) {
                if (children.findAny().isPresent()) {
                    break;
                }
            }
            Files.deleteIfExists(cur);
            cur = cur.getParent();
        }
    }

    private static String normalizeRel(String raw) {
        String s = raw == null ? "" : raw.replace('\\', '/').trim();
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        return s;
    }
}
