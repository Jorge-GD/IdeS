package ide.bench;

import ide.AgentRunner;
import ide.AppConfig;
import ide.GitClient;
import ide.RepoStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Despacha los subcomandos CLI de 'ide bench <new|run|report>'.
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
            err.println("Uso: bench new <repo> --from-commit <sha> [--bench <banco>] [--id <id>] [--oracle \"<cmd>\"] [--instruction \"<texto>\"] [--mode agente] [--timeout <seg>]");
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

        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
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

        BenchTask task = BenchExecutor.createFromCommit(
                config, repoStore, git, repoId, fromCommit, benchName, taskId,
                oracleCmd, instruction, mode, timeoutSec, out);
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
            err.println("Uso: bench run <banco> [--agente copilot|claude|agy] [--model <m>] [--effort <e>] [--repeat <k>] [--label <etiqueta>] [--preambulo <fichero.md>] [--timeout <seg>]");
            return 1;
        }
        String benchName = args[2];
        String agentName = "copilot";
        String model = "";
        String effort = "";
        int repeat = 1;
        String label = "";
        Path preambleFile = null;
        int timeoutSec = 0;

        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {
                case "--agente" -> agentName = nextArg(args, ++i, "--agente");
                case "--model" -> model = nextArg(args, ++i, "--model");
                case "--effort" -> effort = nextArg(args, ++i, "--effort");
                case "--repeat" -> repeat = parsePositiveInt(nextArg(args, ++i, "--repeat"), "--repeat");
                case "--label" -> label = nextArg(args, ++i, "--label");
                case "--preambulo" -> preambleFile = Path.of(nextArg(args, ++i, "--preambulo"));
                case "--timeout" -> timeoutSec = parsePositiveInt(nextArg(args, ++i, "--timeout"), "--timeout");
                default -> throw new IllegalArgumentException("Opción desconocida en bench run: " + args[i]);
            }
        }

        List<BenchRunRecord> records = BenchExecutor.runBank(
                config, repoStore, git, runner, benchName, agentName, model, effort, repeat, label,
                preambleFile, timeoutSec, out);
        out.println("Completadas " + records.size() + " ejecuciones en el banco '" + benchName + "'.");
        return 0;
    }

    private static int handleReport(
            String[] args,
            AppConfig config,
            PrintStream out,
            PrintStream err) throws IOException {
        if (args.length < 3) {
            err.println("Uso: bench report <banco> [--compare <a> <b>]");
            return 1;
        }
        String benchName = args[2];
        String compareA = "";
        String compareB = "";

        for (int i = 3; i < args.length; i++) {
            if ("--compare".equals(args[i])) {
                if (i + 2 >= args.length) {
                    throw new IllegalArgumentException("Uso: --compare <a> <b>");
                }
                compareA = args[++i];
                compareB = args[++i];
            } else {
                throw new IllegalArgumentException("Opción desconocida en bench report: " + args[i]);
            }
        }

        if (!compareA.isBlank()) {
            BenchReport.ModelSummary sumA = BenchReport.loadSummary(config, benchName, compareA);
            BenchReport.ModelSummary sumB = BenchReport.loadSummary(config, benchName, compareB);
            BenchReport.ComparisonResult cmp = BenchReport.compare(sumA, sumB);
            out.print(BenchReport.formatComparison(benchName, cmp));
            return 0;
        }
        List<BenchReport.ModelSummary> summaries = BenchReport.loadAllSummaries(config, benchName);
        out.print(BenchReport.formatReport(benchName, summaries));
        return 0;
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

    private static void printUsage(PrintStream out) {
        out.println("""
                Uso: bench <subcomando>
                  bench new <repo> --from-commit <sha> [--bench <banco>] [--id <id>] [--oracle "<cmd>"] [--instruction "<texto>"] [--mode agente] [--timeout <seg>]
                  bench run <banco> [--agente copilot|claude|agy] [--model <m>] [--effort <e>] [--repeat <k>] [--label <etiqueta>] [--preambulo <fichero.md>] [--timeout <seg>]
                  bench report <banco> [--compare <a> <b>]""");
    }
}
