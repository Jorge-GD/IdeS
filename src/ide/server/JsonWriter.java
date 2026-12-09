package ide.server;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Escritor ligero de JSON sin librerias ni parser externo.
 */
public final class JsonWriter {

    private enum Container {
        OBJECT,
        ARRAY
    }

    private static final class Frame {
        final Container type;
        int count;
        boolean expectingValue;

        Frame(Container type) {
            this.type = type;
        }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final StringBuilder sb = new StringBuilder(256);
    private final Deque<Frame> stack = new ArrayDeque<>();

    public JsonWriter beginObject() {
        beforeValue();
        sb.append('{');
        stack.push(new Frame(Container.OBJECT));
        return this;
    }

    public JsonWriter endObject() {
        Frame frame = stack.pop();
        if (frame.type != Container.OBJECT || frame.expectingValue) {
            throw new IllegalStateException("Estado JSON invalido al cerrar objeto");
        }
        sb.append('}');
        return this;
    }

    public JsonWriter beginArray() {
        beforeValue();
        sb.append('[');
        stack.push(new Frame(Container.ARRAY));
        return this;
    }

    public JsonWriter endArray() {
        Frame frame = stack.pop();
        if (frame.type != Container.ARRAY) {
            throw new IllegalStateException("Estado JSON invalido al cerrar array");
        }
        sb.append(']');
        return this;
    }

    public JsonWriter name(String key) {
        Frame frame = stack.peek();
        if (frame == null || frame.type != Container.OBJECT || frame.expectingValue) {
            throw new IllegalStateException("Estado JSON invalido al escribir nombre de campo");
        }
        if (frame.count > 0) {
            sb.append(',');
        }
        frame.count++;
        frame.expectingValue = true;
        sb.append('"');
        appendEscaped(sb, key);
        sb.append("\":");
        return this;
    }

    public JsonWriter field(String key, String value) {
        return name(key).stringValue(value);
    }

    public JsonWriter field(String key, long value) {
        return name(key).numberValue(value);
    }

    public JsonWriter field(String key, int value) {
        return name(key).numberValue(value);
    }

    public JsonWriter field(String key, double value) {
        return name(key).numberValue(value);
    }

    public JsonWriter field(String key, boolean value) {
        return name(key).boolValue(value);
    }

    public JsonWriter fieldNull(String key) {
        return name(key).nullValue();
    }

    /** Escribe un numero (entero o decimal) o null si no hay valor. */
    public JsonWriter fieldNumberOrNull(String key, Number value) {
        if (value == null) {
            return fieldNull(key);
        }
        return value instanceof Double d ? field(key, d.doubleValue()) : field(key, value.longValue());
    }

    public JsonWriter stringValue(String value) {
        if (value == null) {
            return nullValue();
        }
        beforeValue();
        sb.append('"');
        appendEscaped(sb, value);
        sb.append('"');
        return this;
    }

    public JsonWriter numberValue(long value) {
        beforeValue();
        sb.append(value);
        return this;
    }

    public JsonWriter numberValue(double value) {
        if (!Double.isFinite(value)) {
            return nullValue();
        }
        beforeValue();
        sb.append(value);
        return this;
    }

    public JsonWriter boolValue(boolean value) {
        beforeValue();
        sb.append(value ? "true" : "false");
        return this;
    }

    public JsonWriter nullValue() {
        beforeValue();
        sb.append("null");
        return this;
    }

    public JsonWriter stringArray(List<String> values) {
        beginArray();
        if (values != null) {
            for (String v : values) {
                stringValue(v);
            }
        }
        return endArray();
    }

    @Override
    public String toString() {
        if (!stack.isEmpty()) {
            throw new IllegalStateException("JSON sin cerrar correctamente");
        }
        return sb.toString();
    }

    /** Entrega lo escrito hasta ahora y vacia el buffer: asi un JSON grande sale por trozos sin estar entero en memoria. */
    public String drain() {
        String text = sb.toString();
        sb.setLength(0);
        return text;
    }

    public static String escape(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 8);
        appendEscaped(out, value);
        return out.toString();
    }

    private static void appendEscaped(StringBuilder out, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\u2028' -> out.append("\\u2028");
                case '\u2029' -> out.append("\\u2029");
                default -> {
                    if (c < 0x20) {
                        out.append("\\u00");
                        out.append(HEX[(c >>> 4) & 0xF]);
                        out.append(HEX[c & 0xF]);
                    } else {
                        out.append(c);
                    }
                }
            }
        }
    }

    private void beforeValue() {
        Frame frame = stack.peek();
        if (frame == null) {
            return;
        }
        if (frame.type == Container.OBJECT) {
            if (!frame.expectingValue) {
                throw new IllegalStateException("Falta nombre de campo antes del valor en objeto JSON");
            }
            frame.expectingValue = false;
        } else {
            if (frame.count > 0) {
                sb.append(',');
            }
            frame.count++;
        }
    }
}
