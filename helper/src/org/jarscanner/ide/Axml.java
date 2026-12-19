package org.jarscanner.ide;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

                                                                                                            
final class Axml {
    private final ByteBuffer in;
    private String[] strings = {};
    private final Map<String, String> prefixes = new LinkedHashMap<>();
    private final List<String> fresh = new ArrayList<>();
    private final StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
    private int depth;
    private boolean open;

    private Axml(byte[] data) { this.in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN); }

    static String text(byte[] data) throws IOException {
        try {
            return new Axml(data).read();
        } catch (RuntimeException damaged) {
            throw new IOException("This Android XML file is damaged.");
        }
    }

    private int u2(int at) { return this.in.getShort(at) & 0xFFFF; }

    private String read() throws IOException {
        if (u2(0) != 3) throw new IOException("This isn't an Android XML file.");
        for (int at = u2(2); at + 8 <= this.in.limit(); ) {
            int type = u2(at), header = u2(at + 2), size = this.in.getInt(at + 4);
            if (size < 8 || size > this.in.limit() - at) break;
            int body = at + header;
            switch (type) {
                case 0x0001 -> strings(at);
                case 0x0100 -> {
                    String uri = string(this.in.getInt(body + 4));
                    this.prefixes.put(uri, string(this.in.getInt(body)));
                    this.fresh.add(uri);
                }
                case 0x0102 -> start(body);
                case 0x0103 -> {
                    this.depth--;
                    if (this.open) this.out.append(" />\n");
                    else this.out.append("    ".repeat(Math.max(0, this.depth))).append("</").append(string(this.in.getInt(body + 4))).append(">\n");
                    this.open = false;
                }
                case 0x0104 -> {
                    close();
                    this.out.append("    ".repeat(this.depth)).append(escape(string(this.in.getInt(body)))).append('\n');
                }
                default -> {}
            }
            at += size;
        }
        return this.out.toString();
    }

    private void close() {
        if (this.open) this.out.append(">\n");
        this.open = false;
    }

    private void start(int body) {
        close();
        this.out.append("    ".repeat(this.depth)).append('<').append(string(this.in.getInt(body + 4)));
        for (String uri : this.fresh) this.out.append("\n").append("    ".repeat(this.depth + 1)).append("xmlns:").append(this.prefixes.get(uri)).append("=\"").append(escape(uri)).append('"');
        this.fresh.clear();
        int first = body + u2(body + 8), size = u2(body + 10), count = u2(body + 12);
        for (int i = 0; i < count; i++) {
            int at = first + i * size;
            String uri = string(this.in.getInt(at));
            String prefix = this.prefixes.get(uri);
            this.out.append("\n").append("    ".repeat(this.depth + 1)).append(prefix == null ? "" : prefix + ":").append(string(this.in.getInt(at + 4)))
                .append("=\"").append(escape(value(this.in.getInt(at + 8), this.in.get(at + 15) & 255, this.in.getInt(at + 16)))).append('"');
        }
        this.open = true;
        this.depth++;
    }

    private static final String[] SIZES = {"px", "dp", "sp", "pt", "in", "mm"};
    private static final double[] SCALES = {1.0 / (1 << 8), 1.0 / (1 << 15), 1.0 / (1 << 23), 1.0 / (1L << 31)};

    private String value(int raw, int type, int data) {
        if (raw >= 0) return string(raw);
        return switch (type) {
            case 0 -> "";
            case 1 -> String.format("@0x%08x", data);
            case 2 -> String.format("?0x%08x", data);
            case 3 -> string(data);
            case 4 -> String.valueOf(Float.intBitsToFloat(data));
            case 5 -> number((data & 0xFFFFFF00) * SCALES[data >> 4 & 3]) + ((data & 15) < SIZES.length ? SIZES[data & 15] : "");
            case 6 -> number((data & 0xFFFFFF00) * SCALES[data >> 4 & 3] * 100) + ((data & 15) == 1 ? "%p" : "%");
            case 0x11 -> String.format("0x%x", data);
            case 0x12 -> data == 0 ? "false" : "true";
            case 0x1c, 0x1d, 0x1e, 0x1f -> String.format("#%08x", data);
            default -> String.valueOf(data);
        };
    }

    private static String number(double value) {
        String text = String.format(Locale.ENGLISH, "%.4f", value);
        return text.replaceFirst("\\.?0+$", "");
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;").replace("\n", "&#10;");
    }

    private String string(int index) { return index >= 0 && index < this.strings.length ? this.strings[index] : ""; }

    private void strings(int at) {
        int count = this.in.getInt(at + 8), start = at + this.in.getInt(at + 20), table = at + u2(at + 2);
        boolean utf8 = (this.in.getInt(at + 16) & 0x100) != 0;
        if (count < 0 || count > this.in.limit() / 4) throw new IllegalArgumentException();
        this.strings = new String[count];
        for (int i = 0; i < count; i++) {
            int p = start + this.in.getInt(table + i * 4);
            try {
                if (utf8) {
                                                                                              
                    p += (this.in.get(p) & 128) != 0 ? 2 : 1;
                    int length = this.in.get(p++) & 255;
                    if ((length & 128) != 0) length = (length & 127) << 8 | this.in.get(p++) & 255;
                    this.strings[i] = new String(this.in.array(), p, length, StandardCharsets.UTF_8);
                } else {
                    int length = u2(p);
                    p += 2;
                    if ((length & 0x8000) != 0) {
                        length = (length & 0x7FFF) << 16 | u2(p);
                        p += 2;
                    }
                    this.strings[i] = new String(this.in.array(), p, length * 2, StandardCharsets.UTF_16LE);
                }
            } catch (RuntimeException damaged) {
                this.strings[i] = "";
            }
        }
    }
}
