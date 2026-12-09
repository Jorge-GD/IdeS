package ide.bench;

import ide.AgentRunner;
import ide.AppConfig;
import ide.GitClient;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Despacha los subcomandos CLI de 'ide bench <new|run|check|report>'.
 */
public final class BenchCommand {

    private BenchCommand() {}

    public static int handle(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length < 2) {
            printUsage(err);
            return 1;
        }
        return switch (args[1]) {
            case "new" -> handleNew(args, config, repoStore, git, out, err);
            case "run" -> handleRun(args, config, repoStore, git, runner, out, err);
            case "check" -> handleCheck(args, config, repoStore, git, out, err);
            case "test-escribir" -> handleTestWrite(args, config, repoStore, git, runner, out, err);
            case "test-validar" -> handleTestValidate(args, config, repoStore, git, out, err);
            case "report" -> handleReport(args, config, out, err);
            default -> {
                err.println("Subcomando bench desconocido: " + args[1]);
                printUsage(err);
                yield 1;
            }
        };
    }

    private static int handleNew(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length < 3) {
            err.println(NEW_USAGE);
            return 1;
        }
        String repoId = args[2];
        String fromCommit = "";
        String benchName = "";
        String taskId = "";
        String oracleCmd = "";
        String instruction = "";
        String mode = "agente";
        int timeoutSec = 0;
        boolean hidden = false;
        String suiteCmd = "";
        String suiteMode = BenchTask.SUITE_FULL;

        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
                case "--oculto" -> hidden = true;
                case "--suite" -> suiteCmd = nextArg(args, ++i, "--suite");
                case "--suite-modo" -> suiteMode = nextArg(args, ++i, "--suite-modo");
                case "--from-commit" -> fromCommit = nextArg(args, ++i, "--from-commit");
                case "--bench" -> benchName = nextArg(args, ++i, "--bench");
                case "--id" -> taskId = nextArg(args, ++i, "--id");
                case "--oracle" -> oracleCmd = nextArg(args, ++i, "--oracle");
                case "--instruction" -> instruction = nextArg(args, ++i, "--instruction");
                case "--mode" -> mode = nextArg(args, ++i, "--mode");
                case "--timeout" -> timeoutSec = parsePositiveInt(nextArg(args, ++i, "--timeout"), "--timeout");
                default -> throw new IllegalArgumentException("Opción desconocida en bench new: " + args[i]);
            }
        }
        if (fromCommit.isBlank()) {
            throw new IllegalArgumentException("Falta --from-commit <sha> en bench new");
        }

        BenchTask task = BenchCreator.createFromCommit(
                config, repoStore, git, repoId, fromCommit,
                new BenchCreator.NewSpec(benchName, taskId, oracleCmd, instruction, mode, timeoutSec,
                        hidden, suiteCmd, suiteMode),
                out);
        String effectiveBench = benchName.isBlank() ? repoId : benchName.trim();
        out.println("Tarea '" + task.id() + "' creada en "
                + config.benchTaskFile(effectiveBench, task.id()));
        return 0;
    }

    private static int handleRun(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length < 3) {
            err.println(RUN_USAGE);
            return 1;
        }
        String benchName = args[2];
        String agentName = null;
        String model = null;
        String effort = "";
        int repeat = 1;
        String label = null;
        Path preambleFile = null;
        Path armsFile = null;
        Double usdCap = null;
        int timeoutSec = 0;
        Path tmpDir = null;
        List<String> taskFilter = List.of();
        long maxTmpMib = BenchRunGuard.DEFAULT_MAX_TMP_MIB;
        double minFreeGib = BenchRunGuard.DEFAULT_MIN_FREE_GIB;

        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
                case "--agente" -> agentName = nextArg(args, ++i, "--agente");
                case "--model" -> model = nextArg(args, ++i, "--model");
                case "--effort" -> effort = nextArg(args, ++i, "--effort");
                case "--repeat" -> repeat = parsePositiveInt(nextArg(args, ++i, "--repeat"), "--repeat");
                case "--label" -> label = nextArg(args, ++i, "--label");
                case "--preambulo" -> preambleFile = Path.of(nextArg(args, ++i, "--preambulo"));
                case "--brazos" -> armsFile = Path.of(nextArg(args, ++i, "--brazos"));
                case "--tope-usd" -> usdCap = parsePositiveDouble(nextArg(args, ++i, "--tope-usd"), "--tope-usd");
                case "--timeout" -> timeoutSec = parsePositiveInt(nextArg(args, ++i, "--timeout"), "--timeout");
                case "--tmp-dir" -> tmpDir = Path.of(nextArg(args, ++i, "--tmp-dir"));
                case "--tareas" -> taskFilter = parseCsv(nextArg(args, ++i, "--tareas"), "--tareas");
                case "--max-tmp-mib" -> maxTmpMib = parsePositiveInt(nextArg(args, ++i, "--max-tmp-mib"), "--max-tmp-mib");
                case "--min-libre-gib" -> minFreeGib = parsePositiveDouble(nextArg(args, ++i, "--min-libre-gib"), "--min-libre-gib");
                default -> throw new IllegalArgumentException("Opción desconocida en bench run: " + args[i]);
            }
        }

        List<BenchArm> arms;
        if (armsFile != null) {
            if (agentName != null || model != null || label != null || preambleFile != null) {
                throw new IllegalArgumentException(
                        "--brazos no se combina con --agente, --model, --label ni --preambulo: van dentro del fichero.");
            }
            arms = BenchArm.load(armsFile);
        } else {
            String effectiveModel = model == null ? "" : model;
            arms = List.of(new BenchArm(
                    resolveLabel(label, effectiveModel, config.agentModel()),
                    BenchExecutor.normalizeAgentName(agentName),
                    effectiveModel, preambleFile, false, false, null));
        }

        BenchExecutor.RunOptions runOptions = new BenchExecutor.RunOptions(tmpDir, taskFilter, maxTmpMib, minFreeGib);
        List<BenchRunRecord> records = BenchExecutor.runBank(
                config, repoStore, git, runner, benchName, arms, effort, repeat, timeoutSec, usdCap, runOptions, out);
        out.println("Completadas " + records.size() + " ejecuciones en el banco '" + benchName + "'.");
        return 0;
    }

    private static int handleTestWrite(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            AgentRunner runner,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length < 3) {
            err.println(TEST_WRITE_USAGE);
            return 1;
        }
        String agentName = "claude";
        String model = null;
        int timeoutSec = 0;
        Double usdCap = null;
        boolean redo = false;
        BenchExecutor.RunOptions options = BenchExecutor.RunOptions.DEFAULT;
        Path tmpDir = null;
        List<String> taskFilter = List.of();
        long maxTmpMib = BenchRunGuard.DEFAULT_MAX_TMP_MIB;
        double minFreeGib = BenchRunGuard.DEFAULT_MIN_FREE_GIB;
        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
                case "--agente" -> agentName = nextArg(args, ++i, "--agente");
                case "--model" -> model = nextArg(args, ++i, "--model");
                case "--timeout" -> timeoutSec = parsePositiveInt(nextArg(args, ++i, "--timeout"), "--timeout");
                case "--tope-usd" -> usdCap = parsePositiveDouble(nextArg(args, ++i, "--tope-usd"), "--tope-usd");
                case "--rehacer" -> redo = true;
                case "--tmp-dir" -> tmpDir = Path.of(nextArg(args, ++i, "--tmp-dir"));
                case "--tareas" -> taskFilter = parseCsv(nextArg(args, ++i, "--tareas"), "--tareas");
                case "--max-tmp-mib" -> maxTmpMib = parsePositiveInt(nextArg(args, ++i, "--max-tmp-mib"), "--max-tmp-mib");
                case "--min-libre-gib" -> minFreeGib = parsePositiveDouble(nextArg(args, ++i, "--min-libre-gib"), "--min-libre-gib");
                default -> throw new IllegalArgumentException("Opción desconocida en bench test-escribir: " + args[i]);
            }
        }
        options = new BenchExecutor.RunOptions(tmpDir, taskFilter, maxTmpMib, minFreeGib);
        List<StrongTest> written = StrongTestWriter.run(config, repoStore, git, runner, args[2],
                new StrongTestWriter.Request(agentName, model, timeoutSec, usdCap, redo), options, out);
        out.println("Escritos " + written.size() + " tests del modelo fuerte en el banco '" + args[2] + "'.");
        return 0;
    }

    private static int handleTestValidate(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length < 3) {
            err.println(TEST_VALIDATE_USAGE);
            return 1;
        }
        int timeoutSec = 0;
        Path tmpDir = null;
        List<String> taskFilter = List.of();
        long maxTmpMib = BenchRunGuard.DEFAULT_MAX_TMP_MIB;
        double minFreeGib = BenchRunGuard.DEFAULT_MIN_FREE_GIB;
        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
                case "--timeout" -> timeoutSec = parsePositiveInt(nextArg(args, ++i, "--timeout"), "--timeout");
                case "--tmp-dir" -> tmpDir = Path.of(nextArg(args, ++i, "--tmp-dir"));
                case "--tareas" -> taskFilter = parseCsv(nextArg(args, ++i, "--tareas"), "--tareas");
                case "--max-tmp-mib" -> maxTmpMib = parsePositiveInt(nextArg(args, ++i, "--max-tmp-mib"), "--max-tmp-mib");
                case "--min-libre-gib" -> minFreeGib = parsePositiveDouble(nextArg(args, ++i, "--min-libre-gib"), "--min-libre-gib");
                default -> throw new IllegalArgumentException("Opción desconocida en bench test-validar: " + args[i]);
            }
        }
        List<StrongTest> validated = StrongTestValidator.run(config, repoStore, git, args[2], timeoutSec,
                new BenchExecutor.RunOptions(tmpDir, taskFilter, maxTmpMib, minFreeGib), out);
        out.println("Validados " + validated.size() + " tests del modelo fuerte en el banco '" + args[2] + "'.");
        return 0;
    }

    private static int handleCheck(
            String[] args,
            AppConfig config,
            RepoStore repoStore,
            GitClient git,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        if (args.length != 3) {
            err.println("Uso: bench check <banco>");
            return 1;
        }
        return BenchCheck.run(config, repoStore, git, args[2], out);
    }

    private static String resolveLabel(String labelOverride, String modelOverride, String configModel) {
        if (labelOverride != null && !labelOverride.isBlank()) {
            return labelOverride.trim();
        }
        if (modelOverride != null && !modelOverride.isBlank()) {
            return modelOverride.trim();
        }
        if (configModel != null && !configModel.isBlank()) {
            return configModel.trim();
        }
        return "default";
    }

    private static int handleReport(
            String[] args,
            AppConfig config,
            PrintStream out,
            PrintStream err) throws IOException {
        if (args.length < 3) {
            err.println("Uso: bench report <banco> [--compare <a> <b> [--z <valor>]] [--tests-fuertes] [--falsos-verdes <etiqueta>]");
            return 1;
        }
        String benchName = args[2];
        String compareA = "";
        String compareB = "";
        double z = BenchReport.Z_95;
        boolean strongTable = false;
        String falseGreenArm = "";

        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
                case "--tests-fuertes" -> strongTable = true;
                case "--falsos-verdes" -> falseGreenArm = nextArg(args, ++i, "--falsos-verdes");
                case "--compare" -> {
                    if (i + 2 >= args.length) {
                        throw new IllegalArgumentException("Uso: --compare <a> <b>");
                    }
                    compareA = args[++i];
                    compareB = args[++i];
                }
                case "--z" -> z = parsePositiveDouble(nextArg(args, ++i, "--z"), "--z");
                default -> throw new IllegalArgumentException("Opción desconocida en bench report: " + args[i]);
            }
        }
        if (compareA.isBlank() && z != BenchReport.Z_95) {
            throw new IllegalArgumentException("--z solo vale junto a --compare <a> <b>");
        }

        if (strongTable) {
            out.print(StrongTest.formatTable(StrongTest.loadAll(config.benchStrongTestsDir(benchName))));
            return 0;
        }
        if (!falseGreenArm.isBlank()) {
            out.print(BenchReport.formatFalseGreens(falseGreenArm,
                    BenchRunRecord.loadAll(config.benchRunFile(benchName, falseGreenArm))));
            return 0;
        }
        if (!compareA.isBlank()) {
            BenchReport.ModelSummary sumA = BenchReport.loadSummary(config, benchName, compareA);
            BenchReport.ModelSummary sumB = BenchReport.loadSummary(config, benchName, compareB);
            BenchReport.ComparisonResult cmp = BenchReport.compare(sumA, sumB, z);
            out.print(BenchReport.formatComparison(benchName, cmp));
            return 0;
        }
        List<BenchReport.ModelSummary> summaries = BenchReport.loadAllSummaries(config, benchName);
        out.print(BenchReport.formatReport(benchName, summaries));
        return 0;
    }

    private static List<String> parseCsv(String raw, String flag) {
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException(flag + " no contiene tareas válidas: " + raw);
        }
        return List.copyOf(out);
    }

    private static String nextArg(String[] args, int idx, String flag) {
        if (idx >= args.length) {
            throw new IllegalArgumentException("Falta valor para " + flag);
        }
        return args[idx];
    }

    private static int parsePositiveInt(String raw, String flag) {
        try {
            int v = Integer.parseInt(raw.trim());
            if (v <= 0) {
                throw new IllegalArgumentException(flag + " debe ser > 0: " + raw);
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(flag + " inválido: " + raw);
        }
    }

    private static double parsePositiveDouble(String raw, String flag) {
        try {
            double v = Double.parseDouble(raw.trim().replace(',', '.'));
            if (!(v > 0.0) || !Double.isFinite(v)) {
                throw new IllegalArgumentException(flag + " debe ser > 0: " + raw);
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(flag + " inválido: " + raw);
        }
    }

    private static final String NEW_USAGE =
            "Uso: bench new <repo> --from-commit <sha> [--bench <banco>] [--id <id>] [--oracle \"<cmd>\"] [--instruction \"<texto>\"] [--mode agente] [--timeout <seg>] [--oculto] [--suite \"<cmd>\"] [--suite-modo completa|paquetes]";
    private static final String RUN_USAGE =
            "Uso: bench run <banco> [--agente copilot|claude|agy] [--model <m>] [--effort <e>] [--repeat <k>] [--label <etiqueta>] [--preambulo <fichero.md>] [--timeout <seg>]\n"
                    + "     o:  bench run <banco> --brazos <fichero.properties> [--effort <e>] [--repeat <k>] [--timeout <seg>] [--tope-usd <x>]";

    private static final String TEST_WRITE_USAGE =
            "Uso: bench test-escribir <banco> [--agente claude] [--model <m>] [--tareas a,b] [--timeout <seg>] [--tope-usd <x>] [--rehacer] [--tmp-dir <dir>]";
    private static final String TEST_VALIDATE_USAGE =
            "Uso: bench test-validar <banco> [--tareas a,b] [--timeout <seg>] [--tmp-dir <dir>]   (sin tokens)";

    private static void printUsage(PrintStream out) {
        out.println("Uso: bench <subcomando>");
        out.println("  " + NEW_USAGE.substring("Uso: ".length()));
        out.println("  " + RUN_USAGE.substring("Uso: ".length()).replace("\n", "\n  "));
        out.println("  bench check <banco>   (cuenta las tareas que valen como oráculo oculto, sin agentes)");
        out.println("  bench report <banco> [--compare <a> <b> [--z <valor>]] [--tests-fuertes] [--falsos-verdes <etiqueta>]");
        out.println("  " + TEST_WRITE_USAGE.substring("Uso: ".length()));
        out.println("  " + TEST_VALIDATE_USAGE.substring("Uso: ".length()));
    }
}
