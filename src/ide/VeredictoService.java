package ide;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

/**
 * Servicio de verificacion rapida (Partes A y B): resume cambios de la foto activa y corre tests afectados.
 */
public final class VeredictoService {

    private static final int MAX_FAILURES_LISTED = 10;

    public record WarningItem(String code, String message, List<String> paths) {}

    public record VeredictoRecord(
            String status,
            boolean passed,
            String summary,
            int executedTests,
            int skippedTests,
            int failedTests,
            List<String> affectedTests,
            List<SurefireReportReader.FailureDetail> failures,
            List<WarningItem> warnings,
            String firstCompileError,
            String deltaHash,
            String updatedAt,
            boolean outdated) {}

    public record ParteASummary(
            boolean hasFoto,
            String fotoId,
            int codeCount,
            int newTestsCount,
            int otherCount,
            List<WarningItem> warnings,
            String deltaHash,
            VeredictoRecord lastVeredicto) {}

    private final AppConfig config;
    private final FotoStore fotoStore;
    private final TaskRunner taskRunner;

    public VeredictoService(AppConfig config, FotoStore fotoStore, TaskRunner taskRunner) {
        this.config = config;
        this.fotoStore = fotoStore;
        this.taskRunner = taskRunner;
    }

    public ParteASummary summarize(RepoConfig repo) throws IOException, InterruptedException {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            return new ParteASummary(false, "", 0, 0, 0, List.of(), "", null);
        }
        FotoStore.FotoMeta foto = fotoStore.latestActive(repo);
        if (foto == null) {
            return new ParteASummary(false, "", 0, 0, 0, List.of(), "", null);
        }
        Path root = repo.path().toRealPath();
        Set<String> delta = fotoStore.computeDeltaPaths(repo, foto);
        Map<String, String> fotoStatus = FotoStore.parseStatusZMap(foto.statusZ());
        Map<String, GitClient.TreeEntry> fotoIndex = GitClient.lsTreeAll(root, foto.indexTree());

        int codeCount = 0;
        int newTestsCount = 0;
        int otherCount = 0;
        List<String> touchedTests = new ArrayList<>();
        List<String> touchedBuild = new ArrayList<>();
        List<String> deletedExisting = new ArrayList<>();

        for (String p : delta) {
            boolean existedInFoto = fotoIndex.containsKey(p) || fotoStatus.containsKey(p);
            boolean existsNow = Files.exists(root.resolve(p));
            if (existedInFoto && !existsNow) {
                deletedExisting.add(p);
            }
            if (RepoPathRules.isTestPath(p)) {
                if (existedInFoto) {
                    touchedTests.add(p);
                } else {
                    newTestsCount++;
                }
            } else if (RepoPathRules.isBuildConfigPath(p)) {
                touchedBuild.add(p);
                otherCount++;
            } else if (RepoPathRules.isMainCodePath(p)) {
                codeCount++;
            } else {
                otherCount++;
            }
        }

        List<WarningItem> warnings = new ArrayList<>();
        if (delta.isEmpty()) {
            warnings.add(new WarningItem("SIN_CAMBIOS", "SIN_CAMBIOS: el agente no ha modificado ficheros respecto a la foto.", List.of()));
        }
        if (!touchedTests.isEmpty()) {
            warnings.add(new WarningItem("TOCA_TESTS", "TOCA_TESTS: se modificaron o borraron tests existentes: " + String.join(", ", touchedTests), List.copyOf(touchedTests)));
        }
        if (!touchedBuild.isEmpty()) {
            warnings.add(new WarningItem("TOCA_BUILD", "TOCA_BUILD: se modificaron ficheros de build: " + String.join(", ", touchedBuild), List.copyOf(touchedBuild)));
        }
        if (!deletedExisting.isEmpty()) {
            warnings.add(new WarningItem("BORRA", "BORRA: se borraron ficheros existentes en la foto: " + String.join(", ", deletedExisting), List.copyOf(deletedExisting)));
        }

        String deltaHash = computeDeltaHash(root, delta);
        VeredictoRecord last = readVeredicto(foto.dir(), deltaHash, root);
        return new ParteASummary(true, foto.id(), codeCount, newTestsCount, otherCount,
                List.copyOf(warnings), deltaHash, last);
    }

    public VeredictoRecord verify(
            RepoConfig repo,
            boolean noWait,
            BufferedReader in,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        return verify(repo, noWait, in, out, err, TaskRunner.RunHooks.NONE);
    }

    public VeredictoRecord verify(
            RepoConfig repo,
            boolean noWait,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            TaskRunner.RunHooks hooks) throws IOException, InterruptedException {
        if (repo == null || !GitClient.isGitRepo(repo.path())) {
            throw new FotoStore.NoFotoException("El repositorio no usa Git o no tiene foto activa.");
        }
        FotoStore.FotoMeta foto = fotoStore.latestActive(repo);
        if (foto == null) {
            throw new FotoStore.NoFotoException("No hay foto activa para verificar.");
        }
        Path root = repo.path().toRealPath();
        requireMaven(root);

        ParteASummary parteA = summarize(repo);
        Set<String> delta = fotoStore.computeDeltaPaths(repo, foto);
        List<WarningItem> warnings = new ArrayList<>(parteA.warnings());
        List<String> affectedTests = resolveAffectedTests(root, delta, warnings);

        Map<String, TaskDefinition> catalog = TaskCatalog.load(config.tasksFile(repo.id()));
        String taskName;
        List<String> cliArgs;
        if (!affectedTests.isEmpty() && catalog.containsKey("test")) {
            taskName = "test";
            cliArgs = List.of(String.join(",", affectedTests));
        } else if (catalog.containsKey("compile")) {
            taskName = "compile";
            cliArgs = List.of();
        } else if (catalog.containsKey("build")) {
            taskName = "build";
            cliArgs = List.of();
        } else if (catalog.containsKey("test")) {
            taskName = "test";
            cliArgs = List.of();
        } else {
            throw new FotoStore.FotoException("No hay tarea 'test', 'compile' ni 'build' configurada en tareas.properties.");
        }

        VeredictoRecord rec = runAndClassify(
                repo, root, catalog, taskName, cliArgs, noWait, in, out, err, hooks,
                warnings, affectedTests, parteA.deltaHash());
        writeVeredicto(foto.dir(), rec);
        return rec;
    }

    /**
     * Pasa solo los tests dados con la tarea 'test' del repo y clasifica el resultado como Verificar,
     * sin foto ni veredicto guardado: es lo que usa «Arreglar con el test que decide».
     */
    public VeredictoRecord runTests(
            RepoConfig repo,
            String testSpec,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            TaskRunner.RunHooks hooks) throws IOException, InterruptedException {
        Path root = repo.path().toRealPath();
        requireMaven(root);
        Map<String, TaskDefinition> catalog = TaskCatalog.load(config.tasksFile(repo.id()));
        if (!catalog.containsKey("test")) {
            throw new FotoStore.FotoException("No hay tarea 'test' en tareas.properties.");
        }
        return runAndClassify(repo, root, catalog, "test", List.of(testSpec), false, in, out, err, hooks,
                List.of(), List.of(testSpec.split(",")), "");
    }

    static void requireMaven(Path root) {
        if (!Files.exists(root.resolve("pom.xml"))
                && (Files.exists(root.resolve("build.gradle")) || Files.exists(root.resolve("build.gradle.kts")))) {
            throw new FotoStore.FotoException("Este proyecto usa Gradle; verificar solo soporta Maven (pom.xml).");
        }
    }

    private VeredictoRecord runAndClassify(
            RepoConfig repo,
            Path root,
            Map<String, TaskDefinition> catalog,
            String taskName,
            List<String> cliArgs,
            boolean noWait,
            BufferedReader in,
            PrintStream out,
            PrintStream err,
            TaskRunner.RunHooks hooks,
            List<WarningItem> warnings,
            List<String> affectedTests,
            String deltaHash) throws IOException, InterruptedException {
        SurefireReportReader.Snapshot snap = SurefireReportReader.Snapshot.capture(root);
        int timeoutSec = config.verificarTimeoutSec();
        TaskRunner.RunHooks effectiveHooks = hooks == null ? TaskRunner.RunHooks.NONE : hooks;
        TaskRunner.RunOutcome outcome = taskRunner.executeWithOutcome(
                repo, catalog, taskName, cliArgs, noWait, false, in, out, err, effectiveHooks, timeoutSec);
        if (outcome.lockRejected()) {
            throw new FotoStore.FotoException(outcome.lockMessage());
        }

        SurefireReportReader.Summary summary;
        BuildVerdictClassifier.Decision decision;
        if (outcome.timedOut()) {
            summary = SurefireReportReader.Summary.EMPTY;
            decision = BuildVerdictClassifier.classify(
                    true, outcome.exitCode(), outcome.stdout(), outcome.stderr(), summary, root);
        } else {
            try {
                summary = snap.readNewReports();
                decision = BuildVerdictClassifier.classify(
                        false, outcome.exitCode(), outcome.stdout(), outcome.stderr(), summary, root);
            } catch (SurefireReportReader.UnreadableReportException e) {
                summary = SurefireReportReader.Summary.EMPTY;
                String reportName = e.reportName() == null || e.reportName().isBlank() ? "XML" : e.reportName();
                decision = new BuildVerdictClassifier.Decision(
                        BuildVerdictClassifier.Kind.FALLO_BUILD,
                        (e.tooBig() ? SurefireReportReader.INFORME_GRANDE : SurefireReportReader.INFORME_ILEGIBLE) + ": " + reportName);
            }
        }
        String firstErr = "";
        String status;
        boolean passed = false;
        String msg;

        switch (decision.kind()) {
            case TIEMPO -> {
                status = "TIEMPO";
                msg = "tiempo agotado (" + timeoutSec + " s)";
            }
            case NO_COMPILA -> {
                status = "NO_COMPILA";
                firstErr = decision.detail();
                msg = "no compila" + (firstErr.isEmpty() ? "" : ": " + firstErr);
            }
            case FALLO_BUILD -> {
                status = "FALLO_BUILD";
                firstErr = "";
                msg = "fallo de build" + (decision.detail().isEmpty() ? "" : ": " + decision.detail());
            }
            case ROJO -> {
                status = "ROJO";
                msg = "fallaron " + (summary.failures() + summary.errors()) + " test(s) de "
                        + summary.executedTests() + " ejecutados";
            }
            case SIN_TESTS -> {
                status = "SIN_TESTS";
                msg = summary.skipped() > 0
                        ? "compila; no hay tests afectados (0 ejecutados, " + summary.skipped() + " saltados)"
                        : "compila; no hay tests afectados";
            }
            case VERDE -> {
                passed = true;
                status = warnings.isEmpty() ? "VERDE" : "VERDE, con avisos";
                msg = "los tests afectados pasan (" + summary.executedTests() + " ejecutados, "
                        + summary.skipped() + " saltados)";
            }
            default -> throw new IllegalStateException("Tipo de decision inesperado: " + decision.kind());
        }

        List<SurefireReportReader.FailureDetail> rawCapped = summary.failureDetails().size() <= MAX_FAILURES_LISTED
                ? summary.failureDetails()
                : summary.failureDetails().subList(0, MAX_FAILURES_LISTED);
        List<SurefireReportReader.FailureDetail> cappedFailures = resolveFailureFiles(root, rawCapped);

        VeredictoRecord rec = new VeredictoRecord(
                status,
                passed,
                msg,
                summary.executedTests(),
                summary.skipped(),
                summary.failures() + summary.errors(),
                List.copyOf(affectedTests),
                List.copyOf(cappedFailures),
                List.copyOf(warnings),
                firstErr,
                deltaHash,
                Instant.now().toString(),
                false);
        return rec;
    }

    public static String formatParteALines(ParteASummary s) {
        if (!s.hasFoto()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Cambios foto ").append(s.fotoId())
                .append(": ").append(s.codeCount()).append(" codigo, ")
                .append(s.newTestsCount()).append(" test(s) nuevos, ")
                .append(s.otherCount()).append(" otros.");
        for (WarningItem w : s.warnings()) {
            sb.append('\n').append("AVISO ").append(w.message());
        }
        return sb.toString();
    }

    public static String formatVeredictoOutput(VeredictoRecord r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.status()).append(": ").append(r.summary());
        for (WarningItem w : r.warnings()) {
            sb.append('\n').append("AVISO ").append(w.message());
        }
        for (SurefireReportReader.FailureDetail f : r.failures()) {
            sb.append('\n').append("FALLO ").append(f.displayName());
            if (f.message() != null && !f.message().isBlank()) {
                sb.append(": ").append(f.message());
            }
        }
        return sb.toString();
    }

    private static List<String> resolveAffectedTests(
            Path root, Set<String> delta, List<WarningItem> warnings) throws IOException {
        Set<String> tests = new TreeSet<>();
        List<String> allRepoTestFiles = findRepoTestJavaFiles(root);
        Set<String> deltaTestClasses = new LinkedHashSet<>();
        for (String p : delta) {
            if (RepoPathRules.isTestPath(p) && p.endsWith(".java") && Files.isRegularFile(root.resolve(p))) {
                String cls = simpleClassName(p);
                tests.add(cls);
                deltaTestClasses.add(cls);
            }
        }
        for (String p : delta) {
            if (RepoPathRules.isMainCodePath(p) && p.endsWith(".java")) {
                String base = simpleClassName(p);
                List<String> matches = findMatchingTestClasses(base, allRepoTestFiles, deltaTestClasses);
                if (matches.isEmpty()) {
                    warnings.add(new WarningItem("SIN_TEST", "SIN_TEST: " + base, List.of(p)));
                } else {
                    tests.addAll(matches);
                }
            }
        }
        return new ArrayList<>(tests);
    }

    static List<String> findAllRepoJavaFiles(Path root) throws IOException {
        List<String> out = new ArrayList<>();
        for (Path p : new ide.nav.JavaFileScanner().scan(root).keySet()) {
            out.add(p.toString().replace('\\', '/'));
        }
        Collections.sort(out);
        return out;
    }

    static List<String> findRepoTestJavaFiles(Path root) throws IOException {
        List<String> out = new ArrayList<>();
        for (String rel : findAllRepoJavaFiles(root)) {
            if (RepoPathRules.isTestPath(rel)) {
                out.add(rel);
            }
        }
        return out;
    }

    static String resolveFailureFile(String className, List<String> repoTestFiles, List<String> allRepoJavaFiles) {
        List<String> matches = resolveClassFiles(className, repoTestFiles, allRepoJavaFiles);
        return matches.isEmpty() ? "" : matches.get(0);
    }

    /** Todos los ficheros que casan con la clase, los de test primero: Maven corre cada uno de ellos. */
    static List<String> resolveClassFiles(String className, List<String> repoTestFiles, List<String> allRepoJavaFiles) {
        if (className == null || className.isBlank()) {
            return List.of();
        }
        String clean = className.trim();
        int dollar = clean.indexOf('$');
        String top = dollar >= 0 ? clean.substring(0, dollar) : clean;
        if (top.isBlank()) {
            return List.of();
        }
        if (top.contains(".")) {
            String suffix = top.replace('.', '/') + ".java";
            List<String> exactTest = findBySuffix(repoTestFiles, suffix);
            if (!exactTest.isEmpty()) {
                return exactTest;
            }
            List<String> exactAny = findBySuffix(allRepoJavaFiles, suffix);
            if (!exactAny.isEmpty()) {
                return exactAny;
            }
        }
        int dot = top.lastIndexOf('.');
        String simple = (dot >= 0 ? top.substring(dot + 1) : top) + ".java";
        List<String> bySimpleTest = findBySuffix(repoTestFiles, simple);
        if (!bySimpleTest.isEmpty()) {
            return bySimpleTest;
        }
        return findBySuffix(allRepoJavaFiles, simple);
    }

    private static List<String> findBySuffix(List<String> files, String suffix) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        String slashSuffix = "/" + suffix;
        List<String> found = new ArrayList<>();
        for (String p : files) {
            if (p.equals(suffix) || p.endsWith(slashSuffix)) {
                found.add(p);
            }
        }
        return found;
    }

    private static List<SurefireReportReader.FailureDetail> resolveFailureFiles(
            Path root, List<SurefireReportReader.FailureDetail> failures) throws IOException {
        if (failures.isEmpty()) {
            return failures;
        }
        List<String> allJava = findAllRepoJavaFiles(root);
        List<String> testFiles = new ArrayList<>();
        for (String rel : allJava) {
            if (RepoPathRules.isTestPath(rel)) {
                testFiles.add(rel);
            }
        }
        List<SurefireReportReader.FailureDetail> resolved = new ArrayList<>(failures.size());
        for (SurefireReportReader.FailureDetail f : failures) {
            String file = (f.file() != null && !f.file().isBlank())
                    ? f.file()
                    : resolveFailureFile(f.className(), testFiles, allJava);
            resolved.add(new SurefireReportReader.FailureDetail(
                    f.className(), f.testName(), f.message(), file, f.line()));
        }
        return resolved;
    }

    private static List<String> findMatchingTestClasses(
            String baseName, List<String> testFiles, Set<String> deltaTestClasses) {
        List<String> found = new ArrayList<>();
        for (String tf : testFiles) {
            String name = simpleClassName(tf);
            if (name.equals(baseName + "Test") || name.equals(baseName + "Tests")
                    || (deltaTestClasses.contains(name) && name.contains(baseName))) {
                found.add(name);
            }
        }
        return found;
    }

    private static String simpleClassName(String path) {
        int slash = path.lastIndexOf('/');
        String file = slash >= 0 ? path.substring(slash + 1) : path;
        return file.endsWith(".java") ? file.substring(0, file.length() - 5) : file;
    }

    private static String computeDeltaHash(Path root, Set<String> delta) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<String> sorted = new ArrayList<>(delta);
            Collections.sort(sorted);
            for (String p : sorted) {
                md.update(p.getBytes(StandardCharsets.UTF_8));
                md.update((byte) ':');
                Path f = root.resolve(p);
                if (Files.isRegularFile(f)) {
                    md.update(Files.readAllBytes(f));
                } else {
                    md.update("DELETED".getBytes(StandardCharsets.UTF_8));
                }
                md.update((byte) '\n');
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static void writeVeredicto(Path fotoDir, VeredictoRecord r) throws IOException {
        Properties props = new Properties();
        props.setProperty("status", r.status());
        props.setProperty("passed", Boolean.toString(r.passed()));
        props.setProperty("summary", r.summary());
        props.setProperty("executedTests", Integer.toString(r.executedTests()));
        props.setProperty("skippedTests", Integer.toString(r.skippedTests()));
        props.setProperty("failedTests", Integer.toString(r.failedTests()));
        props.setProperty("affectedTests", String.join(",", r.affectedTests()));
        props.setProperty("firstCompileError", r.firstCompileError());
        props.setProperty("deltaHash", r.deltaHash());
        props.setProperty("updatedAt", r.updatedAt());
        props.setProperty("failures.count", Integer.toString(r.failures().size()));
        for (int i = 0; i < r.failures().size(); i++) {
            SurefireReportReader.FailureDetail f = r.failures().get(i);
            props.setProperty("failure." + i + ".className", f.className() != null ? f.className() : "");
            props.setProperty("failure." + i + ".testName", f.testName() != null ? f.testName() : "");
            props.setProperty("failure." + i + ".message", f.message() != null ? f.message() : "");
            props.setProperty("failure." + i + ".file", f.file() != null ? f.file() : "");
            props.setProperty("failure." + i + ".line", Integer.toString(f.line()));
        }
        props.setProperty("warnings.count", Integer.toString(r.warnings().size()));
        for (int i = 0; i < r.warnings().size(); i++) {
            WarningItem w = r.warnings().get(i);
            props.setProperty("warning." + i + ".code", w.code() != null ? w.code() : "");
            props.setProperty("warning." + i + ".message", w.message() != null ? w.message() : "");
            List<String> paths = w.paths() != null ? w.paths() : List.of();
            props.setProperty("warning." + i + ".paths.count", Integer.toString(paths.size()));
            for (int j = 0; j < paths.size(); j++) {
                props.setProperty("warning." + i + ".path." + j, paths.get(j));
            }
        }
        StringWriter sw = new StringWriter();
        props.store(sw, "IdeFalso veredicto");
        Path target = fotoDir.resolve("veredicto.properties");
        Path tmp = fotoDir.resolve("veredicto.properties.tmp." + ProcessHandle.current().pid());
        Files.writeString(tmp, sw.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static VeredictoRecord readVeredicto(Path fotoDir, String currentDeltaHash, Path root) throws IOException {
        Path file = fotoDir.resolve("veredicto.properties");
        if (!Files.isRegularFile(file)) {
            return null;
        }
        Properties props = new Properties();
        try (StringReader sr = new StringReader(Files.readString(file, StandardCharsets.UTF_8))) {
            props.load(sr);
        }
        String savedHash = props.getProperty("deltaHash", "");
        boolean outdated = !savedHash.equals(currentDeltaHash);
        String affectedRaw = props.getProperty("affectedTests", "");
        List<String> affected = affectedRaw.isBlank() ? List.of() : List.of(affectedRaw.split(","));
        int failuresCount = parseIntSafe(props.getProperty("failures.count", "0"));
        List<SurefireReportReader.FailureDetail> failures = new ArrayList<>();
        boolean needsLazyResolve = false;
        for (int i = 0; i < failuresCount; i++) {
            String className = props.getProperty("failure." + i + ".className", "");
            String testName = props.getProperty("failure." + i + ".testName", "");
            String msg = props.getProperty("failure." + i + ".message", "");
            String fPath = props.getProperty("failure." + i + ".file", "");
            int fLine = parseIntSafe(props.getProperty("failure." + i + ".line", "1"));
            if (!className.isEmpty() || !testName.isEmpty() || !msg.isEmpty()) {
                if (fPath.isEmpty() && !className.isEmpty()) {
                    needsLazyResolve = true;
                }
                failures.add(new SurefireReportReader.FailureDetail(className, testName, msg, fPath, fLine));
            }
        }
        if (needsLazyResolve && root != null) {
            failures = resolveFailureFiles(root, failures);
        }
        int warningsCount = parseIntSafe(props.getProperty("warnings.count", "0"));
        List<WarningItem> warnings = new ArrayList<>();
        for (int i = 0; i < warningsCount; i++) {
            String code = props.getProperty("warning." + i + ".code", "");
            String msg = props.getProperty("warning." + i + ".message", "");
            int pathsCount = parseIntSafe(props.getProperty("warning." + i + ".paths.count", "0"));
            List<String> paths = new ArrayList<>();
            for (int j = 0; j < pathsCount; j++) {
                String p = props.getProperty("warning." + i + ".path." + j, "");
                if (!p.isEmpty()) {
                    paths.add(p);
                }
            }
            if (!code.isEmpty() || !msg.isEmpty()) {
                warnings.add(new WarningItem(code, msg, List.copyOf(paths)));
            }
        }
        return new VeredictoRecord(
                props.getProperty("status", ""),
                Boolean.parseBoolean(props.getProperty("passed", "false")),
                props.getProperty("summary", ""),
                Integer.parseInt(props.getProperty("executedTests", "0")),
                Integer.parseInt(props.getProperty("skippedTests", "0")),
                Integer.parseInt(props.getProperty("failedTests", "0")),
                affected,
                List.copyOf(failures),
                List.copyOf(warnings),
                props.getProperty("firstCompileError", ""),
                savedHash,
                props.getProperty("updatedAt", ""),
                outdated);
    }

    private static int parseIntSafe(String val) {
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
