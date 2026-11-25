package ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class HandoffLinker {

    // Verificado con `copilot instruction list`: Copilot carga automáticamente este fichero en el repo.
    public static final String TARGET_RELATIVE_PATH = ".github/instructions/idefalso-handoff.instructions.md";

    public record LinkResult(Path targetFile, boolean addedToGitExclude) {}

    public LinkResult link(RepoConfig repo, String handoffContent, GitClient git) throws IOException {
        Path target = repo.path().resolve(TARGET_RELATIVE_PATH);
        Files.createDirectories(target.getParent());

        String wrapped = """
                ---
                applyTo: "**"
                ---

                """.concat(handoffContent);
        Files.writeString(target, wrapped, StandardCharsets.UTF_8);

        boolean excluded = git.addToInfoExclude(repo.path(), TARGET_RELATIVE_PATH);
        return new LinkResult(target, excluded);
    }
}
