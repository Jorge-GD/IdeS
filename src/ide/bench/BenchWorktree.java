package ide.bench;

import ide.AppConfig;

import java.nio.file.Path;
import java.util.UUID;

/**
 * Rutas de los worktrees desechables del banco y nombre corto de un commit.
 */
final class BenchWorktree {

    private BenchWorktree() {}

    static Path newPath(AppConfig config, String prefix) {
        String safe = prefix.replaceAll("[^a-zA-Z0-9._-]", "-");
        return config.benchWorktreesDir().resolve(safe + "-" + UUID.randomUUID().toString().substring(0, 8));
    }

    static String shortSha(String sha) {
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
    }
}
