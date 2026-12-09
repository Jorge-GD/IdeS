package ide.bench;

import ide.AppConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Calcula estadisticas por tarea y modelo (acierto, pass^k, EE Miller 2024) y comparaciones por parejas.
 */
public final class BenchReport {

    public static final double Z_95 = 1.96;

    public record TaskStat(
            String taskId,
            int passedRuns,
            int validRuns,
            int envFailures,
            int suspiciousRuns,
            int suitePassedRuns,
            int suiteMeasuredRuns,
            Double accuracy,
            boolean passAll,
            Double meanCredits,
            Double meanInputTokens,
            Double meanCacheReadTokens,
            Double meanCacheWriteTokens,
            Double meanOutputTokens,
            Double meanTokens,
            Double meanTurns,
            Double meanCostUsd,
            Double meanSeconds) {}

    public record ModelSummary(
            String label,
            int validTaskCount,
            int totalValidRuns,
            int totalPassedRuns,
            int totalEnvFailures,
            int totalSuspiciousRuns,
            int totalSuitePassed,
            int totalSuiteMeasured,
            double meanAccuracy,
            double passHatK,
            double standardError,
            double margin95,
            Double meanCredits,
            Double meanInputTokens,
            Double meanCacheReadTokens,
            Double meanCacheWriteTokens,
            Double meanOutputTokens,
            Double meanTokens,
            Double meanTurns,
            Double meanCostUsd,
            Double totalCostUsd,
            double meanSeconds,
            Map<String, TaskStat> taskStats) {}

    public record RelativeMetricDiff(
            int taskCount,
            double meanRelChange,
            double standardError,
            double margin,
            int lowerCount,
            int higherCount,
            int equalCount,
            boolean significant,
            String verdict) {}

    public record SuiteDiff(
            int taskCount, double meanDiff, double standardError, double margin, boolean significant, String verdict) {}

    public record ComparisonResult(
            String labelA,
            String labelB,
            double z,
            int commonTaskCount,
            double meanDiff,
            double standardError,
            double margin,
            int winsA,
            int winsB,
            int ties,
            boolean significant,
            String verdict,
            SuiteDiff suiteDiff,
            RelativeMetricDiff secondsDiff,
            RelativeMetricDiff tokensDiff,
            RelativeMetricDiff costUsdDiff) {}

    private BenchReport() {}

    public static List<ModelSummary> loadAllSummaries(AppConfig config, String benchName) throws IOException {
        Path benchDir = config.benchDir(benchName);
        List<BenchTask> tasks = BenchTask.loadAll(benchDir);
        Path runsDir = config.benchRunsDir(benchName);
        if (!Files.isDirectory(runsDir)) {
            return List.of();
        }
        List<Path> jsonlFiles;
        try (Stream<Path> s = Files.list(runsDir)) {
            jsonlFiles = s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".jsonl"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
        List<ModelSummary> out = new ArrayList<>(jsonlFiles.size());
        for (Path file : jsonlFiles) {
            String fileName = file.getFileName().toString();
            String label = fileName.substring(0, fileName.length() - ".jsonl".length());
            out.add(summarize(label, tasks, BenchRunRecord.loadAll(file)));
        }
        return out;
    }

    public static ModelSummary loadSummary(AppConfig config, String benchName, String label) throws IOException {
        Path benchDir = config.benchDir(benchName);
        List<BenchTask> tasks = BenchTask.loadAll(benchDir);
        Path file = config.benchRunFile(benchName, label);
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException(
                    "No existen resultados para '" + label + "' en " + config.benchRunsDir(benchName));
        }
        return summarize(label, tasks, BenchRunRecord.loadAll(file));
    }

    public static ModelSummary summarize(String label, List<BenchTask> tasks, List<BenchRunRecord> records) {
        Map<String, List<BenchRunRecord>> byTask = new LinkedHashMap<>();
        if (tasks != null) {
            for (BenchTask t : tasks) {
                byTask.put(t.id(), new ArrayList<>());
            }
        }
        if (records != null) {
            for (BenchRunRecord r : records) {
                byTask.computeIfAbsent(r.taskId(), k -> new ArrayList<>()).add(r);
            }
        }

        Map<String, TaskStat> taskStats = new LinkedHashMap<>();
        List<Double> accuracies = new ArrayList<>();
        int passAllCount = 0;
        int totalValid = 0;
        int totalPassed = 0;
        int totalEnv = 0;
        int totalSuspicious = 0;
        int totalSuitePassed = 0;
        int totalSuiteMeasured = 0;
        double sumCredits = 0.0;
        int creditCount = 0;
        double sumInTok = 0.0;
        int inTokCount = 0;
        double sumCrTok = 0.0;
        int crTokCount = 0;
        double sumCwTok = 0.0;
        int cwTokCount = 0;
        double sumOutTok = 0.0;
        int outTokCount = 0;
        double sumTokens = 0.0;
        int tokenCount = 0;
        double sumTurns = 0.0;
        int turnsCount = 0;
        double sumCostUsd = 0.0;
        int costCount = 0;
        double sumSeconds = 0.0;

        for (Map.Entry<String, List<BenchRunRecord>> entry : byTask.entrySet()) {
            String taskId = entry.getKey();
            int passed = 0;
            int valid = 0;
            int env = 0;
            int suspicious = 0;
            int suitePassed = 0;
            int suiteMeasured = 0;
            double taskCredits = 0.0;
            int taskCreditCount = 0;
            double taskInTok = 0.0;
            int taskInTokCount = 0;
            double taskCrTok = 0.0;
            int taskCrTokCount = 0;
            double taskCwTok = 0.0;
            int taskCwTokCount = 0;
            double taskOutTok = 0.0;
            int taskOutTokCount = 0;
            double taskTokens = 0.0;
            int taskTokenCount = 0;
            double taskTurns = 0.0;
            int taskTurnsCount = 0;
            double taskCostUsd = 0.0;
            int taskCostCount = 0;
            double taskSeconds = 0.0;

            for (BenchRunRecord rec : entry.getValue()) {
                if (rec.envFailure()) {
                    env++;
                    totalEnv++;
                    continue;
                }
                valid++;
                totalValid++;
                if (rec.passed()) {
                    passed++;
                    totalPassed++;
                }
                if (rec.suspicious()) {
                    suspicious++;
                    totalSuspicious++;
                }
                if (rec.suitePassed() != null) {
                    suiteMeasured++;
                    totalSuiteMeasured++;
                    if (rec.suitePassed()) {
                        suitePassed++;
                        totalSuitePassed++;
                    }
                }
                Double c = rec.credits();
                if (c != null && Double.isFinite(c)) {
                    taskCredits += c;
                    taskCreditCount++;
                    sumCredits += c;
                    creditCount++;
                }
                if (rec.inputTokens() != null) {
                    long v = rec.inputTokens();
                    taskInTok += v;
                    taskInTokCount++;
                    sumInTok += v;
                    inTokCount++;
                }
                if (rec.cacheReadTokens() != null) {
                    long v = rec.cacheReadTokens();
                    taskCrTok += v;
                    taskCrTokCount++;
                    sumCrTok += v;
                    crTokCount++;
                }
                if (rec.cacheWriteTokens() != null) {
                    long v = rec.cacheWriteTokens();
                    taskCwTok += v;
                    taskCwTokCount++;
                    sumCwTok += v;
                    cwTokCount++;
                }
                if (rec.outputTokens() != null) {
                    long v = rec.outputTokens();
                    taskOutTok += v;
                    taskOutTokCount++;
                    sumOutTok += v;
                    outTokCount++;
                }
                Long tok = rec.totalTokens();
                if (tok != null) {
                    taskTokens += tok;
                    taskTokenCount++;
                    sumTokens += tok;
                    tokenCount++;
                }
                if (rec.turns() != null && !"agy".equalsIgnoreCase(rec.agent())) {
                    int tr = rec.turns();
                    taskTurns += tr;
                    taskTurnsCount++;
                    sumTurns += tr;
                    turnsCount++;
                }
                Double usd = rec.costUsd();
                if (usd != null && Double.isFinite(usd)) {
                    taskCostUsd += usd;
                    taskCostCount++;
                    sumCostUsd += usd;
                    costCount++;
                }
                taskSeconds += rec.seconds();
                sumSeconds += rec.seconds();
            }

            Double acc = valid > 0 ? (double) passed / valid : null;
            boolean passAll = valid > 0 && passed == valid;
            Double meanTaskCredits = taskCreditCount > 0 ? taskCredits / taskCreditCount : null;
            Double meanTaskInTok = taskInTokCount > 0 ? taskInTok / taskInTokCount : null;
            Double meanTaskCrTok = taskCrTokCount > 0 ? taskCrTok / taskCrTokCount : null;
            Double meanTaskCwTok = taskCwTokCount > 0 ? taskCwTok / taskCwTokCount : null;
            Double meanTaskOutTok = taskOutTokCount > 0 ? taskOutTok / taskOutTokCount : null;
            Double meanTaskTokens = taskTokenCount > 0 ? taskTokens / taskTokenCount : null;
            Double meanTaskTurns = taskTurnsCount > 0 ? taskTurns / taskTurnsCount : null;
            Double meanTaskCostUsd = taskCostCount > 0 ? taskCostUsd / taskCostCount : null;
            Double meanTaskSeconds = valid > 0 ? taskSeconds / valid : null;

            taskStats.put(taskId, new TaskStat(
                    taskId, passed, valid, env, suspicious, suitePassed, suiteMeasured, acc, passAll,
                    meanTaskCredits, meanTaskInTok, meanTaskCrTok, meanTaskCwTok, meanTaskOutTok,
                    meanTaskTokens, meanTaskTurns, meanTaskCostUsd, meanTaskSeconds));
            if (acc != null) {
                accuracies.add(acc);
                if (passAll) {
                    passAllCount++;
                }
            }
        }

        int n = accuracies.size();
        double meanAcc = n > 0 ? mean(accuracies) : 0.0;
        double passHatK = n > 0 ? (double) passAllCount / n : 0.0;
        double se = standardError(accuracies);
        double margin95 = Double.isNaN(se) ? Double.NaN : Z_95 * se;
        Double meanCredits = creditCount > 0 ? sumCredits / creditCount : null;
        Double meanInTok = inTokCount > 0 ? sumInTok / inTokCount : null;
        Double meanCrTok = crTokCount > 0 ? sumCrTok / crTokCount : null;
        Double meanCwTok = cwTokCount > 0 ? sumCwTok / cwTokCount : null;
        Double meanOutTok = outTokCount > 0 ? sumOutTok / outTokCount : null;
        Double meanTokens = tokenCount > 0 ? sumTokens / tokenCount : null;
        Double meanTurns = turnsCount > 0 ? sumTurns / turnsCount : null;
        Double meanCostUsd = costCount > 0 ? sumCostUsd / costCount : null;
        Double totalCostUsd = costCount > 0 ? sumCostUsd : null;
        double meanSeconds = totalValid > 0 ? sumSeconds / totalValid : 0.0;

        return new ModelSummary(
                label, n, totalValid, totalPassed, totalEnv, totalSuspicious,
                totalSuitePassed, totalSuiteMeasured, meanAcc, passHatK, se, margin95, meanCredits,
                meanInTok, meanCrTok, meanCwTok, meanOutTok, meanTokens, meanTurns,
                meanCostUsd, totalCostUsd, meanSeconds,
                Collections.unmodifiableMap(taskStats));
    }

    public static ComparisonResult compare(ModelSummary a, ModelSummary b) {
        return compare(a, b, Z_95);
    }

    /**
     * Compara dos etiquetas por tareas comunes. El intervalo es +-z*EE: 1,96 para una comparacion y
     * mayor (p. ej. 2,5 con Bonferroni para 4) cuando se fijan varias antes de medir.
     */
    public static ComparisonResult compare(ModelSummary a, ModelSummary b, double z) {
        if (!(z > 0.0) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("z debe ser un numero > 0: " + z);
        }
        PairedDiff accuracy = pairedDiff(a, b, z, TaskStat::accuracy);
        String verdict = verdictFor(accuracy, a.label(), b.label());
        PairedDiff suite = pairedDiff(a, b, z, BenchReport::suiteRate);
        SuiteDiff suiteDiff = suite.n() == 0 ? null : new SuiteDiff(
                suite.n(), suite.mean(), suite.se(), suite.margin(),
                suite.significant(), verdictFor(suite, a.label(), b.label()));

        return new ComparisonResult(
                a.label(), b.label(), z, accuracy.n(), accuracy.mean(), accuracy.se(), accuracy.margin(),
                accuracy.winsA(), accuracy.winsB(), accuracy.ties(), accuracy.significant(), verdict,
                suiteDiff,
                compareRelativeMetric(a, b, z, TaskStat::meanSeconds),
                compareRelativeMetric(a, b, z, TaskStat::meanTokens),
                compareRelativeMetric(a, b, z, TaskStat::meanCostUsd));
    }

    private record PairedDiff(
            int n, double mean, double se, double margin, int winsA, int winsB, int ties, boolean significant) {}

    private static PairedDiff pairedDiff(
            ModelSummary a, ModelSummary b, double z, Function<TaskStat, Double> rate) {
        List<Double> diffs = new ArrayList<>();
        int winsA = 0;
        int winsB = 0;
        int ties = 0;
        for (Map.Entry<String, TaskStat> entry : a.taskStats().entrySet()) {
            TaskStat statB = b.taskStats().get(entry.getKey());
            Double rateA = rate.apply(entry.getValue());
            Double rateB = statB == null ? null : rate.apply(statB);
            if (rateA == null || rateB == null) {
                continue;
            }
            double diff = rateA - rateB;
            diffs.add(diff);
            if (diff > 1e-12) {
                winsA++;
            } else if (diff < -1e-12) {
                winsB++;
            } else {
                ties++;
            }
        }
        int n = diffs.size();
        double meanDiff = n > 0 ? mean(diffs) : 0.0;
        double se = standardError(diffs);
        double margin = Double.isNaN(se) ? Double.NaN : z * se;
        return new PairedDiff(n, meanDiff, se, margin, winsA, winsB, ties, isSignificant(n, meanDiff, margin));
    }

    private static boolean isSignificant(int n, double mean, double margin) {
        return n >= 2 && !Double.isNaN(margin) && Math.abs(mean) >= 1e-12 && Math.abs(mean) >= margin;
    }

    private static String verdictFor(PairedDiff diff, String labelA, String labelB) {
        if (!diff.significant()) {
            return "sin diferencia";
        }
        return diff.mean() > 0 ? "gana " + labelA : "gana " + labelB;
    }

    private static Double suiteRate(TaskStat t) {
        return t.suiteMeasuredRuns() == 0 ? null : (double) t.suitePassedRuns() / t.suiteMeasuredRuns();
    }

    private static RelativeMetricDiff compareRelativeMetric(
            ModelSummary a,
            ModelSummary b,
            double z,
            Function<TaskStat, Double> getter) {
        List<Double> rels = new ArrayList<>();
        int lower = 0;
        int higher = 0;
        int equal = 0;
        for (Map.Entry<String, TaskStat> entry : a.taskStats().entrySet()) {
            TaskStat statA = entry.getValue();
            TaskStat statB = b.taskStats().get(entry.getKey());
            if (statA == null || statB == null) {
                continue;
            }
            Double valA = getter.apply(statA);
            Double valB = getter.apply(statB);
            if (valA == null || valB == null || !Double.isFinite(valA) || !Double.isFinite(valB) || valA <= 0.0) {
                continue;
            }
            double rel = (valB - valA) / valA;
            rels.add(rel);
            if (rel < -1e-12) {
                lower++;
            } else if (rel > 1e-12) {
                higher++;
            } else {
                equal++;
            }
        }
        if (rels.isEmpty()) {
            return null;
        }
        int n = rels.size();
        double meanRel = mean(rels);
        double se = standardError(rels);
        double margin = Double.isNaN(se) ? Double.NaN : z * se;
        boolean significant = isSignificant(n, meanRel, margin);
        String verdict = !significant
                ? "sin diferencia"
                : (meanRel < 0 ? "menor en " + b.label() : "menor en " + a.label());
        return new RelativeMetricDiff(n, meanRel, se, margin, lower, higher, equal, significant, verdict);
    }

    public static String formatReport(String benchName, List<ModelSummary> summaries) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== Banco ").append(benchName).append(" ===\n");
        if (summaries.isEmpty()) {
            sb.append("(sin ejecuciones registradas en runs/)\n");
            return sb.toString();
        }
        for (ModelSummary s : summaries) {
            sb.append("\nModelo/etiqueta: ").append(s.label()).append('\n');
            sb.append("Tarea\tAciertos\tAcierto\tpass^k\tCred.\tEnt.\tCacheL\tCacheE\tSal.\tTokens\tTurnos\tUSD\tTiempo(s)\tSuite\tEntorno\tSospech.\n");
            for (TaskStat t : s.taskStats().values()) {
                String hits = t.passedRuns() + "/" + t.validRuns();
                String accStr = t.accuracy() == null ? "N/A" : formatPct(t.accuracy());
                String passStr = t.accuracy() == null ? "-" : (t.passAll() ? "1.00" : "0.00");
                String credStr = t.meanCredits() == null ? "-" : String.format(Locale.ROOT, "%.4f", t.meanCredits());
                String inStr = formatRounded(t.meanInputTokens());
                String crStr = formatRounded(t.meanCacheReadTokens());
                String cwStr = formatRounded(t.meanCacheWriteTokens());
                String outStr = formatRounded(t.meanOutputTokens());
                String tokStr = formatRounded(t.meanTokens());
                String turnsStr = t.meanTurns() == null ? "—" : String.format(Locale.ROOT, "%.1f", t.meanTurns());
                String usdStr = t.meanCostUsd() == null ? "-" : String.format(Locale.ROOT, "$%.4f", t.meanCostUsd());
                String secStr = t.meanSeconds() == null ? "-" : String.format(Locale.ROOT, "%.2f", t.meanSeconds());
                String suiteStr = t.suiteMeasuredRuns() == 0 ? "-" : t.suitePassedRuns() + "/" + t.suiteMeasuredRuns();
                sb.append(t.taskId()).append('\t')
                        .append(hits).append('\t')
                        .append(accStr).append('\t')
                        .append(passStr).append('\t')
                        .append(credStr).append('\t')
                        .append(inStr).append('\t')
                        .append(crStr).append('\t')
                        .append(cwStr).append('\t')
                        .append(outStr).append('\t')
                        .append(tokStr).append('\t')
                        .append(turnsStr).append('\t')
                        .append(usdStr).append('\t')
                        .append(secStr).append('\t')
                        .append(suiteStr).append('\t')
                        .append(t.envFailures()).append('\t')
                        .append(t.suspiciousRuns()).append('\n');
            }
            String errBand = Double.isNaN(s.margin95())
                    ? "N/A (n<2)"
                    : String.format(Locale.ROOT, "±%.1f%% (EE=%.4f)", s.margin95() * 100.0, s.standardError());
            String totalCred = s.meanCredits() == null ? "-" : String.format(Locale.ROOT, "%.4f", s.meanCredits());
            String totalTok = formatRounded(s.meanTokens());
            String tokBreakdown = s.meanTokens() == null ? ""
                    : String.format(Locale.ROOT, " (ent=%s, cacheL=%s, cacheE=%s, sal=%s)",
                            formatRounded(s.meanInputTokens()),
                            formatRounded(s.meanCacheReadTokens()),
                            formatRounded(s.meanCacheWriteTokens()),
                            formatRounded(s.meanOutputTokens()));
            String turnsPart = s.meanTurns() == null ? "—"
                    : String.format(Locale.ROOT, "%.1f", s.meanTurns());
            String costPart = s.meanCostUsd() == null ? ""
                    : String.format(Locale.ROOT, " | coste medio=$%.4f (total $%.4f)",
                            s.meanCostUsd(), s.totalCostUsd());
            String suitePart = s.totalSuiteMeasured() == 0 ? ""
                    : String.format(Locale.ROOT, " | suite_pasa=%d/%d", s.totalSuitePassed(), s.totalSuiteMeasured());
            sb.append(String.format(Locale.ROOT,
                    "TOTAL (%d tareas, %d/%d ejecuciones validas): acierto %s %s | pass^k=%.2f | cred. medios=%s | tokens medios=%s%s | turnos medios=%s%s | tiempo medio=%.2f s%s | %d fallo(s) de entorno | %d sospechosa(s)%n",
                    s.validTaskCount(), s.totalPassedRuns(), s.totalValidRuns(),
                    formatPct(s.meanAccuracy()), errBand, s.passHatK(),
                    totalCred, totalTok, tokBreakdown, turnsPart, costPart, s.meanSeconds(), suitePart,
                    s.totalEnvFailures(), s.totalSuspiciousRuns()));
        }
        return sb.toString();
    }

    /**
     * Los falsos verdes de un brazo con test del modelo fuerte: ejecuciones en que pasa ese test y falla el juez.
     * Solo cuentan las ejecuciones validas (sin fallo de entorno) en que el agente tuvo un test.
     */
    public static String formatFalseGreens(String label, List<BenchRunRecord> records) {
        List<BenchRunRecord> withTest = records.stream()
                .filter(r -> !r.envFailure() && r.strongPassed() != null).toList();
        List<BenchRunRecord> falseGreens = withTest.stream()
                .filter(r -> r.strongPassed() && !r.passed()).toList();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "Falsos verdes de '%s': %d de %d ejecuciones (pasa el test del modelo fuerte y falla el juez)%n",
                label, falseGreens.size(), records.size()));
        sb.append(String.format(Locale.ROOT, "Con test del modelo fuerte medido: %d; pasan su test: %d%n",
                withTest.size(), withTest.stream().filter(BenchRunRecord::strongPassed).count()));
        for (BenchRunRecord r : falseGreens) {
            sb.append(String.format(Locale.ROOT, "  %s rep %d (clase %s)%n", r.taskId(), r.repeat(), r.strongKind()));
        }
        return sb.toString();
    }

    public static String formatComparison(String benchName, ComparisonResult cmp) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "=== Comparacion %s: %s vs %s ===%n",
                benchName, cmp.labelA(), cmp.labelB()));
        sb.append(String.format(Locale.ROOT, "Tareas comunes: %d%n", cmp.commonTaskCount()));
        sb.append("Intervalo: ±").append(cmp.z()).append("·EE\n");
        sb.append(String.format(Locale.ROOT, "Diferencia media (%s - %s): %+.1f%% %s%n",
                cmp.labelA(), cmp.labelB(), cmp.meanDiff() * 100.0,
                formatErrorBand(cmp.margin(), cmp.standardError())));
        sb.append(String.format(Locale.ROOT, "Por tarea: gana %s=%d, gana %s=%d, empates=%d%n",
                cmp.labelA(), cmp.winsA(), cmp.labelB(), cmp.winsB(), cmp.ties()));
        sb.append("Veredicto: ").append(cmp.verdict()).append('\n');
        SuiteDiff suite = cmp.suiteDiff();
        if (suite != null) {
            sb.append(String.format(Locale.ROOT, "suite_pasa (%s - %s): %+.1f%% %s | %d tareas | %s%n",
                    cmp.labelA(), cmp.labelB(), suite.meanDiff() * 100.0,
                    formatErrorBand(suite.margin(), suite.standardError()), suite.taskCount(), suite.verdict()));
        }
        if (cmp.secondsDiff() != null || cmp.tokensDiff() != null || cmp.costUsdDiff() != null) {
            sb.append(String.format(Locale.ROOT, "Coste (cambio relativo %s -> %s):%n",
                    cmp.labelA(), cmp.labelB()));
            appendRelMetric(sb, "Segundos", cmp.secondsDiff());
            appendRelMetric(sb, "Tokens", cmp.tokensDiff());
            appendRelMetric(sb, "USD", cmp.costUsdDiff());
        }
        return sb.toString();
    }

    private static void appendRelMetric(StringBuilder sb, String label, RelativeMetricDiff d) {
        if (d == null) {
            return;
        }
        sb.append(String.format(Locale.ROOT, "  %s: %+.1f%% %s | baja en %d/%d tareas | %s%n",
                label, d.meanRelChange() * 100.0, formatErrorBand(d.margin(), d.standardError()),
                d.lowerCount(), d.taskCount(), d.verdict()));
    }

    private static String formatErrorBand(double margin, double standardError) {
        return Double.isNaN(margin)
                ? "N/A (n<2)"
                : String.format(Locale.ROOT, "±%.1f%% (EE=%.4f)", margin * 100.0, standardError);
    }

    private static String formatRounded(Double v) {
        return v == null ? "-" : Long.toString(Math.round(v));
    }

    private static double mean(List<Double> values) {
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        return sum / values.size();
    }

    private static double standardError(List<Double> values) {
        int n = values.size();
        if (n < 2) {
            return Double.NaN;
        }
        double m = mean(values);
        double sq = 0.0;
        for (double v : values) {
            double d = v - m;
            sq += d * d;
        }
        double s = Math.sqrt(sq / (n - 1));
        return s / Math.sqrt(n);
    }

    private static String formatPct(double ratio) {
        return String.format(Locale.ROOT, "%.1f%%", ratio * 100.0);
    }
}
