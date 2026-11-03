package stepgate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the two JSON shapes this program actually sees: a workflow file and a
 * wave response. Not a general parser. Fractions are rejected on purpose.
 */
final class Json {
    private final String in;
    private int i;

    private Json(String in) {
        this.in = in;
    }

    static Object read(String text) {
        if (text == null) {
            throw new IllegalArgumentException("empty json");
        }
        Json p = new Json(text);
        Object value = p.value();
        p.skip();
        if (p.i != p.in.length()) {
            throw new IllegalArgumentException("trailing data");
        }
        return value;
    }

    static String quote(String s) {
        StringBuilder out = new StringBuilder(s.length() + 2);
        out.append('"');
        for (int n = 0; n < s.length(); n++) {
            char c = s.charAt(n);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
        return out.toString();
    }

    private Object value() {
        skip();
        if (i >= in.length()) {
            throw error("unexpected end");
        }
        char c = in.charAt(i);
        if (c == '{') {
            return object();
        }
        if (c == '[') {
            return array();
        }
        if (c == '"') {
            return string();
        }
        if (c == 't') {
            return literal("true", Boolean.TRUE);
        }
        if (c == 'f') {
            return literal("false", Boolean.FALSE);
        }
        if (c == 'n') {
            return literal("null", null);
        }
        if (c == '-' || isDigit(c)) {
            return number();
        }
        throw error("bad value");
    }

    private Map<String, Object> object() {
        expect('{');
        Map<String, Object> map = new LinkedHashMap<>();
        skip();
        if (peek('}')) {
            i++;
            return map;
        }
        while (true) {
            skip();
            if (i >= in.length() || in.charAt(i) != '"') {
                throw error("expected a key");
            }
            String key = string();
            skip();
            expect(':');
            if (map.containsKey(key)) {
                throw error("duplicate key " + key);
            }
            map.put(key, value());
            skip();
            if (peek('}')) {
                i++;
                return map;
            }
            expect(',');
        }
    }

    private List<Object> array() {
        expect('[');
        List<Object> list = new ArrayList<>();
        skip();
        if (peek(']')) {
            i++;
            return list;
        }
        while (true) {
            list.add(value());
            skip();
            if (peek(']')) {
                i++;
                return list;
            }
            expect(',');
        }
    }

    private String string() {
        expect('"');
        StringBuilder out = new StringBuilder();
        while (i < in.length()) {
            char c = in.charAt(i++);
            if (c == '"') {
                return out.toString();
            }
            if (c == '\\') {
                if (i >= in.length()) {
                    throw error("bad escape");
                }
                char e = in.charAt(i++);
                switch (e) {
                    case '"', '\\', '/' -> out.append(e);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> out.append(unicode());
                    default -> throw error("bad escape");
                }
                continue;
            }
            if (c < 0x20) {
                throw error("control character in string");
            }
            out.append(c);
        }
        throw error("unterminated string");
    }

    private char unicode() {
        if (i + 4 > in.length()) {
            throw error("bad unicode escape");
        }
        int cp = 0;
        for (int n = 0; n < 4; n++) {
            cp = (cp << 4) + hex(in.charAt(i++));
        }
        return (char) cp;
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        throw new IllegalArgumentException("bad unicode escape");
    }

    private Long number() {
        int start = i;
        if (peek('-')) {
            i++;
        }
        if (i >= in.length() || !isDigit(in.charAt(i))) {
            throw error("bad number");
        }
        if (in.charAt(i) == '0') {
            i++;
        } else {
            while (i < in.length() && isDigit(in.charAt(i))) {
                i++;
            }
        }
        if (i < in.length()) {
            char c = in.charAt(i);
            if (c == '.' || c == 'e' || c == 'E') {
                throw error("expected a whole number");
            }
        }
        try {
            return Long.parseLong(in.substring(start, i));
        } catch (NumberFormatException e) {
            throw error("number out of range");
        }
    }

    private Object literal(String word, Object value) {
        if (!in.startsWith(word, i)) {
            throw error("bad literal");
        }
        i += word.length();
        return value;
    }

    private void skip() {
        while (i < in.length()) {
            char c = in.charAt(i);
            if (c != ' ' && c != '\n' && c != '\r' && c != '\t') {
                return;
            }
            i++;
        }
    }

    private void expect(char want) {
        skip();
        if (i >= in.length() || in.charAt(i) != want) {
            throw error("expected '" + want + "'");
        }
        i++;
    }

    private boolean peek(char want) {
        return i < in.length() && in.charAt(i) == want;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message);
    }
}
