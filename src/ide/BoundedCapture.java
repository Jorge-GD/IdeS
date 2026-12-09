package ide;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Guarda lo que pasa por una salida con un tope de memoria: el principio y el final, y dice cuánto se dejó fuera.
 * El principio trae el arranque del build y el final trae el resumen del fallo; lo de en medio ya está en el log a disco.
 */
public final class BoundedCapture extends OutputStream {

    public static final int DEFAULT_HEAD_BYTES = 256 * 1024;
    public static final int DEFAULT_TAIL_BYTES = 1792 * 1024;

    private final int headMax;
    private final int tailMax;
    private final ByteArrayOutputStream head = new ByteArrayOutputStream();
    private byte[] tail;
    private int tailStart;
    private int tailLen;
    private long total;

    public BoundedCapture() {
        this(DEFAULT_HEAD_BYTES, DEFAULT_TAIL_BYTES);
    }

    public BoundedCapture(int headMax, int tailMax) {
        if (headMax < 0 || tailMax <= 0) {
            throw new IllegalArgumentException("Topes no válidos: head=" + headMax + " tail=" + tailMax);
        }
        this.headMax = headMax;
        this.tailMax = tailMax;
    }

    @Override
    public synchronized void write(int b) {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) {
        total += len;
        int toHead = Math.min(len, headMax - head.size());
        if (toHead > 0) {
            head.write(b, off, toHead);
        }
        int rest = len - toHead;
        if (rest > 0) {
            appendTail(b, off + len - rest, rest);
        }
    }

    /** Lo que se ha guardado: principio, aviso con los bytes omitidos si los hay, y final. */
    public synchronized String text() {
        String start = head.toString(StandardCharsets.UTF_8);
        if (tailLen == 0) {
            return start;
        }
        byte[] end = new byte[tailLen];
        int firstPart = Math.min(tailLen, tail.length - tailStart);
        System.arraycopy(tail, tailStart, end, 0, firstPart);
        System.arraycopy(tail, 0, end, firstPart, tailLen - firstPart);
        long omitted = total - head.size() - tailLen;
        String marker = omitted > 0 ? "\n[... salida recortada: " + omitted + " bytes omitidos ...]\n" : "";
        return start + marker + new String(end, StandardCharsets.UTF_8);
    }

    public synchronized long totalBytes() {
        return total;
    }

    private void appendTail(byte[] b, int off, int len) {
        if (tail == null) {
            tail = new byte[tailMax];
        }
        if (len >= tailMax) {
            System.arraycopy(b, off + len - tailMax, tail, 0, tailMax);
            tailStart = 0;
            tailLen = tailMax;
            return;
        }
        int writePos = (tailStart + tailLen) % tailMax;
        int firstPart = Math.min(len, tailMax - writePos);
        System.arraycopy(b, off, tail, writePos, firstPart);
        System.arraycopy(b, off + firstPart, tail, 0, len - firstPart);
        int overflow = tailLen + len - tailMax;
        if (overflow > 0) {
            tailStart = (tailStart + overflow) % tailMax;
            tailLen = tailMax;
        } else {
            tailLen += len;
        }
    }
}
