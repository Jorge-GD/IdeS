package ide.pr;

import ide.AppConfig;
import ide.CommandLine;
import ide.ExternalProcess;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cliente unico para invocar 'gh' con tope de tiempo y sin terminal interactivo.
 */
public final class GhClient {

    private static final long TIMEOUT_MS = 30_000L;
    private static final int MAX_LOG_BYTES = 10 * 1024 * 1024;
    private static final Pattern RUN_ID_IN_URL = Pattern.compile("/runs/(\\d+)");

    public static final class GhUnavailableException extends IOException {
        private final String reason;

        public GhUnavailableException(String reason, String message) {
            super(message);
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    public record PrInfo(int number, String title, String url, boolean draft, String baseRefName, String state) {}

    /** Los buckets que gh sabe dar. Cualquier otro (o ninguno) no se puede dar por verde. */
    private static final List<String> KNOWN_BUCKETS = List.of("pass", "fail", "cancel", "pending", "skipping");

    public static boolean isKnownBucket(String bucket) {
        return bucket != null && KNOWN_BUCKETS.contains(bucket.toLowerCase(Locale.ROOT));
    }

    public record CheckItem(String name, String state, String bucket, String workflow, String link) {
        public boolean isUnclassified() {
            return !isKnownBucket(bucket);
        }

        public boolean isFail() {
            String b = bucket.toLowerCase(Locale.ROOT);
            return "fail".equals(b) || "cancel".equals(b);
        }

        public boolean isPending() {
            return "pending".equalsIgnoreCase(bucket);
        }

        public String runId() {
            if (link == null || link.isBlank()) {
                return "";
            }
            Matcher m = RUN_ID_IN_URL.matcher(link);
            return m.find() ? m.group(1) : "";
        }
    }

    public record ChecksOutput(List<CheckItem> checks, boolean noChecksReported) {}

    private final String ghCommand;

    public GhClient(AppConfig config) {
        this(config == null ? "gh" : config.ghCommand());
    }

    public GhClient(String ghCommand) {
        this.ghCommand = ghCommand == null || ghCommand.isBlank() ? "gh" : ghCommand.trim();
    }

    public Optional<PrInfo> viewPr(Path repoRoot) throws IOException, InterruptedException {
        ExternalProcess.Result res = exec(repoRoot,
                List.of("pr", "view", "--json", "number,title,url,isDraft,baseRefName,state"));
        String combined = (res.stdout() + "\n" + res.stderr()).toLowerCase(Locale.ROOT);
        if (res.exitCode() != 0) {
            checkUnavailable(res, combined);
            if (combined.contains("no pull requests found") || combined.contains("no open pull requests")) {
                return Optional.empty();
            }
            throw failed("pr view terminó con código " + res.exitCode() + ": " + firstErr(res));
        }
        String raw = res.stdout().trim();
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> obj = parseJsonObject(raw, "pr view");
        return Optional.of(new PrInfo(
                (int) SimpleJson.lng(obj, "number", 0),
                SimpleJson.str(obj, "title"),
                SimpleJson.str(obj, "url"),
                SimpleJson.bool(obj, "isDraft"),
                SimpleJson.str(obj, "baseRefName"),
                SimpleJson.str(obj, "state")));
    }

    public ChecksOutput prChecks(Path repoRoot) throws IOException, InterruptedException {
        ExternalProcess.Result res = exec(repoRoot,
                List.of("pr", "checks", "--json", "name,state,bucket,workflow,link"));
        String combined = (res.stdout() + "\n" + res.stderr()).toLowerCase(Locale.ROOT);
        checkUnavailable(res, combined);

        if (combined.contains("no checks reported")) {
            return new ChecksOutput(List.of(), true);
        }
        String raw = res.stdout().trim();
        if (raw.isEmpty() && res.exitCode() != 0 && res.exitCode() != 8) {
            throw failed("pr checks terminó con código " + res.exitCode() + ": " + firstErr(res));
        }
        if (raw.isEmpty() || "[]".equals(raw)) {
            return new ChecksOutput(List.of(), true);
        }
        List<Object> arr = parseJsonArray(raw, "pr checks");
        List<CheckItem> items = new ArrayList<>(arr.size());
        for (Object item : arr) {
            if (item instanceof Map<?, ?> rawMap) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) rawMap;
                items.add(new CheckItem(
                        SimpleJson.str(m, "name"),
                        SimpleJson.str(m, "state"),
                        SimpleJson.str(m, "bucket"),
                        SimpleJson.str(m, "workflow"),
                        SimpleJson.str(m, "link")));
            }
        }
        return new ChecksOutput(List.copyOf(items), items.isEmpty());
    }

    public Optional<String> viewFailedRunLog(Path repoRoot, String runId) throws IOException, InterruptedException {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        ExternalProcess.Result res = exec(repoRoot, List.of("run", "view", runId, "--log-failed"));
        if (res.exitCode() != 0 && res.stdout().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(res.stdout());
    }

    /** Unica orden de escritura permitida para gh: crear PR en borrador. */
    public ExternalProcess.Result createDraftPr(Path repoRoot, String title, Path bodyFile, String baseBranch)
            throws IOException, InterruptedException {
        List<String> args = new ArrayList<>();
        args.add("pr");
        args.add("create");
        args.add("--draft");
        args.add("--title");
        args.add(title == null ? "" : title);
        args.add("--body-file");
        args.add(bodyFile.toAbsolutePath().normalize().toString());
        if (baseBranch != null && !baseBranch.isBlank()) {
            args.add("--base");
            args.add(baseBranch.trim());
        }
        return exec(repoRoot, args);
    }

    private ExternalProcess.Result exec(Path repoRoot, List<String> ghArgs)
            throws IOException, InterruptedException {
        List<String> base = CommandLine.splitCommand(ghCommand);
        if (base.isEmpty()) {
            throw new GhUnavailableException("missing", "gh no está configurado");
        }
        List<String> full = new ArrayList<>(base.size() + ghArgs.size());
        full.addAll(base);
        full.addAll(ghArgs);
        List<String> cmd = CommandLine.prepareForExecution(full, ghArgs);
        try {
            ExternalProcess.Result res = ExternalProcess.run(new ExternalProcess.Options(
                    cmd,
                    repoRoot,
                    env -> {
                        env.put("GH_PROMPT_DISABLED", "1");
                        env.put("GIT_TERMINAL_PROMPT", "0");
                    },
                    null,
                    null,
                    null,
                    MAX_LOG_BYTES,
                    TIMEOUT_MS), null);
            if (res.timedOut()) {
                throw failed("no ha contestado en " + (TIMEOUT_MS / 1000) + " s");
            }
            return res;
        } catch (IOException e) {
            String fullMsg = (e.getMessage() == null ? "" : e.getMessage())
                    + (e.getCause() != null && e.getCause().getMessage() != null ? " " + e.getCause().getMessage() : "");
            String msg = fullMsg.toLowerCase(Locale.ROOT);
            if (msg.contains("cannot run program") || msg.contains("no such file")
                    || msg.contains("cannot find the file") || msg.contains("not found")
                    || msg.contains("error=2")) {
                throw new GhUnavailableException("missing",
                        "No se encontró 'gh' en el sistema (" + ghCommand + "). Instálalo para consultar PRs.");
            }
            throw e;
        }
    }

    /** gh respondió, pero no con algo que se pueda usar: un 502, una salida que no es JSON, un cuelgue. */
    private static GhUnavailableException failed(String detail) {
        return new GhUnavailableException("failed", "gh ha fallado: " + detail);
    }

    private static Map<String, Object> parseJsonObject(String raw, String command) throws GhUnavailableException {
        try {
            return SimpleJson.parseObject(raw);
        } catch (IllegalArgumentException e) {
            throw failed(command + " no devolvió JSON: " + abbreviate(raw));
        }
    }

    private static List<Object> parseJsonArray(String raw, String command) throws GhUnavailableException {
        try {
            return SimpleJson.parseArray(raw);
        } catch (IllegalArgumentException e) {
            throw failed(command + " no devolvió JSON: " + abbreviate(raw));
        }
    }

    private static String abbreviate(String raw) {
        String oneLine = raw.replaceAll("\\s+", " ").trim();
        return oneLine.length() > 120 ? oneLine.substring(0, 120) + "…" : oneLine;
    }

    private static void checkUnavailable(ExternalProcess.Result res, String combinedLower)
            throws GhUnavailableException {
        if (res.exitCode() == 0) {
            return;
        }
        if (combinedLower.contains("gh auth login")
                || combinedLower.contains("not logged into")
                || combinedLower.contains("authentication failed")
                || combinedLower.contains("token is invalid")) {
            throw new GhUnavailableException("unauthenticated",
                    "gh no tiene sesión iniciada. Ejecuta 'gh auth login' en tu terminal.");
        }
        if (combinedLower.contains("unknown flag: --json")
                || combinedLower.contains("unknown shorthand flag")
                || combinedLower.contains("accepts 0 arg")) {
            throw new GhUnavailableException("outdated",
                    "Tu versión de gh es demasiado antigua y no admite '--json' en 'pr checks'.");
        }
    }

    private static String firstErr(ExternalProcess.Result res) {
        String e = res.stderr() == null ? "" : res.stderr().trim();
        if (e.isEmpty()) {
            e = res.stdout() == null ? "" : res.stdout().trim();
        }
        return e.isEmpty() ? "sin detalle" : e.split("\\R", 2)[0];
    }
}
