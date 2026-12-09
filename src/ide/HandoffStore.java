package ide;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.stream.Stream;

public final class HandoffStore {

    public sealed interface Proposal permits Proposal.NoChanges, Proposal.Unchanged, Proposal.Rejected, Proposal.Pending {
        Path runDir();
        String statusName();

        record NoChanges(Path runDir) implements Proposal {
            @Override
            public String statusName() {
                return "NO_CHANGES";
            }
        }

        record Unchanged(Path runDir) implements Proposal {
            @Override
            public String statusName() {
                return "UNCHANGED";
            }
        }

        record Rejected(Path runDir, String error) implements Proposal {
            @Override
            public String statusName() {
                return "REJECTED";
            }
        }

        record Pending(Path runDir, String proposedContent, String diff, int removedTrampas, int removedDecisiones)
                implements Proposal {
            @Override
            public String statusName() {
                return "PENDING";
            }
        }
    }

    public static final int MAX_HISTORY = 20;
    private static final DateTimeFormatter HISTORY_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final AppConfig config;
    private final HandoffValidator validator = new HandoffValidator();

    public HandoffStore(AppConfig config) {
        this.config = config;
    }

    public String read(String repoId) throws IOException {
        return Files.readString(config.handoffFile(repoId), StandardCharsets.UTF_8);
    }

    public String readGlobalInstructions() throws IOException {
        return readOptional(config.globalInstructionsFile());
    }

    public String readRepoInstructions(String repoId) throws IOException {
        return readOptional(config.repoInstructionsFile(repoId));
    }

    private static String readOptional(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    public List<Path> listHistory(String repoId) throws IOException {
        Path historyDir = config.historyDir(repoId);
        if (!Files.isDirectory(historyDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(historyDir)) {
            return files.filter(HandoffStore::isHandoffArchive)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
    }

    public void applyWithHistory(String repoId, String newContent) throws IOException {
        Path handoffFile = config.handoffFile(repoId);
        Path historyDir = config.historyDir(repoId);
        Files.createDirectories(historyDir);

        if (Files.isRegularFile(handoffFile)) {
            String previous = Files.readString(handoffFile, StandardCharsets.UTF_8);
            Path archiveFile = allocateHistoryFile(historyDir);
            Files.writeString(archiveFile, previous, StandardCharsets.UTF_8);
            pruneHistory(historyDir);
        }

        AppConfig.writeStringAtomically(handoffFile, newContent);
    }

    public Proposal prepareProposal(
            String repoId,
            String agentOutput,
            Path runDir,
            int maxBytes,
            GitClient git) throws IOException, InterruptedException {
        String trimmedRaw = agentOutput == null ? "" : agentOutput.trim().replace("`", "");
        if ("SIN_CAMBIOS".equals(trimmedRaw)) {
            recordValidation(runDir, "NO_CHANGES", null);
            return new Proposal.NoChanges(runDir);
        }

        HandoffValidator.ValidationResult validation = validator.validate(agentOutput, maxBytes);
        if (!validation.valid()) {
            recordValidation(runDir, "REJECTED", validation.error());
            return new Proposal.Rejected(runDir, validation.error());
        }

        Path currentFile = config.handoffFile(repoId);
        String currentContent = Files.isRegularFile(currentFile)
                ? Files.readString(currentFile, StandardCharsets.UTF_8)
                : "";
        Path proposedFile = Files.createTempFile(
                currentFile.getParent(),
                "handoff.proposed." + ProcessHandle.current().pid() + ".",
                ".md"
        );
        String diff;
        try {
            Files.writeString(proposedFile, validation.content(), StandardCharsets.UTF_8);
            diff = git.diffNoIndex(currentFile, proposedFile);
        } finally {
            Files.deleteIfExists(proposedFile);
        }

        if (diff.isBlank()) {
            recordValidation(runDir, "UNCHANGED", null);
            return new Proposal.Unchanged(runDir);
        }

        int removedTrampas = countRemovedSectionLines(currentContent, validation.content(), "## Trampas");
        int removedDecisiones = countRemovedSectionLines(currentContent, validation.content(), "## Decisiones");
        return new Proposal.Pending(runDir, validation.content(), diff, removedTrampas, removedDecisiones);
    }

    public void applyValidatedProposal(String repoId, String proposedContent, Path runDir, int maxBytes)
            throws IOException {
        HandoffValidator.ValidationResult validation = validator.validateContent(proposedContent, maxBytes);
        if (!validation.valid()) {
            throw new IllegalArgumentException("Propuesta de handoff invalida: " + validation.error());
        }
        applyWithHistory(repoId, validation.content());
        recordValidation(runDir, "APPLIED", null);
    }

    public void markProposalDiscarded(Path runDir) throws IOException {
        recordValidation(runDir, "DISCARDED", null);
    }

    public boolean reviewAndApply(
            String repoId,
            String agentOutput,
            Path runDir,
            int maxBytes,
            GitClient git,
            BufferedReader in,
            PrintStream out,
            PrintStream err) throws IOException, InterruptedException {
        Proposal proposal = prepareProposal(repoId, agentOutput, runDir, maxBytes, git);
        return presentAndApply(repoId, proposal, maxBytes, in, out, err);
    }

    public boolean presentAndApply(
            String repoId,
            Proposal proposal,
            int maxBytes,
            BufferedReader in,
            PrintStream out,
            PrintStream err) throws IOException {
        if (proposal == null) {
            return false;
        }
        return switch (proposal) {
            case Proposal.NoChanges _, Proposal.Unchanged _ -> {
                out.println("Sin cambios en el handoff.");
                yield false;
            }
            case Proposal.Rejected r -> {
                err.println("AVISO: Handoff propuesto descartado: " + r.error());
                yield false;
            }
            case Proposal.Pending p -> {
                out.println(p.diff());
                printDeletionWarning(p.removedTrampas(), p.removedDecisiones(), out);
                out.print("¿Aplicar? [s/N] ");
                out.flush();

                String answer = in.readLine();
                String normalized = answer == null ? "" : answer.trim().toLowerCase(Locale.ROOT);
                if ("s".equals(normalized) || "si".equals(normalized) || "sí".equals(normalized)) {
                    applyValidatedProposal(repoId, p.proposedContent(), p.runDir(), maxBytes);
                    out.println("Handoff actualizado.");
                    yield true;
                }

                markProposalDiscarded(p.runDir());
                out.println("Cambio descartado.");
                yield false;
            }
        };
    }

    private static Path allocateHistoryFile(Path historyDir) {
        String base = HISTORY_TS.format(LocalDateTime.now());
        Path candidate = historyDir.resolve(base + ".md");
        int seq = 1;
        while (Files.exists(candidate)) {
            candidate = historyDir.resolve(base + "-" + seq + ".md");
            seq++;
        }
        return candidate;
    }

    private static void pruneHistory(Path historyDir) throws IOException {
        try (Stream<Path> files = Files.list(historyDir)) {
            List<Path> sorted = files.filter(HandoffStore::isHandoffArchive)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            int excess = sorted.size() - MAX_HISTORY;
            for (int i = 0; i < excess; i++) {
                Files.deleteIfExists(sorted.get(i));
            }
        }
    }

    private static void printDeletionWarning(int removedTrampas, int removedDecisiones, PrintStream out) {
        int total = removedTrampas + removedDecisiones;
        if (total > 0) {
            out.println("AVISO: borra " + total + (total == 1 ? " línea" : " líneas")
                    + " de Trampas/Decisiones (Trampas: " + removedTrampas
                    + ", Decisiones: " + removedDecisiones + ").");
        }
    }

    private static int countRemovedSectionLines(String currentContent, String proposedContent, String sectionHeading) {
        List<String> currentLines = extractSectionLines(currentContent, sectionHeading);
        List<String> proposedLines = extractSectionLines(proposedContent, sectionHeading);
        int removed = 0;
        for (String line : currentLines) {
            if (!proposedLines.contains(line)) {
                removed++;
            }
        }
        return removed;
    }

    private static List<String> extractSectionLines(String content, String sectionHeading) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String[] lines = content.replace("\r\n", "\n").split("\n", -1);
        boolean inside = false;
        List<String> result = new java.util.ArrayList<>();
        for (String raw : lines) {
            String trimmed = raw.trim();
            if (trimmed.equals(sectionHeading)) {
                inside = true;
                continue;
            }
            if (inside && trimmed.startsWith("## ")) {
                break;
            }
            if (inside && !trimmed.isEmpty()
                    && !trimmed.equals("- (ninguna registrada todavía)")
                    && !trimmed.equals("- Ninguna registrada")) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private static boolean isHandoffArchive(Path file) {
        return Files.isRegularFile(file) && !file.getFileName().toString().startsWith("chat-");
    }

    private static void recordValidation(Path runDir, String status, String reason) throws IOException {
        if (runDir == null) {
            return;
        }
        Path metaFile = runDir.resolve("meta.properties");
        Properties meta = new Properties();
        if (Files.isRegularFile(metaFile)) {
            try (var reader = Files.newBufferedReader(metaFile, StandardCharsets.UTF_8)) {
                meta.load(reader);
            }
        }
        meta.setProperty("handoffValidation", status);
        if (reason != null) {
            meta.setProperty("handoffValidationError", reason);
        }
        try (var writer = Files.newBufferedWriter(metaFile, StandardCharsets.UTF_8)) {
            meta.store(writer, null);
        }
    }
}
