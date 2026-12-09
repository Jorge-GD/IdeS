package ide;

import java.io.IOException;
import java.io.InputStream;

/**
 * Deja pasar un XML recortando cada seccion CDATA a un tope de bytes: lo que pasa del tope se descarta y la seccion se
 * cierra sola. El analizador XML del JDK junta una seccion CDATA entera en memoria; un system-out de 30 MB no cabe en
 * la memoria de la orden. Fuera de las CDATA los bytes pasan tal cual, salvo que una sola etiqueta (con sus atributos)
 * pase de otro tope: el analizador junta tambien cada valor de atributo entero (un {@code message} de 28 MB), y como
 * recortarlo dejaria el XML a medias, se corta la lectura con {@link TagTooBigException}. Sirve para UTF-8 y para las
 * codificaciones de un byte (Surefire escribe UTF-8); un XML en UTF-16 no se toca.
 */
final class CdataCapInputStream extends InputStream {

    private static final byte[] OPEN = {'<', '!', '[', 'C', 'D', 'A', 'T', 'A', '['};
    private static final byte[] CLOSE = {']', ']', '>'};

    /** Una etiqueta de apertura con mas bytes que el tope: el informe no se puede leer sin agotar la memoria. */
    static final class TagTooBigException extends IOException {
        TagTooBigException(long maxTagBytes) {
            super("una etiqueta del XML pasa de " + maxTagBytes + " bytes");
        }
    }

    private final InputStream in;
    private final long capBytes;
    private final long maxTagBytes;
    private final byte[] block = new byte[16_384];
    private int blockPos;
    private int blockLen;

    private int openMatched;
    private boolean inCdata;
    private boolean dropping;
    private long kept;
    private int brackets;
    private int closePending = CLOSE.length;

    private boolean afterLt;
    private boolean inTag;
    private int quote;
    private long tagBytes;

    CdataCapInputStream(InputStream in, long capBytes, long maxTagBytes) {
        this.in = in;
        this.capBytes = capBytes;
        this.maxTagBytes = maxTagBytes;
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] out, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }
        int written = 0;
        while (written < len) {
            if (closePending < CLOSE.length) {
                out[off + written++] = CLOSE[closePending++];
                continue;
            }
            if (blockPos == blockLen) {
                if (written > 0) {
                    break;
                }
                blockLen = in.read(block, 0, block.length);
                blockPos = 0;
                if (blockLen < 0) {
                    blockLen = 0;
                    return -1;
                }
                continue;
            }
            int b = block[blockPos++] & 0xFF;
            if (dropping) {
                dropOne(b);
            } else if (inCdata) {
                if (kept >= capBytes && (b & 0xC0) != 0x80) {
                    // Se acabo el tope y estamos en el limite de un caracter: se cierra la seccion y se descarta el resto
                    closePending = 0;
                    dropping = true;
                    dropOne(b);
                } else {
                    out[off + written++] = (byte) b;
                    kept++;
                    keepOne(b);
                }
            } else {
                out[off + written++] = (byte) b;
                openMatched = b == OPEN[openMatched] ? openMatched + 1 : (b == OPEN[0] ? 1 : 0);
                if (openMatched == OPEN.length) {
                    inCdata = true;
                    kept = 0;
                    brackets = 0;
                    openMatched = 0;
                }
                countTagByte(b);
            }
        }
        return written;
    }

    /** Mide cada etiqueta de apertura o de cierre ({@code <x ...>}, con las comillas de los atributos); comentarios, instrucciones y CDATA no cuentan. */
    private void countTagByte(int b) throws TagTooBigException {
        if (inTag) {
            if (quote != 0) {
                quote = b == quote ? 0 : quote;
            } else if (b == '"' || b == '\'') {
                quote = b;
            } else if (b == '>') {
                inTag = false;
            }
            if (++tagBytes > maxTagBytes) {
                throw new TagTooBigException(maxTagBytes);
            }
        } else if (afterLt) {
            afterLt = false;
            inTag = b != '!' && b != '?';
            tagBytes = 1;
            quote = 0;
        } else {
            afterLt = b == '<';
        }
    }

    /** Un byte de dentro de la CDATA que pasa: vigila si es el cierre real antes del tope. */
    private void keepOne(int b) {
        if (b == ']') {
            brackets = Math.min(brackets + 1, 2);
        } else if (b == '>' && brackets >= 2) {
            inCdata = false;
            brackets = 0;
        } else {
            brackets = 0;
        }
    }

    /** Un byte descartado: busca el cierre real para volver al XML normal. */
    private void dropOne(int b) {
        if (b == ']') {
            brackets = Math.min(brackets + 1, 2);
        } else if (b == '>' && brackets >= 2) {
            dropping = false;
            inCdata = false;
            brackets = 0;
        } else {
            brackets = 0;
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
