package ide.nav;

public record IndexStats(
        int totalFiles,
        int parsedFiles,
        int skippedFiles,
        int removedFiles,
        int errorFiles) {
}
