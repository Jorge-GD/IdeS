package ide.bench;

import ide.ExternalProcess;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Evidencias de una ejecucion del banco: lo que cambio el agente (agente.diff) y lo que dijeron el
 * oraculo y la suite (oraculo.log, suite.log). Se guardan en la carpeta del run del agente, que sobrevive
 * al worktree desechable. Un fallo al guardarlas se avisa por la salida y no cambia el veredicto.
 */
public final class BenchEvidence {

    /** Tope por fichero: 1 MB. En un log, stdout y stderr llevan la mitad cada uno. */
    public static final int MAX_BYTES = 1_048_576;

    public static final String DIFF_FILE = "agente.diff";
    public static final String ORACLE_LOG = "oraculo.log";
    public static final String SUITE_LOG = "suite.log";
    public static final String STRONG_LOG = "test-fuerte.log";

    private static final long GIT_TIMEOUT_MS = 60_000L;

    private BenchEvidence() {}

    /**
     * Guarda en runDir el diff del worktree contra baselineCommit, con los ficheros nuevos y sin lo que
     * ignoran .gitignore e info/exclude. Hace git add -A en el worktree: es desechable.
     */
    public static void writeAgentDiff(Path worktree, String baselineCommit, Path runDir, PrintStream out)
            throws InterruptedException {
        try {
            if (!Files.isDirectory(worktree)) {
                throw new IOException("no existe el worktree " + worktree);
            }
            git(worktree, "add", "-A");
            ExternalProcess.Result diff = git(worktree, "-c", "core.quotepath=false",
                    "diff", "--cached", "--no-color", "--no-ext-diff", baselineCommit);
            String text = cutToBytes(diff.stdout(), MAX_BYTES);
            boolean truncated = diff.stdoutTruncated() || text.length() < diff.stdout().length();
            if (truncated) {
                if (text.endsWith("�")) {
                    text = text.substring(0, text.length() - 1);
                }
                text += "\n[agente.diff truncado a 1 MB (" + MAX_BYTES + " bytes); el diff completo pesaba "
                        + diff.stdoutBytes() + " bytes]\n";
            }
            Files.writeString(runDir.resolve(DIFF_FILE), text, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            warn(out, DIFF_FILE, runDir, e);
        }
    }

    /** Guarda el codigo de salida, si se agoto el tiempo, y el stdout y el stderr de un proceso (oraculo o suite). */
    public static void writeProcessLog(Path runDir, String fileName, ExternalProcess.Result res, PrintStream out) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("codigo_salida: ").append(res.exitCode()).append('\n');
            sb.append("tiempo_agotado: ").append(res.timedOut() ? "si" : "no").append('\n');
            appendStream(sb, "stdout", res.stdout(), res.stdoutBytes());
            appendStream(sb, "stderr", res.stderr(), res.stderrBytes());
            Files.writeString(runDir.resolve(fileName), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            warn(out, fileName, runDir, e);
        }
    }

    private static void appendStream(StringBuilder sb, String name, String text, long totalBytes) {
        int maxBytes = MAX_BYTES / 2;
        String kept = cutToBytes(text, maxBytes);
        sb.append("--- ").append(name).append(" ---\n").append(kept);
        if (!kept.isEmpty() && !kept.endsWith("\n")) {
            sb.append('\n');
        }
        if (kept.length() < text.length()) {
            sb.append(String.format(Locale.ROOT, "[%s truncado a %d bytes de %d]%n", name, maxBytes, totalBytes));
        }
    }

    /** Recorta el texto a maxBytes en UTF-8 sin partir un caracter. */
    private static String cutToBytes(String text, int maxBytes) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return text;
        }
        int cut = maxBytes;
        while (cut > 0 && (bytes[cut] & 0xC0) == 0x80) {
            cut--;
        }
        return new String(bytes, 0, cut, StandardCharsets.UTF_8);
    }

    private static ExternalProcess.Result git(Path worktree, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(args.length + 1);
        cmd.add("git");
        cmd.addAll(List.of(args));
        ExternalProcess.Result res = ExternalProcess.run(new ExternalProcess.Options(
                cmd, worktree, null, null, null, null, MAX_BYTES, GIT_TIMEOUT_MS));
        if (res.timedOut() || res.exitCode() != 0) {
            throw new IOException(String.join(" ", cmd) + " fallo ("
                    + (res.timedOut() ? "tiempo agotado" : "codigo " + res.exitCode()) + "): " + res.stderr().strip());
        }
        return res;
    }

    private static void warn(PrintStream out, String fileName, Path runDir, Exception e) {
        String reason = String.valueOf(e.getMessage()).lines().findFirst().orElse(e.getClass().getSimpleName());
        out.println("Aviso: no se pudo guardar " + fileName + " en " + runDir + " (" + reason + ")");
    }
}
