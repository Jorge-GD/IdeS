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
            Double accuracy,
            boolean passAll,
            Double meanCredits,
            Double meanSeconds) {}

    public record ModelSummary(
            String label,
            int validTaskCount,
            int totalValidRuns,
            int totalPassedRuns,
            int totalEnvFailures,
            int totalSuspiciousRuns,
            double meanAccuracy,
            double passHatK,
            double standardError,
            double margin95,
            Double meanCredits,
            double meanSeconds,
            Map<String, TaskStat> taskStats) {}

    public record ComparisonResult(
            String labelA,
            String labelB,
            int commonTaskCount,
            double meanDiff,
            double standardError,
            double margin95,
            int winsA,
            int winsB,
            int ties,
            boolean significant,
            String verdict) {}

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
        double sumCredits = 0.0;
        int creditCount = 0;
        double sumSeconds = 0.0;

        for (Map.Entry<String, List<BenchRunRecord>> entry : byTask.entrySet()) {
            String taskId = entry.getKey();
            int passed = 0;
            int valid = 0;
            int env = 0;
            int suspicious = 0;
            double taskCredits = 0.0;
            int taskCreditCount = 0;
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
                Double c = rec.credits();
                if (c != null && Double.isFinite(c)) {
                    taskCredits += c;
                    taskCreditCount++;
                    sumCredits += c;
                    creditCount++;
                }
                taskSeconds += rec.seconds();
                sumSeconds += rec.seconds();
            }

            Double acc = valid > 0 ? (double) passed / valid : null;
            boolean passAll = valid > 0 && passed == valid;
            Double meanTaskCredits = taskCreditCount > 0 ? taskCredits / taskCreditCount : null;
            Double meanTaskSeconds = valid > 0 ? taskSeconds / valid : null;

            taskStats.put(taskId, new TaskStat(
                    taskId, passed, valid, env, suspicious, acc, passAll, meanTaskCredits, meanTaskSeconds));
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
        double meanSeconds = totalValid > 0 ? sumSeconds / totalValid : 0.0;

        return new ModelSummary(
                label, n, totalValid, totalPassed, totalEnv, totalSuspicious,
                meanAcc, passHatK, se, margin95, meanCredits, meanSeconds,
                Collections.unmodifiableMap(taskStats));
    }

    public static ComparisonResult compare(ModelSummary a, ModelSummary b) {
        List<Double> diffs = new ArrayList<>();
        int winsA = 0;
        int winsB = 0;
        int ties = 0;

        for (Map.Entry<String, TaskStat> entry : a.taskStats().entrySet()) {
            TaskStat statA = entry.getValue();
            TaskStat statB = b.taskStats().get(entry.getKey());
            if (statA.accuracy() == null || statB == null || statB.accuracy() == null) {
                continue;
            }
            double diff = statA.accuracy() - statB.accuracy();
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
        double margin95 = Double.isNaN(se) ? Double.NaN : Z_95 * se;
        boolean significant = n >= 2
                && !Double.isNaN(margin95)
                && Math.abs(meanDiff) >= 1e-12
                && Math.abs(meanDiff) >= margin95;
        String verdict = !significant
                ? "sin diferencia"
                : (meanDiff > 0 ? "gana " + a.label() : "gana " + b.label());

        return new ComparisonResult(
                a.label(), b.label(), n, meanDiff, se, margin95,
                winsA, winsB, ties, significant, verdict);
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
            sb.append("Tarea\tAciertos\tAcierto\tpass^k\tCred.\tTiempo(s)\tEntorno\tSospech.\n");
            for (TaskStat t : s.taskStats().values()) {
                String hits = t.passedRuns() + "/" + t.validRuns();
                String accStr = t.accuracy() == null ? "N/A" : formatPct(t.accuracy());
                String passStr = t.accuracy() == null ? "-" : (t.passAll() ? "1.00" : "0.00");
                String credStr = t.meanCredits() == null ? "-" : String.format(Locale.ROOT, "%.4f", t.meanCredits());
                String secStr = t.meanSeconds() == null ? "-" : String.format(Locale.ROOT, "%.2f", t.meanSeconds());
                sb.append(t.taskId()).append('\t')
                        .append(hits).append('\t')
                        .append(accStr).append('\t')
                        .append(passStr).append('\t')
                        .append(credStr).append('\t')
                        .append(secStr).append('\t')
                        .append(t.envFailures()).append('\t')
                        .append(t.suspiciousRuns()).append('\n');
            }
            String errBand = Double.isNaN(s.margin95())
                    ? "N/A (n<2)"
                    : String.format(Locale.ROOT, "±%.1f%% (EE=%.4f)", s.margin95() * 100.0, s.standardError());
            String totalCred = s.meanCredits() == null ? "-" : String.format(Locale.ROOT, "%.4f", s.meanCredits());
            sb.append(String.format(Locale.ROOT,
                    "TOTAL (%d tareas, %d/%d ejecuciones validas): acierto %s %s | pass^k=%.2f | cred. medios=%s | tiempo medio=%.2f s | %d fallo(s) de entorno | %d sospechosa(s)%n",
                    s.validTaskCount(), s.totalPassedRuns(), s.totalValidRuns(),
                    formatPct(s.meanAccuracy()), errBand, s.passHatK(),
                    totalCred, s.meanSeconds(), s.totalEnvFailures(), s.totalSuspiciousRuns()));
        }
        return sb.toString();
    }

    public static String formatComparison(String benchName, ComparisonResult cmp) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "=== Comparacion %s: %s vs %s ===%n",
                benchName, cmp.labelA(), cmp.labelB()));
        String errBand = Double.isNaN(cmp.margin95())
                ? "N/A (n<2)"
                : String.format(Locale.ROOT, "±%.1f%% (EE=%.4f)", cmp.margin95() * 100.0, cmp.standardError());
        sb.append(String.format(Locale.ROOT, "Tareas comunes: %d%n", cmp.commonTaskCount()));
        sb.append(String.format(Locale.ROOT, "Diferencia media (%s - %s): %+.1f%% %s%n",
                cmp.labelA(), cmp.labelB(), cmp.meanDiff() * 100.0, errBand));
        sb.append(String.format(Locale.ROOT, "Por tarea: gana %s=%d, gana %s=%d, empates=%d%n",
                cmp.labelA(), cmp.winsA(), cmp.labelB(), cmp.winsB(), cmp.ties()));
        sb.append("Veredicto: ").append(cmp.verdict()).append('\n');
        return sb.toString();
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
