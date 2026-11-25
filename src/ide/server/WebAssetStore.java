package ide.server;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Carga recursos estaticos de la interfaz web desde el classpath o desde src/ide/web/ sin depender de cwd.
 */
public final class WebAssetStore {

    private static final Pattern VALID_ASSET = Pattern.compile("[a-zA-Z0-9._-]+");

    public record Asset(String name, String contentType, byte[] bytes) {}

    private WebAssetStore() {}

    public static Optional<Asset> load(String rawName) throws IOException {
        if (rawName == null || !VALID_ASSET.matcher(rawName).matches() || "..".equals(rawName) || ".".equals(rawName)) {
            return Optional.empty();
        }
        byte[] bytes = loadFromClasspath(rawName);
        if (bytes == null) {
            bytes = loadFromSourceTree(rawName);
        }
        if (bytes == null) {
            return Optional.empty();
        }
        return Optional.of(new Asset(rawName, contentTypeFor(rawName), bytes));
    }

    public static boolean hasTraversal(String rawPath) {
        return rawPath != null && (rawPath.contains("..") || rawPath.contains("\\"));
    }

    private static byte[] loadFromClasspath(String name) throws IOException {
        try (InputStream in = WebAssetStore.class.getResourceAsStream("/ide/web/" + name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static byte[] loadFromSourceTree(String name) throws IOException {
        try {
            var codeSource = WebAssetStore.class.getProtectionDomain().getCodeSource();
            if (codeSource == null || codeSource.getLocation() == null) {
                return null;
            }
            Path dir = Path.of(codeSource.getLocation().toURI()).toAbsolutePath().normalize();
            if (Files.isRegularFile(dir)) {
                dir = dir.getParent();
            }
            for (int i = 0; i < 6 && dir != null; i++) {
                Path candidate = dir.resolve("src").resolve("ide").resolve("web").resolve(name);
                if (Files.isRegularFile(candidate)) {
                    return Files.readAllBytes(candidate);
                }
                dir = dir.getParent();
            }
        } catch (URISyntaxException ignored) {
        }
        return null;
    }

    private static String contentTypeFor(String name) {
        if (name.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (name.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (name.endsWith(".js")) {
            return "application/javascript; charset=utf-8";
        }
        if (name.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return "application/octet-stream";
    }
}
