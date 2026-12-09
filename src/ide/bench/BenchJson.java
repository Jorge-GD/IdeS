package ide.bench;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Lector y escritor estricto de objetos JSON de una linea para eventos y registros JSONL.
 */
public final class BenchJson {

    private static final int MAX_DEPTH = 32;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private BenchJson() {}

    public static Optional<Map<String, Object>> parseObject(String line) {
        if (line == null || line.isBlank()) {
            return Optional.empty();
        }
        try {
            Parser p = new Parser(line);
            p.skipWs();
            if (p.peek() != '{') {
                return Optional.empty();
            }
            Map<String, Object> obj = p.readObject(0);
            p.skipWs();
            if (p.hasMore()) {
                return Optional.empty();
            }
            return Optional.of(obj);
        } catch (ParseAbort e) {
            return Optional.empty();
        }
    }

    public static Builder objectBuilder() {
        return new Builder();
    }

    public static final class Builder {
        private final StringBuilder sb = new StringBuilder(192);
        private int count = 0;

        Builder() {
            sb.append('{');
        }

        public Builder field(String key, String value) {
            if (value == null) {
                return fieldNull(key);
            }
            writeKey(key);
            sb.append('"');
            appendEscaped(sb, value);
            sb.append('"');
            return this;
        }

        public Builder field(String key, int value) {
            writeKey(key);
            sb.append(value);
            return this;
        }

        public Builder field(String key, Integer value) {
            if (value == null) {
                return fieldNull(key);
            }
            return field(key, value.intValue());
        }

        public Builder field(String key, long value) {
            writeKey(key);
            sb.append(value);
            return this;
        }

        public Builder field(String key, Long value) {
            if (value == null) {
                return fieldNull(key);
            }
            return field(key, value.longValue());
        }

        public Builder field(String key, double value) {
            if (!Double.isFinite(value)) {
                return fieldNull(key);
            }
            writeKey(key);
            if (value == Math.rint(value) && Math.abs(value) < 9e15) {
                sb.append((long) value);
            } else {
                sb.append(String.format(Locale.ROOT, "%.6f", value)
                        .replaceAll("(\\.\\d*?[1-9])0+$", "$1")
                        .replaceAll("\\.0+$", ""));
            }
            return this;
        }

        public Builder field(String key, Double value) {
            if (value == null) {
                return fieldNull(key);
            }
            return field(key, value.doubleValue());
        }

        public Builder field(String key, boolean value) {
            writeKey(key);
            sb.append(value ? "true" : "false");
            return this;
        }

        public Builder field(String key, Boolean value) {
            if (value == null) {
                return fieldNull(key);
            }
            return field(key, value.booleanValue());
        }

        public Builder fieldCounts(String key, Map<String, Integer> counts) {
            if (counts == null) {
                return fieldNull(key);
            }
            writeKey(key);
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append('"');
                appendEscaped(sb, e.getKey());
                sb.append("\":").append(e.getValue());
            }
            sb.append('}');
            return this;
        }

        public Builder fieldNull(String key) {
            writeKey(key);
            sb.append("null");
            return this;
        }

        public Builder field(String key, List<String> values) {
            if (values == null) {
                return fieldNull(key);
            }
            writeKey(key);
            sb.append('[');
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                String v = values.get(i);
                if (v == null) {
                    sb.append("null");
                } else {
                    sb.append('"');
                    appendEscaped(sb, v);
                    sb.append('"');
                }
            }
            sb.append(']');
            return this;
        }

        public String build() {
            sb.append('}');
            return sb.toString();
        }

        private void writeKey(String key) {
            if (count > 0) {
                sb.append(',');
            }
            count++;
            sb.append('"');
            appendEscaped(sb, key);
            sb.append("\":");
        }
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

    private static final class ParseAbort extends RuntimeException {
        ParseAbort() {
            super(null, null, false, false);
        }
    }

    private static final class Parser {
        private final String s;
        private final int len;
        private int pos;

        Parser(String s) {
            this.s = s;
            this.len = s.length();
        }

        boolean hasMore() {
            return pos < len;
        }

        char peek() {
            if (pos >= len) {
                throw new ParseAbort();
            }
            return s.charAt(pos);
        }

        char next() {
            if (pos >= len) {
                throw new ParseAbort();
            }
            return s.charAt(pos++);
        }

        void skipWs() {
            while (pos < len) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Map<String, Object> readObject(int depth) {
            if (depth > MAX_DEPTH || next() != '{') {
                throw new ParseAbort();
            }
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek() == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                if (peek() != '"') {
                    throw new ParseAbort();
                }
                String key = readString();
                skipWs();
                if (next() != ':') {
                    throw new ParseAbort();
                }
                skipWs();
                Object val = readValue(depth + 1);
                map.put(key, val);
                skipWs();
                char sep = next();
                if (sep == '}') {
                    return map;
                }
                if (sep != ',') {
                    throw new ParseAbort();
                }
            }
        }

        List<Object> readArray(int depth) {
            if (depth > MAX_DEPTH || next() != '[') {
                throw new ParseAbort();
            }
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek() == ']') {
                pos++;
                return list;
            }
            while (true) {
                skipWs();
                list.add(readValue(depth + 1));
                skipWs();
                char sep = next();
                if (sep == ']') {
                    return list;
                }
                if (sep != ',') {
                    throw new ParseAbort();
                }
            }
        }

        Object readValue(int depth) {
            if (depth > MAX_DEPTH) {
                throw new ParseAbort();
            }
            char c = peek();
            return switch (c) {
                case '{' -> readObject(depth);
                case '[' -> readArray(depth);
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield readNumber();
                    }
                    throw new ParseAbort();
                }
            };
        }

        Object readLiteral(String expected, Object value) {
            if (pos + expected.length() > len || !s.regionMatches(pos, expected, 0, expected.length())) {
                throw new ParseAbort();
            }
            pos += expected.length();
            return value;
        }

        String readString() {
            if (next() != '"') {
                throw new ParseAbort();
            }
            StringBuilder out = new StringBuilder();
            while (pos < len) {
                char c = s.charAt(pos++);
                if (c == '"') {
                    return out.toString();
                }
                if (c < 0x20) {
                    throw new ParseAbort();
                }
                if (c == '\\') {
                    if (pos >= len) {
                        throw new ParseAbort();
                    }
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> out.append(esc);
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> out.append(readUnicodeEscape());
                        default -> throw new ParseAbort();
                    }
                } else {
                    out.append(c);
                }
            }
            throw new ParseAbort();
        }

        char readUnicodeEscape() {
            if (pos + 4 > len) {
                throw new ParseAbort();
            }
            int code = 0;
            for (int i = 0; i < 4; i++) {
                char h = s.charAt(pos++);
                int d = Character.digit(h, 16);
                if (d < 0) {
                    throw new ParseAbort();
                }
                code = (code << 4) | d;
            }
            return (char) code;
        }

        Number readNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') {
                pos++;
            }
            if (pos >= len) {
                throw new ParseAbort();
            }
            if (s.charAt(pos) == '0') {
                pos++;
                if (pos < len && Character.isDigit(s.charAt(pos))) {
                    throw new ParseAbort();
                }
            } else if (s.charAt(pos) >= '1' && s.charAt(pos) <= '9') {
                while (pos < len && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
            } else {
                throw new ParseAbort();
            }

            boolean isFloat = false;
            if (pos < len && s.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                if (pos >= len || !Character.isDigit(s.charAt(pos))) {
                    throw new ParseAbort();
                }
                while (pos < len && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
            }
            if (pos < len && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (pos < len && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                    pos++;
                }
                if (pos >= len || !Character.isDigit(s.charAt(pos))) {
                    throw new ParseAbort();
                }
                while (pos < len && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
            }
            String raw = s.substring(start, pos);
            try {
                if (!isFloat) {
                    return Long.parseLong(raw);
                }
            } catch (NumberFormatException ignored) {
            }
            try {
                double d = Double.parseDouble(raw);
                if (!Double.isFinite(d)) {
                    throw new ParseAbort();
                }
                return d;
            } catch (NumberFormatException e) {
                throw new ParseAbort();
            }
        }
    }
}
