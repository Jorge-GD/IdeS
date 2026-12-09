package ide.pr;

import ide.AppConfig;
import ide.GitClient;
import ide.RepoConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Consulta la PR de la rama actual y sus checks ordenando rojos y pendientes primero.
 */
public final class PrChecksService {

    private final AppConfig config;
    private final GitClient git;
    private final GhClient gh;

    public PrChecksService(AppConfig config) {
        this(config, new GitClient(), new GhClient(config));
    }

    public PrChecksService(AppConfig config, GitClient git, GhClient gh) {
        this.config = config;
        this.git = git;
        this.gh = gh;
    }

    /** Un check que no es de Actions (Sonar, un CI externo) no tiene run de GitHub del que bajar un log. */
    private static final String NOT_ACTIONS = "este check no es de Actions: ábrelo en su enlace";

    public PrChecksReport inspect(RepoConfig repo) throws IOException, InterruptedException {
        Path root = repo.path().toRealPath();
        String branch = GitClient.isGitRepo(root) ? git.currentBranch(root) : "(sin git)";
        PrConfig prConfig = PrConfig.load(root);

        GhClient.PrInfo pr;
        try {
            Optional<GhClient.PrInfo> maybePr = gh.viewPr(root);
            if (maybePr.isEmpty()) {
                return new PrChecksReport(repo.id(), branch, PrChecksReport.Status.SIN_PR,
                        true, "", false, 0, "", "", false, "", false, List.of(), List.of(), List.of());
            }
            pr = maybePr.get();
            GhClient.ChecksOutput checksOut = gh.prChecks(root);

            List<GhClient.CheckItem> sorted = new ArrayList<>(checksOut.checks());
            sorted.sort(Comparator.comparingInt(PrChecksService::bucketPriority));

            List<PrChecksReport.CheckDetail> details = new ArrayList<>(sorted.size());
            Set<String> presentNames = new HashSet<>();
            boolean hasFail = false;
            boolean hasPending = false;
            boolean hasUnclassified = false;
            for (GhClient.CheckItem c : sorted) {
                presentNames.add(c.name());
                if (c.isFail()) {
                    hasFail = true;
                } else if (c.isPending()) {
                    hasPending = true;
                } else if (c.isUnclassified()) {
                    hasUnclassified = true;
                }
                details.add(new PrChecksReport.CheckDetail(c.name(), c.state(), c.bucket(), c.workflow(), c.link()));
            }

            List<PrChecksReport.MissingCheck> missing = new ArrayList<>();
            for (String expected : prConfig.checksEsperados()) {
                if (!presentNames.contains(expected)) {
                    String hint = prConfig.checksPistas().getOrDefault(expected, "");
                    missing.add(new PrChecksReport.MissingCheck(expected, hint));
                }
            }

            List<PrChecksReport.FailedLog> failedLogs = new ArrayList<>();
            for (GhClient.CheckItem c : sorted) {
                if (!c.isFail()) {
                    continue;
                }
                String runId = c.runId();
                if (runId.isBlank()) {
                    failedLogs.add(new PrChecksReport.FailedLog(c.name(), "", "", 0, List.of(NOT_ACTIONS)));
                    continue;
                }
                Optional<String> rawLog = gh.viewFailedRunLog(root, runId);
                if (rawLog.isPresent()) {
                    Path saved = saveLogOutsideRepo(repo, runId, rawLog.get());
                    PrLogFilter.Result filtered =
                            PrLogFilter.filter(rawLog.get(), prConfig.logLineasClave(), saved.toString());
                    failedLogs.add(new PrChecksReport.FailedLog(
                            c.name(),
                            runId,
                            saved.toString(),
                            filtered.totalLines(),
                            filtered.combinedLines()));
                }
            }

            PrChecksReport.Status status;
            if (hasFail) {
                status = PrChecksReport.Status.ROJO;
            } else if (!missing.isEmpty()) {
                status = PrChecksReport.Status.FALTA_CHECK;
            } else if (hasPending) {
                status = PrChecksReport.Status.PENDIENTE;
            } else if (hasUnclassified) {
                status = PrChecksReport.Status.SIN_CLASIFICAR;
            } else if (checksOut.noChecksReported() || details.isEmpty()) {
                status = PrChecksReport.Status.SIN_CHECKS;
            } else {
                status = PrChecksReport.Status.VERDE;
            }

            return new PrChecksReport(
                    repo.id(),
                    branch,
                    status,
                    true,
                    "",
                    true,
                    pr.number(),
                    pr.title(),
                    pr.url(),
                    pr.draft(),
                    pr.baseRefName(),
                    checksOut.noChecksReported(),
                    List.copyOf(details),
                    List.copyOf(missing),
                    List.copyOf(failedLogs));
        } catch (GhClient.GhUnavailableException e) {
            return new PrChecksReport(repo.id(), branch, PrChecksReport.Status.SIN_PR,
                    false, e.getMessage(), false, 0, "", "", false, "", false, List.of(), List.of(), List.of());
        }
    }

    private Path saveLogOutsideRepo(RepoConfig repo, String runId, String rawLog) throws IOException {
        Path dir;
        if (config != null && repo != null && repo.id() != null && repo.id().matches("[a-zA-Z0-9._-]+")) {
            dir = config.repoDir(repo.id()).resolve("pr");
        } else {
            Path base = config != null ? config.homeDir() : AppConfig.resolveHomeDir();
            dir = base.resolve("pr-logs");
        }
        Files.createDirectories(dir);
        Path target = dir.resolve("run-" + runId + "-failed.log");
        Files.writeString(target, rawLog, StandardCharsets.UTF_8);
        return target;
    }

    private static int bucketPriority(GhClient.CheckItem item) {
        String b = item.bucket() == null ? "" : item.bucket().toLowerCase(Locale.ROOT);
        if ("fail".equals(b) || "cancel".equals(b)) {
            return 0;
        }
        if ("pending".equals(b) || item.isUnclassified()) {
            return 1;
        }
        return 2;
    }
}
