package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

                                                                               
final class Json {
    private final String text;
    private int at;

    private Json(String text) { this.text = text; }

    static Object read(String text) {
        Json json = new Json(text);
        Object value = json.value(0);
        json.space();
        if (json.at < text.length()) throw json.wrong();
        return value;
    }

    private IllegalArgumentException wrong() { return new IllegalArgumentException("Not valid JSON at " + this.at); }

    private void space() { while (this.at < this.text.length() && " \t\r\n".indexOf(this.text.charAt(this.at)) >= 0) this.at++; }

    private char next() {
        if (this.at >= this.text.length()) throw wrong();
        return this.text.charAt(this.at++);
    }

    private boolean skip(char wanted) {
        space();
        if (this.at >= this.text.length() || this.text.charAt(this.at) != wanted) return false;
        this.at++;
        return true;
    }

    private Object value(int depth) {
        if (depth > 100) throw wrong();
        if (skip('{')) {
            Map<String, Object> map = new LinkedHashMap<>();
            if (skip('}')) return map;
            do {
                if (!skip('"')) throw wrong();
                String key = string();
                if (!skip(':')) throw wrong();
                map.put(key, value(depth + 1));
            } while (skip(','));
            if (!skip('}')) throw wrong();
            return map;
        }
        if (skip('[')) {
            List<Object> list = new ArrayList<>();
            if (skip(']')) return list;
            do list.add(value(depth + 1)); while (skip(','));
            if (!skip(']')) throw wrong();
            return list;
        }
        if (skip('"')) return string();
        int start = this.at;
        while (this.at < this.text.length() && ",]} \t\r\n".indexOf(this.text.charAt(this.at)) < 0) this.at++;
        String word = this.text.substring(start, this.at);
        return switch (word) {
            case "true" -> true;
            case "false" -> false;
            case "null" -> null;
            default -> {
                if (!word.matches("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")) throw wrong();
                if (word.matches("-?\\d{1,18}")) yield (Object) Long.parseLong(word);
                yield (Object) Double.parseDouble(word);
            }
        };
    }

    private String string() {
        StringBuilder out = new StringBuilder();
        for (char c; (c = next()) != '"'; ) {
            if (c != '\\') {
                out.append(c);
                continue;
            }
            switch (c = next()) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'u' -> {
                    if (this.at + 4 > this.text.length()) throw wrong();
                    out.append((char) Integer.parseInt(this.text.substring(this.at, this.at += 4), 16));
                }
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value instanceof Map<?, ?> map) {
            out.append('{');
            String comma = "";
            for (var e : map.entrySet()) {
                out.append(comma);
                write(e.getKey(), out);
                out.append(':');
                write(e.getValue(), out);
                comma = ",";
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            String comma = "";
            for (Object item : list) {
                out.append(comma);
                write(item, out);
                comma = ",";
            }
            out.append(']');
        } else if (value instanceof String s) {
            out.append('"');
            for (char c : s.toCharArray()) {
                if (c == '"' || c == '\\') out.append('\\').append(c);
                else if (c == '\n') out.append("\\n");
                else if (c < 32 || c > 126) out.append(String.format("\\u%04x", (int) c));
                else out.append(c);
            }
            out.append('"');
        } else out.append(value);
    }
}
