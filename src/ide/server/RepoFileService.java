package ide.server;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Operaciones de arbol, lectura, guardado atomico con deteccion de conflictos/encoding/EOL y busqueda en un repo.
 */
public final class RepoFileService {

    public static final Set<String> IGNORED_DIRS = Set.of("target", "build", ".git");
    private static final int MAX_READ_BYTES = 5 * 1024 * 1024;
    private static final int MAX_SEARCH_FILE_BYTES = 2 * 1024 * 1024;
    private static final int DEFAULT_SEARCH_LIMIT = 100;
    private static final int MAX_SEARCH_LIMIT = 500;
    private static final SecureRandom RANDOM = new SecureRandom();

    public static final class FileConflictException extends RuntimeException {
        private final long actualMtime;

        public FileConflictException(String message, long actualMtime) {
            super(message);
            this.actualMtime = actualMtime;
        }

        public long actualMtime() {
            return actualMtime;
        }
    }

    public static final class UnsupportedMediaException extends RuntimeException {
        public UnsupportedMediaException(String message) {
            super(message);
        }
    }

    public record TreeEntry(String name, String path, boolean dir, long size, long mtime) {}

    public record FileContent(
            String path,
            long mtime,
            long size,
            String encoding,
            String eol,
            int lines,
            String content) {}

    public record WriteResult(
            String path,
            long mtime,
            long size,
            String encoding,
            String eol) {}

    public record SearchMatch(String path, int line, String snippet) {}

    public record SearchResult(boolean truncated, List<SearchMatch> matches) {}

    private record DecodedText(String text, String encoding, String eol, boolean utf8Bom) {}

    public List<TreeEntry> listTree(Path repoRoot, String relDir) throws IOException {
        Path realRoot = repoRoot.toRealPath();
        Path dir = RepoPathGuard.resolveInside(repoRoot, relDir, true);
        if (!Files.exists(dir)) {
            throw new NoSuchFileException("Carpeta no encontrada: " + relDir);
        }
        if (!Files.isDirectory(dir)) {
            throw new IllegalArgumentException("La ruta no es una carpeta: " + relDir);
        }

        List<TreeEntry> entries = new ArrayList<>();
        try (Stream<Path> children = Files.list(dir)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                if (IGNORED_DIRS.contains(name) && Files.isDirectory(child)) {
                    continue;
                }
                if (!RepoPathGuard.isInsideRealRoot(realRoot, child)) {
                    continue;
                }
                boolean isDir = Files.isDirectory(child);
                long size = isDir ? 0L : Files.size(child);
                long mtime = Files.getLastModifiedTime(child).toMillis();
                String rel = normalizeRel(realRoot, child.toRealPath());
                entries.add(new TreeEntry(name, rel, isDir, size, mtime));
            }
        }
        entries.sort(Comparator.comparing(TreeEntry::dir).reversed()
                .thenComparing(e -> e.name().toLowerCase(Locale.ROOT))
                .thenComparing(TreeEntry::name));
        return entries;
    }

    public FileContent readFile(Path repoRoot, String relPath) throws IOException {
        Path realRoot = repoRoot.toRealPath();
        Path target = RepoPathGuard.resolveInside(repoRoot, relPath, false);
        if (!Files.exists(target)) {
            throw new NoSuchFileException("Fichero no encontrado: " + relPath);
        }
        if (!Files.isRegularFile(target)) {
            throw new IllegalArgumentException("La ruta no es un fichero regular: " + relPath);
        }
        long size = Files.size(target);
        if (size > MAX_READ_BYTES) {
            throw new IllegalArgumentException("El fichero supera el limite de lectura (5 MB): " + size + " B");
        }
        byte[] raw = Files.readAllBytes(target);
        DecodedText decoded = decodeBytes(raw);
        String normalized = normalizeToLf(decoded.text());
        int lines = countLines(normalized);
        long mtime = Files.getLastModifiedTime(target).toMillis();
        return new FileContent(
                normalizeRel(realRoot, target),
                mtime,
                size,
                decoded.encoding(),
                decoded.eol(),
                lines,
                normalized
        );
    }

    public WriteResult writeFile(
            Path repoRoot,
            String relPath,
            String content,
            Long expectedMtime,
            String requestedEncoding,
            String requestedEol,
            boolean force) throws IOException {
        Path realRoot = repoRoot.toRealPath();
        Path target = RepoPathGuard.resolveInside(repoRoot, relPath, false);
        if (Files.exists(target) && Files.isDirectory(target)) {
            throw new IllegalArgumentException("No se puede sobrescribir un directorio: " + relPath);
        }

        String defaultEncoding = "UTF-8";
        String defaultEol = "LF";
        boolean preserveUtf8Bom = false;

        if (Files.isRegularFile(target)) {
            long actualMtime = Files.getLastModifiedTime(target).toMillis();
            if (!force) {
                if (expectedMtime == null) {
                    throw new IllegalArgumentException("Falta el parametro 'expectedMtime'");
                }
                if (actualMtime != expectedMtime) {
                    throw new FileConflictException(
                            "El fichero cambio en disco (esperado=" + expectedMtime + ", actual=" + actualMtime + ")",
                            actualMtime
                    );
                }
            }
            long existingSize = Files.size(target);
            if (existingSize > MAX_READ_BYTES) {
                throw new IllegalArgumentException(
                        "El fichero existente supera el limite de edicion (5 MB): " + existingSize + " B");
            }
            byte[] existingBytes = Files.readAllBytes(target);
            DecodedText existing = decodeBytesAllowBinaryFallback(existingBytes);
            if (existing != null) {
                defaultEncoding = existing.encoding();
                defaultEol = existing.eol();
                preserveUtf8Bom = existing.utf8Bom();
            }
            existingBytes = null;
            existing = null;
        } else if (!force && expectedMtime != null && expectedMtime > 0L) {
            throw new FileConflictException(
                    "El fichero fue eliminado en disco (esperado=" + expectedMtime + ")",
                    0L
            );
        }

        String effectiveEncoding = normalizeEncodingName(
                (requestedEncoding == null || requestedEncoding.isBlank()) ? defaultEncoding : requestedEncoding);
        String effectiveEol = normalizeEolName(
                (requestedEol == null || requestedEol.isBlank()) ? defaultEol : requestedEol);

        String lfText = normalizeToLf(content == null ? "" : content);
        String outText = "CRLF".equals(effectiveEol) ? lfText.replace("\n", "\r\n") : lfText;

        byte[] encoded = encodeStrict(outText, effectiveEncoding, preserveUtf8Bom && "UTF-8".equals(effectiveEncoding));

        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String fileName = target.getFileName().toString();
        long rand = Math.abs(RANDOM.nextLong());
        Path tmp = target.resolveSibling("." + fileName + "." + ProcessHandle.current().pid() + "." + rand + ".tmp");
        try {
            Files.write(tmp, encoded);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }

        long newMtime = Files.getLastModifiedTime(target).toMillis();
        return new WriteResult(
                normalizeRel(realRoot, target),
                newMtime,
                encoded.length,
                effectiveEncoding,
                effectiveEol
        );
    }

    public boolean deleteFile(Path repoRoot, String relPath) throws IOException {
        if (relPath == null || relPath.isBlank()) {
            throw new IllegalArgumentException("Ruta requerida");
        }
        Path realRoot = repoRoot.toRealPath();
        Path target = RepoPathGuard.resolveInside(repoRoot, relPath, false);
        String normRel = normalizeRel(realRoot, target);
        if (normRel.isEmpty() || normRel.equals(".git") || normRel.startsWith(".git/")) {
            throw new RepoPathGuard.PathSecurityException("Ruta protegida: " + relPath);
        }
        if (Files.isDirectory(target)) {
            throw new IllegalArgumentException("No se pueden borrar directorios desde el editor: " + normRel);
        }
        return Files.deleteIfExists(target);
    }

    public SearchResult searchByName(Path repoRoot, String query, int requestedLimit) throws IOException {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Falta el parametro de busqueda 'q'");
        }
        int limit = clampLimit(requestedLimit);
        String needle = query.trim().toLowerCase(Locale.ROOT);
        Path realRoot = repoRoot.toRealPath();
        List<SearchMatch> matches = new ArrayList<>();
        boolean[] truncated = {false};

        Files.walkFileTree(realRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(realRoot)) {
                    String name = dir.getFileName().toString();
                    if (IGNORED_DIRS.contains(name) || !RepoPathGuard.isInsideRealRoot(realRoot, dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile() && (!Files.isSymbolicLink(file) || RepoPathGuard.isInsideRealRoot(realRoot, file))) {
                    String rel = normalizeRel(realRoot, file);
                    if (rel.toLowerCase(Locale.ROOT).contains(needle)) {
                        if (matches.size() >= limit) {
                            truncated[0] = true;
                            return FileVisitResult.TERMINATE;
                        }
                        matches.add(new SearchMatch(rel, 0, ""));
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
        matches.sort(Comparator.comparing(SearchMatch::path));
        return new SearchResult(truncated[0], matches);
    }

    public SearchResult searchByText(Path repoRoot, String query, int requestedLimit) throws IOException {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Falta el parametro de busqueda 'q'");
        }
        int limit = clampLimit(requestedLimit);
        String needle = query.toLowerCase(Locale.ROOT);
        Path realRoot = repoRoot.toRealPath();
        List<SearchMatch> matches = new ArrayList<>();
        boolean[] truncated = {false};

        Files.walkFileTree(realRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(realRoot)) {
                    String name = dir.getFileName().toString();
                    if (IGNORED_DIRS.contains(name) || !RepoPathGuard.isInsideRealRoot(realRoot, dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!attrs.isRegularFile() || attrs.size() > MAX_SEARCH_FILE_BYTES
                        || (Files.isSymbolicLink(file) && !RepoPathGuard.isInsideRealRoot(realRoot, file))) {
                    return FileVisitResult.CONTINUE;
                }
                try {
                    byte[] raw = Files.readAllBytes(file);
                    DecodedText decoded = decodeBytesAllowBinaryFallback(raw);
                    if (decoded == null) {
                        return FileVisitResult.CONTINUE;
                    }
                    String rel = normalizeRel(realRoot, file);
                    String[] lines = normalizeToLf(decoded.text()).split("\n", -1);
                    for (int i = 0; i < lines.length; i++) {
                        if (lines[i].toLowerCase(Locale.ROOT).contains(needle)) {
                            if (matches.size() >= limit) {
                                truncated[0] = true;
                                return FileVisitResult.TERMINATE;
                            }
                            String snippet = lines[i].trim();
                            if (snippet.length() > 240) {
                                snippet = snippet.substring(0, 240);
                            }
                            matches.add(new SearchMatch(rel, i + 1, snippet));
                        }
                    }
                } catch (IOException ignored) {
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return new SearchResult(truncated[0], matches);
    }

    private static DecodedText decodeBytesAllowBinaryFallback(byte[] raw) {
        try {
            return decodeBytes(raw);
        } catch (UnsupportedMediaException e) {
            return null;
        }
    }

    private static DecodedText decodeBytes(byte[] raw) {
        if (raw.length >= 2) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            if (b0 == 0xFE && b1 == 0xFF) {
                String text = new String(raw, 2, raw.length - 2, StandardCharsets.UTF_16BE);
                return new DecodedText(text, "UTF-16BE", detectEol(text), false);
            }
            if (b0 == 0xFF && b1 == 0xFE) {
                String text = new String(raw, 2, raw.length - 2, StandardCharsets.UTF_16LE);
                return new DecodedText(text, "UTF-16LE", detectEol(text), false);
            }
        }
        boolean utf8Bom = raw.length >= 3
                && (raw[0] & 0xFF) == 0xEF
                && (raw[1] & 0xFF) == 0xBB
                && (raw[2] & 0xFF) == 0xBF;
        int offset = utf8Bom ? 3 : 0;

        for (int i = offset; i < raw.length; i++) {
            if (raw[i] == 0) {
                throw new UnsupportedMediaException("El fichero parece binario y no se puede abrir como texto");
            }
        }

        try {
            CharBuffer cb = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw, offset, raw.length - offset));
            String text = cb.toString();
            return new DecodedText(text, "UTF-8", detectEol(text), utf8Bom);
        } catch (CharacterCodingException notUtf8) {
            String text = new String(raw, StandardCharsets.ISO_8859_1);
            return new DecodedText(text, "ISO-8859-1", detectEol(text), false);
        }
    }

    private static byte[] encodeStrict(String text, String encoding, boolean prependUtf8Bom) {
        Charset charset = switch (encoding) {
            case "UTF-8" -> StandardCharsets.UTF_8;
            case "ISO-8859-1" -> StandardCharsets.ISO_8859_1;
            case "UTF-16BE" -> StandardCharsets.UTF_16BE;
            case "UTF-16LE" -> StandardCharsets.UTF_16LE;
            default -> throw new IllegalArgumentException("Codificacion no soportada: " + encoding);
        };
        try {
            ByteBuffer bb = charset.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(text));
            byte[] payload = new byte[bb.remaining()];
            bb.get(payload);
            if (prependUtf8Bom) {
                byte[] withBom = new byte[3 + payload.length];
                withBom[0] = (byte) 0xEF;
                withBom[1] = (byte) 0xBB;
                withBom[2] = (byte) 0xBF;
                System.arraycopy(payload, 0, withBom, 3, payload.length);
                return withBom;
            }
            if ("UTF-16BE".equals(encoding)) {
                byte[] withBom = new byte[2 + payload.length];
                withBom[0] = (byte) 0xFE;
                withBom[1] = (byte) 0xFF;
                System.arraycopy(payload, 0, withBom, 2, payload.length);
                return withBom;
            }
            if ("UTF-16LE".equals(encoding)) {
                byte[] withBom = new byte[2 + payload.length];
                withBom[0] = (byte) 0xFF;
                withBom[1] = (byte) 0xFE;
                System.arraycopy(payload, 0, withBom, 2, payload.length);
                return withBom;
            }
            return payload;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("El texto contiene caracteres no representables en " + encoding);
        }
    }

    private static String normalizeEncodingName(String raw) {
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        return switch (norm) {
            case "UTF-8", "UTF8" -> "UTF-8";
            case "ISO-8859-1", "ISO8859-1", "LATIN1" -> "ISO-8859-1";
            case "UTF-16BE" -> "UTF-16BE";
            case "UTF-16LE" -> "UTF-16LE";
            default -> throw new IllegalArgumentException("Codificacion no soportada: " + raw);
        };
    }

    private static String normalizeEolName(String raw) {
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if ("CRLF".equals(norm) || "LF".equals(norm)) {
            return norm;
        }
        throw new IllegalArgumentException("Fin de linea invalido (use LF o CRLF): " + raw);
    }

    private static String detectEol(String text) {
        return text.contains("\r\n") ? "CRLF" : "LF";
    }

    private static String normalizeToLf(String text) {
        return text.replace("\r\n", "\n").replace("\r", "\n");
    }

    private static int countLines(String lfText) {
        if (lfText.isEmpty()) {
            return 0;
        }
        int lines = 1;
        for (int i = 0; i < lfText.length(); i++) {
            if (lfText.charAt(i) == '\n') {
                lines++;
            }
        }
        if (lfText.endsWith("\n")) {
            lines--;
        }
        return Math.max(1, lines);
    }

    private static int clampLimit(int requested) {
        if (requested <= 0) {
            return DEFAULT_SEARCH_LIMIT;
        }
        return Math.min(requested, MAX_SEARCH_LIMIT);
    }

    private static String normalizeRel(Path realRoot, Path target) {
        return realRoot.relativize(target).toString().replace('\\', '/');
    }
}
