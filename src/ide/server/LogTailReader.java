package ide.server;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Lee fragmentos incrementales de stdout.log desde un desplazamiento en bytes sin partir secuencias UTF-8.
 */
public final class LogTailReader {

    public static final int DEFAULT_MAX_BYTES = 65_536;
    public static final int MAX_ALLOWED_BYTES = 512 * 1024;

    public record Chunk(String text, long offset, long nextOffset, long totalBytes, boolean hasMore) {}

    private LogTailReader() {}

    public static Chunk read(Path file, long requestedOffset, int maxBytes, boolean finished) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            return new Chunk("", 0L, 0L, 0L, false);
        }
        int limit = maxBytes <= 0 ? DEFAULT_MAX_BYTES : Math.min(maxBytes, MAX_ALLOWED_BYTES);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long totalBytes = channel.size();
            long offset = Math.max(0L, Math.min(requestedOffset, totalBytes));
            long remaining = totalBytes - offset;
            if (remaining <= 0) {
                return new Chunk("", offset, offset, totalBytes, false);
            }
            int toRead = (int) Math.min(limit, remaining);
            ByteBuffer buf = ByteBuffer.allocate(toRead);
            channel.position(offset);
            while (buf.hasRemaining()) {
                int n = channel.read(buf);
                if (n < 0) {
                    break;
                }
            }
            byte[] raw = buf.array();
            int actualRead = buf.position();
            int validLen = actualRead;
            if (!finished || offset + actualRead < totalBytes) {
                validLen = trimIncompleteTrailingUtf8(raw, actualRead);
            }
            String text = new String(raw, 0, validLen, StandardCharsets.UTF_8);
            long nextOffset = offset + validLen;
            boolean hasMore = nextOffset < totalBytes;
            return new Chunk(text, offset, nextOffset, totalBytes, hasMore);
        }
    }

    private static int trimIncompleteTrailingUtf8(byte[] data, int len) {
        if (len <= 0) {
            return 0;
        }
        int cont = 0;
        int i = len - 1;
        while (i >= 0 && cont < 3 && (data[i] & 0xC0) == 0x80) {
            cont++;
            i--;
        }
        if (i < 0) {
            return len;
        }
        int b = data[i] & 0xFF;
        if (b < 0x80) {
            return len;
        }
        int expectedLen;
        if ((b & 0xE0) == 0xC0) {
            expectedLen = 2;
        } else if ((b & 0xF0) == 0xE0) {
            expectedLen = 3;
        } else if ((b & 0xF8) == 0xF0) {
            expectedLen = 4;
        } else {
            return len;
        }
        int actualSeqLen = len - i;
        return actualSeqLen < expectedLen ? i : len;
    }
}
