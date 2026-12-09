package ide.server;

import ide.LineClip;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Lee fragmentos incrementales de stdout.log desde un desplazamiento en bytes sin partir secuencias UTF-8.
 * Lo que enseña corta cada línea con {@link LineClip}; el fichero del log no se toca.
 */
public final class LogTailReader {

    public static final int DEFAULT_MAX_BYTES = 65_536;
    public static final int MAX_ALLOWED_BYTES = 512 * 1024;

    /** 2.000 caracteres de Java caben en 6.000 bytes de UTF-8 (3 como mucho por carácter). */
    private static final int HEAD_BYTES = LineClip.MAX_LINE_CHARS * 3 + 8;
    private static final int SCAN_BLOCK_BYTES = 65_536;

    public record Chunk(String text, long offset, long nextOffset, long totalBytes, boolean hasMore) {}

    private LogTailReader() {}

    /**
     * El trozo acaba en un salto de línea, salvo si llega al final del fichero. Una línea más larga que el trozo se lee
     * entera en este mismo trozo y se enseña cortada; el desplazamiento siguiente cae justo después de ella.
     */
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
            long nextOffset;
            String text;
            if (offset + validLen >= totalBytes) {
                // Llega al final del fichero: todo lo leido, con la ultima linea aunque no lleve salto
                text = LineClip.clipLines(new String(raw, 0, validLen, StandardCharsets.UTF_8));
                nextOffset = offset + validLen;
            } else {
                int lastNewline = lastNewline(raw, validLen);
                if (lastNewline >= 0) {
                    // Solo las lineas completas: la que queda a medias se lee en la proxima vuelta
                    text = LineClip.clipLines(new String(raw, 0, lastNewline + 1, StandardCharsets.UTF_8));
                    nextOffset = offset + lastNewline + 1;
                } else {
                    LongLine line = scanLine(channel, offset, totalBytes);
                    text = line.clipped();
                    nextOffset = line.endOffset();
                }
            }
            return new Chunk(text, offset, nextOffset, totalBytes, nextOffset < totalBytes);
        }
    }

    private static int lastNewline(byte[] data, int len) {
        for (int i = len - 1; i >= 0; i--) {
            if (data[i] == '\n') {
                return i;
            }
        }
        return -1;
    }

    private record LongLine(String clipped, long endOffset) {}

    /**
     * Lee una linea que no cabe en el trozo, sin guardarla: se queda con el principio, cuenta los caracteres y
     * busca el salto de linea. Si no hay (la linea sigue escribiendose o es la ultima), llega hasta el final del fichero.
     */
    private static LongLine scanLine(FileChannel channel, long start, long totalBytes) throws IOException {
        ByteBuffer block = ByteBuffer.allocate(SCAN_BLOCK_BYTES);
        ByteArrayOutputStream head = new ByteArrayOutputStream(HEAD_BYTES);
        long chars = 0;
        long pos = start;
        boolean terminated = false;
        while (pos < totalBytes && !terminated) {
            block.clear();
            int n = channel.read(block, pos);
            if (n <= 0) {
                break;
            }
            int used = (int) Math.min(n, totalBytes - pos);
            byte[] data = block.array();
            int lineBytes = used;
            for (int i = 0; i < used; i++) {
                if (data[i] == '\n') {
                    lineBytes = i;
                    terminated = true;
                    break;
                }
            }
            chars += utf16Units(data, lineBytes);
            if (head.size() < HEAD_BYTES) {
                head.write(data, 0, Math.min(lineBytes, HEAD_BYTES - head.size()));
            }
            pos += terminated ? lineBytes + 1 : used;
        }
        String line = head.toString(StandardCharsets.UTF_8);
        String shown;
        if (chars <= LineClip.MAX_LINE_CHARS) {
            shown = line;
        } else {
            int cut = LineClip.cutPoint(line, 0);
            shown = line.substring(0, cut) + LineClip.moreMarker(chars - cut);
        }
        return new LongLine(terminated ? shown + "\n" : shown, pos);
    }

    /** Caracteres de Java que ocupan estos bytes de UTF-8: cuenta por el primer byte, asi un corte entre dos bloques no importa. */
    private static long utf16Units(byte[] data, int len) {
        long units = 0;
        for (int i = 0; i < len; i++) {
            int b = data[i] & 0xFF;
            if ((b & 0xC0) == 0x80) {
                continue;
            }
            units += b >= 0xF0 ? 2 : 1;
        }
        return units;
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
