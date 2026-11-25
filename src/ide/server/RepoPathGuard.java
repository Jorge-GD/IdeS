package ide.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Confina rutas relativas a la raiz real de un repositorio, bloqueando traversal, absolutas y symlinks externos.
 */
public final class RepoPathGuard {

    public static final class PathSecurityException extends RuntimeException {
        public PathSecurityException(String message) {
            super(message);
        }
    }

    private RepoPathGuard() {}

    public static Path resolveInside(Path repoRoot, String rawRelative, boolean allowRoot) throws IOException {
        if (repoRoot == null || !Files.isDirectory(repoRoot)) {
            throw new PathSecurityException("Raiz de repositorio invalida");
        }
        Path realRoot = repoRoot.toRealPath();
        if (rawRelative == null) {
            if (allowRoot) {
                return realRoot;
            }
            throw new PathSecurityException("Falta la ruta relativa");
        }
        if (rawRelative.indexOf('\0') >= 0) {
            throw new PathSecurityException("Ruta con caracter nulo");
        }

        String normalized = rawRelative.trim().replace('\\', '/');
        if (normalized.isEmpty() || ".".equals(normalized)) {
            if (allowRoot) {
                return realRoot;
            }
            throw new PathSecurityException("La ruta no puede estar vacia");
        }
        if (normalized.startsWith("/") || hasWindowsDrivePrefix(normalized)) {
            throw new PathSecurityException("Ruta absoluta prohibida: " + rawRelative);
        }

        Path relPath;
        try {
            relPath = Path.of(normalized);
        } catch (RuntimeException e) {
            throw new PathSecurityException("Ruta invalida: " + rawRelative);
        }
        if (relPath.isAbsolute()) {
            throw new PathSecurityException("Ruta absoluta prohibida: " + rawRelative);
        }

        String[] segments = normalized.split("/", -1);
        for (String seg : segments) {
            if ("..".equals(seg)) {
                throw new PathSecurityException("Traversal '..' prohibido: " + rawRelative);
            }
        }

        Path candidate = realRoot.resolve(relPath).normalize();
        if (!candidate.startsWith(realRoot)) {
            throw new PathSecurityException("La ruta sale del repositorio: " + rawRelative);
        }

        Path current = realRoot;
        for (String seg : segments) {
            if (seg.isEmpty() || ".".equals(seg)) {
                continue;
            }
            current = current.resolve(seg);
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                Path realCurrent;
                try {
                    realCurrent = current.toRealPath();
                } catch (IOException e) {
                    throw new PathSecurityException("Enlace simbolico invalido o roto: " + rawRelative);
                }
                if (!realCurrent.startsWith(realRoot)) {
                    throw new PathSecurityException("El enlace simbolico sale del repositorio: " + rawRelative);
                }
                current = realCurrent;
            }
        }
        return current;
    }

    public static boolean isInsideRealRoot(Path realRoot, Path candidate) {
        try {
            return candidate.toRealPath().startsWith(realRoot);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean hasWindowsDrivePrefix(String path) {
        if (path.length() >= 2 && path.charAt(1) == ':') {
            char drive = path.charAt(0);
            return (drive >= 'a' && drive <= 'z') || (drive >= 'A' && drive <= 'Z');
        }
        return false;
    }
}
