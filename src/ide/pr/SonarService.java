package ide.pr;

import ide.AppConfig;
import ide.ExternalProcess;
import ide.GitClient;
import ide.RepoConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Carga un informe Sonar (.xlsx), filtra, agrupa por fichero y familia, y comprueba si esta viejo.
 */
public final class SonarService {

    private static final Pattern QUOTED_TOKEN = Pattern.compile("['\"]([A-Za-z_][A-Za-z0-9_.$]{1,60})['\"]");
    private static final Pattern DOC_PUBLIC = Pattern.compile("^Document this public\\b");
    private static final Pattern DOC_RETURN = Pattern.compile("^Document this method return value\\b");
    private static final Pattern DOC_PARAMS = Pattern.compile("^Document the parameter\\(s\\):(.+)$");
    private static final Pattern DOC_THROWS = Pattern.compile("^Document this method thrown exception\\(s\\):(.+)$");
    private static final Pattern NUMBER_LITERAL = Pattern.compile("\\b\\d+\\b");

    private final AppConfig config;

    public SonarService(AppConfig config) {
        this.config = config;
    }

    public Path saveUploadAndAnalyzeTarget(RepoConfig repo, byte[] xlsxBytes) throws IOException {
        Path dir = storageDir(repo);
        Files.createDirectories(dir);
        Path target = dir.resolve("ultimo.xlsx");
        Files.write(target, xlsxBytes);
        return target;
    }

    public SonarReport uploadAndAnalyze(RepoConfig repo, byte[] xlsxBytes, String displayName)
            throws IOException, InterruptedException {
        String safeName = sanitizeDisplayName(displayName);
        Path dir = storageDir(repo);
        Files.createDirectories(dir);
        Path tmp = dir.resolve("upload-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID() + ".tmp");
        try {
            Files.write(tmp, xlsxBytes);
            SonarReport report = analyzeInternal(repo, tmp, safeName);
            Path target = dir.resolve("ultimo.xlsx");
            moveAtomically(tmp, target);
            Files.writeString(dir.resolve("ultimo.name"), safeName, StandardCharsets.UTF_8);
            return report;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public OptionalReport loadLatestIfPresent(RepoConfig repo) throws IOException, InterruptedException {
        Path dir = storageDir(repo);
        Path target = dir.resolve("ultimo.xlsx");
        if (!Files.isRegularFile(target)) {
            return new OptionalReport(false, null);
        }
        String displayName = readStoredName(dir, target);
        return new OptionalReport(true, analyzeInternal(repo, target, displayName));
    }

    public record OptionalReport(boolean loaded, SonarReport report) {}

    public SonarReport analyze(RepoConfig repo, Path xlsxPath, boolean copyToStore)
            throws IOException, InterruptedException {
        String fileName = xlsxPath.getFileName() == null
                ? "fichero.xlsx"
                : xlsxPath.getFileName().toString();
        String displayName = copyToStore ? sanitizeDisplayName(fileName) : readStoredName(storageDir(repo), xlsxPath);
        SonarReport report = analyzeInternal(repo, xlsxPath, displayName);
        if (copyToStore) {
            Path dir = storageDir(repo);
            Files.createDirectories(dir);
            Path stored = dir.resolve("ultimo.xlsx");
            if (!xlsxPath.toAbsolutePath().normalize().equals(stored.toAbsolutePath().normalize())) {
                Path tmp = dir.resolve("upload-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID() + ".tmp");
                try {
                    Files.copy(xlsxPath, tmp, StandardCopyOption.REPLACE_EXISTING);
                    moveAtomically(tmp, stored);
                } finally {
                    Files.deleteIfExists(tmp);
                }
            }
            Files.writeString(dir.resolve("ultimo.name"), displayName, StandardCharsets.UTF_8);
        }
        return report;
    }

    private SonarReport analyzeInternal(RepoConfig repo, Path xlsxPath, String displayName)
            throws IOException, InterruptedException {
        try {
            return analyzeWorkbook(repo, xlsxPath, displayName);
        } catch (OutOfMemoryError e) {
            // Entre los topes de filas y de bytes y la memoria del lanzador hay informes que no caben: se dice, sin traza
            throw new XlsxReader.InvalidXlsxException(displayName
                    + ": el informe es demasiado grande para la memoria disponible; exporta uno con menos filas.", e);
        }
    }

    private SonarReport analyzeWorkbook(RepoConfig repo, Path xlsxPath, String displayName)
            throws IOException, InterruptedException {
        Path root = repo.path().toRealPath();
        SonarConfig sCfg = SonarConfig.load(root);

        XlsxReader.WorkbookData data = XlsxReader.read(xlsxPath, sCfg, displayName);
        List<XlsxReader.RawIssue> filtered = filterIssues(data.issues(), sCfg);

        Set<String> changedAfterDate = Set.of();
        if (!data.analysisDateIso().isBlank() && GitClient.isGitRepo(root)) {
            changedAfterDate = filesChangedAfterDate(root, data.analysisDateIso());
        }

        Map<String, Integer> porTipo = new LinkedHashMap<>();
        Map<String, Integer> porGravedad = new LinkedHashMap<>();
        Map<String, CachedSource> fileCache = new HashMap<>();
        Map<String, int[]> byFileAcc = new LinkedHashMap<>();
        Map<String, int[]> byFamilyAcc = new LinkedHashMap<>();
        Set<String> reportChangedFiles = new LinkedHashSet<>();

        int filasEnCambiados = 0;
        int cuadran = 0;
        int noCuadran = 0;
        List<SonarReport.IssueRow> rows = new ArrayList<>(filtered.size());

        for (XlsxReader.RawIssue raw : filtered) {
            String sevKey = raw.severity().isEmpty() ? "(sin gravedad)" : raw.severity();
            String typeKey = raw.issueType().isEmpty() ? "(sin tipo)" : raw.issueType();
            porGravedad.merge(sevKey, 1, Integer::sum);
            porTipo.merge(typeKey, 1, Integer::sum);

            String normPath = normalizePath(raw.path());
            if (!normPath.isEmpty() && changedAfterDate.contains(normPath)) {
                reportChangedFiles.add(normPath);
                filasEnCambiados++;
            }

            String motivo = checkRow(root, normPath, raw.line(), raw.message(), fileCache);
            boolean ok = motivo.isEmpty();
            if (ok) {
                cuadran++;
            } else {
                noCuadran++;
            }

            String family = messageFamily(raw.message());
            rows.add(new SonarReport.IssueRow(
                    raw.rowNum(),
                    raw.severity(),
                    raw.issueType(),
                    raw.message(),
                    family,
                    normPath,
                    raw.line(),
                    raw.rareLine(),
                    ok,
                    ok ? "cuadra" : motivo));

            String fileKey = normPath.isEmpty() ? "(sin fichero)" : normPath;
            byFileAcc.computeIfAbsent(fileKey, k -> new int[2]);
            byFileAcc.get(fileKey)[0]++;
            if (!ok) {
                byFileAcc.get(fileKey)[1]++;
            }

            byFamilyAcc.computeIfAbsent(family, k -> new int[2]);
            byFamilyAcc.get(family)[0]++;
            if (!ok) {
                byFamilyAcc.get(family)[1]++;
            }
        }

        double pct = filtered.isEmpty() ? 0.0 : (100.0 * noCuadran) / filtered.size();
        boolean viejo = !filtered.isEmpty() && pct > sCfg.viejoPorcentaje();
        String aviso = viejo
                ? "el informe parece viejo: haz push, espera el análisis y exporta otro"
                : "";

        return new SonarReport(
                repo.id(),
                displayName,
                data.analysisDateIso(),
                data.rawDateText(),
                reportChangedFiles.size(),
                filasEnCambiados,
                data.issues().size(),
                filtered.size(),
                data.rareLineCount(),
                cuadran,
                noCuadran,
                pct,
                sCfg.viejoPorcentaje(),
                viejo,
                aviso,
                porTipo,
                porGravedad,
                data.issuesByRule(),
                List.copyOf(rows),
                toGroupList(byFileAcc),
                toGroupList(byFamilyAcc));
    }

    public static String sanitizeDisplayName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "fichero.xlsx";
        }
        String s = rawName.trim();
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) {
            s = s.substring(slash + 1);
        }
        s = s.replaceAll("[\\p{Cntrl}]", "").trim();
        if (s.isEmpty() || ".".equals(s) || "..".equals(s) || "ultimo.xlsx".equalsIgnoreCase(s)) {
            return "fichero.xlsx";
        }
        return s;
    }

    private static String readStoredName(Path dir, Path fallbackPath) {
        Path nameFile = dir.resolve("ultimo.name");
        if (Files.isRegularFile(nameFile)) {
            try {
                String n = Files.readString(nameFile, StandardCharsets.UTF_8).trim();
                if (!n.isEmpty() && !"ultimo.xlsx".equalsIgnoreCase(n)) {
                    return n;
                }
            } catch (IOException ignored) {
            }
        }
        return fallbackPath.getFileName() == null ? "fichero.xlsx" : fallbackPath.getFileName().toString();
    }

    private static void moveAtomically(Path src, Path dst) throws IOException {
        try {
            Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private Path storageDir(RepoConfig repo) {
        if (config != null && repo != null && repo.id() != null && repo.id().matches("[a-zA-Z0-9._-]+")) {
            return config.repoDir(repo.id()).resolve("sonar");
        }
        Path base = config != null ? config.homeDir() : AppConfig.resolveHomeDir();
        return base.resolve("sonar-uploads");
    }

    private static List<XlsxReader.RawIssue> filterIssues(List<XlsxReader.RawIssue> all, SonarConfig cfg) {
        List<XlsxReader.RawIssue> out = new ArrayList<>();
        for (XlsxReader.RawIssue r : all) {
            String sev = r.severity().toUpperCase(Locale.ROOT);
            String type = r.issueType().toUpperCase(Locale.ROOT);
            boolean bySev = cfg.gravedades().contains(sev);
            boolean byType = cfg.tipos().contains(type) && !"MINOR".equals(sev) && !"INFO".equals(sev);
            if (bySev || byType) {
                out.add(r);
            }
        }
        return out;
    }

    private record CachedSource(boolean exists, String[] rawLines, String[] codeLines) {}

    private static CachedSource loadSource(Path root, String relPath, Map<String, CachedSource> cache) {
        return cache.computeIfAbsent(relPath, p -> {
            if (p.isEmpty()) {
                return new CachedSource(false, new String[0], new String[0]);
            }
            Path resolved = root.resolve(p).normalize();
            if (!resolved.startsWith(root) || !Files.isRegularFile(resolved)) {
                return new CachedSource(false, new String[0], new String[0]);
            }
            try {
                String content = Files.readString(resolved, StandardCharsets.UTF_8);
                String[] raw = content.split("\r?\n", -1);
                String[] code = DiffGatesChecker.stripJavaCommentsPreservingLines(content).split("\r?\n", -1);
                return new CachedSource(true, raw, code);
            } catch (IOException e) {
                return new CachedSource(false, new String[0], new String[0]);
            }
        });
    }

    private static String checkRow(
            Path root,
            String relPath,
            int line,
            String message,
            Map<String, CachedSource> cache) {
        CachedSource src = loadSource(root, relPath, cache);
        if (!src.exists()) {
            return "el fichero no está";
        }
        if (line <= 0) {
            return "";
        }
        if (line > src.rawLines().length) {
            return "la línea " + line + " no existe (total " + src.rawLines().length + ")";
        }
        String rawLine = src.rawLines()[line - 1];
        if (rawLine.isBlank()) {
            return "la línea está en blanco";
        }
        String codeLine = line <= src.codeLines().length ? src.codeLines()[line - 1] : rawLine;
        if (codeLine.isBlank()) {
            return "la línea es un comentario";
        }

        Matcher qm = QUOTED_TOKEN.matcher(message == null ? "" : message);
        while (qm.find()) {
            String tok = qm.group(1);
            if (!rawLine.contains(tok)) {
                return "el mensaje nombra '" + tok + "' y la línea no lo tiene";
            }
        }

        if (relPath.toLowerCase(Locale.ROOT).endsWith(".java") && isJavadocAlreadyPresent(src.rawLines(), line - 1, message)) {
            return "pide Javadoc y ya está puesto";
        }
        return "";
    }

    private static boolean isJavadocAlreadyPresent(String[] rawLines, int idx, String message) {
        if (message == null || !message.startsWith("Document ")) {
            return false;
        }
        List<String> reqPatterns = new ArrayList<>();
        if (DOC_RETURN.matcher(message).find()) {
            reqPatterns.add("@return\\b");
        } else {
            Matcher pm = DOC_PARAMS.matcher(message);
            if (pm.find()) {
                for (String p : pm.group(1).split(",")) {
                    String name = p.trim().replaceAll("\\.$", "");
                    if (!name.isEmpty()) {
                        reqPatterns.add("@param\\s+" + Pattern.quote(name) + "(?![\\w$])");
                    }
                }
            } else {
                Matcher tm = DOC_THROWS.matcher(message);
                if (tm.find()) {
                    for (String ex : tm.group(1).split(",")) {
                        String clean = ex.trim().replaceAll("\\.$", "");
                        int dot = clean.lastIndexOf('.');
                        String simple = dot >= 0 ? clean.substring(dot + 1) : clean;
                        if (!simple.isEmpty()) {
                            reqPatterns.add("@(?:throws|exception)\\s+(?:[\\w$]+\\.)*"
                                    + Pattern.quote(simple) + "(?![\\w$])");
                        }
                    }
                } else if (DOC_PUBLIC.matcher(message).find()) {
                    reqPatterns.add("/\\*\\*");
                }
            }
        }
        if (reqPatterns.isEmpty()) {
            return false;
        }

        // Buscar Javadoc inmediatamente encima de la linea (saltando anotaciones y blancos)
        int k = idx - 1;
        while (k >= 0 && (rawLines[k].trim().startsWith("@") || rawLines[k].isBlank())) {
            k--;
        }
        if (k < 0 || !rawLines[k].trim().endsWith("*/")) {
            return false;
        }
        StringBuilder jd = new StringBuilder();
        int start = k;
        while (start >= 0 && !rawLines[start].contains("/**")) {
            start--;
        }
        if (start < 0) {
            return false;
        }
        for (int i = start; i <= k; i++) {
            jd.append(rawLines[i]).append('\n');
        }
        String jdText = jd.toString();
        for (String pat : reqPatterns) {
            if (!Pattern.compile(pat).matcher(jdText).find()) {
                return false;
            }
        }
        return true;
    }

    private static Set<String> filesChangedAfterDate(Path root, String dateIso)
            throws IOException, InterruptedException {
        ExternalProcess.Result res = ExternalProcess.run(
                List.of("git", "-c", "core.quotepath=false", "log",
                        "--since=" + dateIso + "T23:59:59Z", "--name-only", "--format="),
                root, 15_000L);
        if (res.exitCode() != 0 || res.stdout().isBlank()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String line : res.stdout().split("\\R")) {
            String norm = normalizePath(line);
            if (!norm.isEmpty()) {
                out.add(norm);
            }
        }
        return out;
    }

    private static String normalizePath(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().replace('\\', '/');
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        return s;
    }

    private static String messageFamily(String message) {
        if (message == null || message.isBlank()) {
            return "(sin mensaje)";
        }
        String fam = message.trim()
                .replaceAll("'[^']*'", "'...'")
                .replaceAll("\"[^\"]*\"", "\"...\"");
        fam = NUMBER_LITERAL.matcher(fam).replaceAll("#");
        return fam;
    }

    private static List<SonarReport.GroupCount> toGroupList(Map<String, int[]> acc) {
        List<SonarReport.GroupCount> list = new ArrayList<>(acc.size());
        for (Map.Entry<String, int[]> e : acc.entrySet()) {
            list.add(new SonarReport.GroupCount(e.getKey(), e.getValue()[0], e.getValue()[1]));
        }
        list.sort((a, b) -> Integer.compare(b.total(), a.total()));
        return List.copyOf(list);
    }
}
