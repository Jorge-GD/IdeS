package ide.pr;

import ide.RepoConfig;
import ide.RepoStore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Resuelve un repositorio por id registrado o por ruta en disco.
 */
public final class PrRepoResolver {

    private PrRepoResolver() {}

    public static RepoConfig resolve(RepoStore repoStore, String target) throws IOException {
        if (target == null || target.isBlank()) {
            return null;
        }
        if (repoStore != null && repoStore.exists(target)) {
            return repoStore.load(target);
        }
        Path asPath = Path.of(target).toAbsolutePath().normalize();
        if (Files.isDirectory(asPath)) {
            if (repoStore != null) {
                Optional<RepoConfig> registered = repoStore.findByDirectory(asPath);
                if (registered.isPresent()) {
                    return registered.get();
                }
            }
            Path real = asPath.toRealPath();
            String name = real.getFileName() == null ? "repo" : real.getFileName().toString();
            return new RepoConfig(name, real, "", "", "", "");
        }
        return null;
    }
}
