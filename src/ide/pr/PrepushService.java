package ide.pr;

import ide.AppConfig;
import ide.FotoStore;
import ide.GitClient;
import ide.RepoConfig;
import ide.SurefireReportReader;
import ide.TaskRegistry;
import ide.TaskRunner;
import ide.VeredictoService;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * Orquesta las 8 comprobaciones de prepush y construye el titulo y cuerpo propuestos para la PR.
 */
public final class PrepushService {

    private final AppConfig config;
    private final GitClient git;

    public PrepushService(AppConfig config) {
        this(config, new GitClient());
    }

    public PrepushService(AppConfig config, GitClient git) {
        this.config = config;
        this.git = git;
    }

    public PrepushReport evaluate(RepoConfig repo, String tituloOverride)
            throws IOException, InterruptedException {
        Path root = repo.path().toRealPath();
        PrConfig prConfig = PrConfig.load(root);
        String branch = GitClient.isGitRepo(root) ? git.currentBranch(root) : "(sin git)";

        PrepushReport.Check veredictoCheck = checkVeredicto(repo, root);
        PrepushReport.Check ramaCheck = checkRama(root, branch, prConfig);
        TestsCheckResult testsResult = checkTests(root);
        JacocoCoverageReader.CoverageSummary covSummary = JacocoCoverageReader.read(root);
        PrepushReport.Check coberturaCheck = JacocoCoverageReader.check(root, prConfig);
        PrepushReport.Check puertasCheck = DiffGatesChecker.check(root, prConfig);
        PrepushReport.Check marcadoresCheck = ForbiddenMarkerScanner.check(root, prConfig);
        PrepushReport.Check parentCheck = PomParentChecker.check(root, prConfig);

        boolean hasOwnCommits = hasOwnCommits(root, prConfig);
        String tituloPropuesto = resolveTitle(root, prConfig, tituloOverride, hasOwnCommits);
        PrepushReport.Check tituloCheck = checkTitulo(tituloPropuesto, prConfig, hasOwnCommits);

        List<PrepushReport.Check> checks = List.of(
                veredictoCheck,
                ramaCheck,
                testsResult.check(),
                coberturaCheck,
                puertasCheck,
                marcadoresCheck,
                parentCheck,
                tituloCheck
        );

        boolean configPresent = Files.isRegularFile(root.resolve(".idefalso").resolve("pr.properties"));
        String cuerpoPropuesto = buildBody(root, prConfig, testsResult.summary(), covSummary);
        return new PrepushReport(
                repo.id(), branch, checks, tituloPropuesto, cuerpoPropuesto, configPresent, hasOwnCommits);
    }

    private PrepushReport.Check checkVeredicto(RepoConfig repo, Path root)
            throws IOException, InterruptedException {
        if (config == null || !GitClient.isGitRepo(root)) {
            return new PrepushReport.Check("veredicto", PrepushReport.Status.SIN_MEDIR,
                    "sin foto activa ni veredicto", "");
        }
        FotoStore fotoStore = new FotoStore(config);
        VeredictoService vs = new VeredictoService(config, fotoStore, new TaskRunner(config, new TaskRegistry(config)));
        VeredictoService.ParteASummary partA = vs.summarize(repo);
        if (!partA.hasFoto() || partA.lastVeredicto() == null) {
            return new PrepushReport.Check("veredicto", PrepushReport.Status.SIN_MEDIR,
                    "sin foto activa o sin veredicto.properties", "");
        }
        VeredictoService.VeredictoRecord v = partA.lastVeredicto();
        if (v.outdated()) {
            return new PrepushReport.Check("veredicto", PrepushReport.Status.MAL,
                    "veredicto desactualizado tras editar ficheros (" + v.status() + ")", "");
        }
        if (!v.passed()) {
            String loc = "";
            if (!v.failures().isEmpty()) {
                SurefireReportReader.FailureDetail f = v.failures().get(0);
                String file = f.file() == null ? "" : f.file();
                if (!file.isBlank()) {
                    loc = file + ":" + f.line();
                }
            }
            return new PrepushReport.Check("veredicto", PrepushReport.Status.MAL,
                    v.status() + (v.summary().isBlank() ? "" : ": " + v.summary()), loc);
        }
        return new PrepushReport.Check("veredicto", PrepushReport.Status.BIEN,
                v.status() + " vigente" + (v.summary().isBlank() ? "" : " (" + v.summary() + ")"), "");
    }

    private static PrepushReport.Check checkRama(Path root, String branch, PrConfig prConfig)
            throws IOException, InterruptedException {
        if (!GitClient.isGitRepo(root)) {
            return new PrepushReport.Check("rama", PrepushReport.Status.SIN_MEDIR,
                    "el directorio no es un repositorio git", "");
        }
        // Cada problema se dice: un arbol sucio no tapa que la rama sea protegida o que no haya rama
        List<GitClient.StatusEntry> dirty = GitClient.statusEntries(root);
        List<String> problemas = new ArrayList<>();
        if (!dirty.isEmpty()) {
            problemas.add("árbol sucio: " + dirty.size() + " fichero(s) con cambios sin commit");
        }
        if (GitClient.isDetachedHead(root)) {
            problemas.add(GitClient.HEAD_SUELTO);
        } else if (prConfig.esRamaProtegida(root, branch)) {
            problemas.add("rama protegida: " + branch);
        }
        if (!problemas.isEmpty()) {
            return new PrepushReport.Check("rama", PrepushReport.Status.MAL,
                    String.join("; ", problemas), dirty.isEmpty() ? "" : dirty.get(0).path());
        }
        return new PrepushReport.Check("rama", PrepushReport.Status.BIEN,
                "rama '" + branch + "' limpia", "");
    }

    private record TestsCheckResult(PrepushReport.Check check, SurefireReportReader.Summary summary) {}

    private static TestsCheckResult checkTests(Path root) throws IOException {
        boolean hasPom = Files.isRegularFile(root.resolve("pom.xml"));
        try {
            List<Path> reports = SurefireReportReader.findRepoReportXmls(root);
            if (!reports.isEmpty()) {
                long newestReportMtime = Long.MIN_VALUE;
                for (Path r : reports) {
                    long mtime = Files.getLastModifiedTime(r).toMillis();
                    if (mtime > newestReportMtime) {
                        newestReportMtime = mtime;
                    }
                }
                long latestSrcMtime = latestSourceMtime(root);
                if (latestSrcMtime != Long.MIN_VALUE && latestSrcMtime > newestReportMtime) {
                    return new TestsCheckResult(
                            new PrepushReport.Check("tests", PrepushReport.Status.SIN_MEDIR,
                                    "informes viejos: src cambió después del último informe Surefire", ""),
                            null);
                }
            }
            SurefireReportReader.Summary sum = SurefireReportReader.readFiles(reports);
            if (sum.totalTests() == 0) {
                if (hasPom) {
                    return new TestsCheckResult(
                            new PrepushReport.Check("tests", PrepushReport.Status.MAL,
                                    "hay pom.xml pero no hay informes Surefire", ""),
                            null);
                }
                return new TestsCheckResult(
                        new PrepushReport.Check("tests", PrepushReport.Status.SIN_MEDIR,
                                "sin pom.xml ni informes Surefire", ""),
                        null);
            }
            if (sum.failures() > 0 || sum.errors() > 0) {
                String loc = "";
                if (!sum.failureDetails().isEmpty()) {
                    SurefireReportReader.FailureDetail fd = sum.failureDetails().get(0);
                    String resolved = fd.file() != null && !fd.file().isBlank()
                            ? fd.file()
                            : SurefireReportReader.resolveTestClassPath(root, fd.className());
                    if (!resolved.isBlank()) {
                        loc = resolved + ":" + fd.line();
                    }
                }
                return new TestsCheckResult(
                        new PrepushReport.Check("tests", PrepushReport.Status.MAL,
                                "fallaron " + (sum.failures() + sum.errors()) + " test(s) de " + sum.totalTests(),
                                loc),
                        sum);
            }
            return new TestsCheckResult(
                    new PrepushReport.Check("tests", PrepushReport.Status.BIEN,
                            sum.totalTests() + " tests (" + sum.executedTests() + " ejecutados, "
                                    + sum.skipped() + " saltados)",
                            ""),
                    sum);
        } catch (SurefireReportReader.UnreadableReportException e) {
            String loc = "";
            if (e.reportFile() != null) {
                try {
                    loc = root.relativize(e.reportFile().toRealPath()).toString().replace('\\', '/');
                } catch (Exception ignored) {
                    loc = e.reportName();
                }
            }
            return new TestsCheckResult(
                    new PrepushReport.Check("tests", PrepushReport.Status.MAL,
                            e.getMessage(), loc),
                    null);
        }
    }

    private static long latestSourceMtime(Path root) throws IOException {
        if (root == null || !Files.isDirectory(root)) {
            return Long.MIN_VALUE;
        }
        long[] latest = {Long.MIN_VALUE};
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                Path name = dir.getFileName();
                if (name != null) {
                    String n = name.toString();
                    if (".git".equals(n) || ".idefalso".equals(n) || "node_modules".equals(n)
                            || "target".equals(n) || "build".equals(n)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String rel = root.relativize(file).toString().replace('\\', '/');
                if (rel.startsWith("src/") || rel.contains("/src/")) {
                    long mtime = attrs.lastModifiedTime().toMillis();
                    if (mtime > latest[0]) {
                        latest[0] = mtime;
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return latest[0];
    }

    private static boolean hasOwnCommits(Path root, PrConfig prConfig)
            throws IOException, InterruptedException {
        if (!GitClient.isGitRepo(root)) {
            return false;
        }
        String effectiveBase = GitClient.resolveBaseRef(root, prConfig.ramaBase());
        return GitClient.hasOwnCommits(root, effectiveBase);
    }

    private static String resolveTitle(
            Path root, PrConfig prConfig, String tituloOverride, boolean hasOwnCommits)
            throws IOException, InterruptedException {
        if (tituloOverride != null && !tituloOverride.isBlank()) {
            return tituloOverride.trim();
        }
        if (!hasOwnCommits) {
            return "";
        }
        String effectiveBase = GitClient.resolveBaseRef(root, prConfig.ramaBase());
        String subject = GitClient.isGitRepo(root)
                ? GitClient.firstCommitSubject(root, effectiveBase)
                : "";
        String marca = prConfig.tituloMarca();
        if (!marca.isBlank()) {
            if (subject.isBlank()) {
                return marca;
            }
            if (subject.contains(marca)) {
                return subject;
            }
            return marca + " " + subject;
        }
        return subject;
    }

    private static PrepushReport.Check checkTitulo(
            String tituloPropuesto, PrConfig prConfig, boolean hasOwnCommits) {
        if (!hasOwnCommits && tituloPropuesto.isBlank()) {
            return new PrepushReport.Check("titulo", PrepushReport.Status.SIN_MEDIR,
                    "la rama no tiene commits propios", "");
        }
        String marca = prConfig.tituloMarca();
        if (marca.isBlank()) {
            return new PrepushReport.Check("titulo", PrepushReport.Status.SIN_MEDIR,
                    "titulo.marca no configurada", "");
        }
        if (tituloPropuesto.contains(marca)) {
            return new PrepushReport.Check("titulo", PrepushReport.Status.BIEN,
                    "incluye marca " + marca, "");
        }
        return new PrepushReport.Check("titulo", PrepushReport.Status.MAL,
                "el título propuesto no lleva la marca obligatoria " + marca, "");
    }

    private static String buildBody(
            Path root,
            PrConfig prConfig,
            SurefireReportReader.Summary tests,
            JacocoCoverageReader.CoverageSummary cov) throws IOException, InterruptedException {
        List<String> changedFiles = new ArrayList<>();
        if (GitClient.isGitRepo(root)) {
            String base = GitClient.resolveBaseRef(root, prConfig.ramaBase());
            if (!base.isBlank() && GitClient.objectExists(root, base)) {
                changedFiles.addAll(GitClient.changedFilesRange(root, base + "...HEAD"));
            } else if (GitClient.objectExists(root, "HEAD~1")) {
                changedFiles.addAll(GitClient.changedFilesRange(root, "HEAD~1..HEAD"));
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("## Ficheros cambiados\n");
        if (changedFiles.isEmpty()) {
            sb.append("- (sin cambios respecto a la rama base)\n");
        } else {
            for (String f : changedFiles) {
                sb.append("- ").append(f).append('\n');
            }
        }

        sb.append("\n## Tests (Surefire)\n");
        if (tests == null || tests.totalTests() == 0) {
            sb.append("- sin medir\n");
        } else {
            sb.append("- Total: ").append(tests.totalTests())
                    .append(" | Fallos: ").append(tests.failures() + tests.errors())
                    .append(" | Saltados: ").append(tests.skipped()).append('\n');
        }

        sb.append("\n## Cobertura (JaCoCo)\n");
        sb.append("- ").append(cov.formattedSummary()).append('\n');
        return sb.toString();
    }
}
