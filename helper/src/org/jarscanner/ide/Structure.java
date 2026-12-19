package org.jarscanner.ide;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

                                                                                                          
final class Structure {
    private static final String[] KINDS = {"", "Utf8", "", "Integer", "Float", "Long", "Double", "Class", "String", "Field", "Method", "InterfaceMethod", "NameAndType", "", "", "MethodHandle", "MethodType", "Dynamic", "InvokeDynamic", "Module", "Package"};

    private final byte[] b;
    private int at;
    private final StringBuilder out = new StringBuilder();
    private int[] pool = {};

    private Structure(byte[] data) { this.b = data; }

    static String text(byte[] data) {
        Structure s = new Structure(data);
        try {
            s.file();
        } catch (RuntimeException damaged) {
            s.line(s.at, 0, "The rest can't be read. The file is damaged here.");
        }
        return s.out.toString();
    }

    private int u1() { return this.b[this.at++] & 255; }
    private int u2() { return u1() << 8 | u1(); }
    private int u4() { return u2() << 16 | u2(); }
    private int peek2(int p) { return (this.b[p] & 255) << 8 | this.b[p + 1] & 255; }

    private void line(int from, int depth, String text) {
        this.out.append(String.format("%08X  ", from)).append("    ".repeat(depth)).append(text.length() > 400 ? text.substring(0, 400) + "…" : text).append('\n');
    }

                                                                
    private String next() { return constant(u2(), 0); }

    private String constant(int index, int depth) {
        if (index == 0) return "none";
        if (index >= this.pool.length || this.pool[index] == 0 || depth > 6) return "#" + index + " (not valid)";
        int p = this.pool[index];
        return switch (this.b[p]) {
            case 1 -> {
                String text = Asm.quote(new String(this.b, p + 3, Math.min(peek2(p + 1), this.b.length - p - 3), StandardCharsets.UTF_8));
                yield text.substring(1, text.length() - 1);
            }
            case 3 -> String.valueOf(ByteBuffer.wrap(this.b, p + 1, 4).getInt());
            case 4 -> ByteBuffer.wrap(this.b, p + 1, 4).getFloat() + "F";
            case 5 -> ByteBuffer.wrap(this.b, p + 1, 8).getLong() + "L";
            case 6 -> ByteBuffer.wrap(this.b, p + 1, 8).getDouble() + "D";
            case 8 -> "\"" + constant(peek2(p + 1), depth + 1) + "\"";
            case 7, 16, 19, 20 -> constant(peek2(p + 1), depth + 1);
            case 9, 10, 11 -> constant(peek2(p + 1), depth + 1) + "." + constant(peek2(p + 3), depth + 1);
            case 12 -> constant(peek2(p + 1), depth + 1) + " " + constant(peek2(p + 3), depth + 1);
            case 15 -> "kind " + this.b[p + 1] + " " + constant(peek2(p + 2), depth + 1);
            case 17, 18 -> "bootstrap " + peek2(p + 1) + " " + constant(peek2(p + 3), depth + 1);
            default -> "?";
        };
    }

    private void file() {
        line(0, 0, String.format("Magic: %08X", u4()));
        int start = this.at, minor = u2(), major = u2();
        line(start, 0, "Version: " + major + "." + minor + " (Java " + (major - 44) + ")");
        start = this.at;
        int count = u2();
        line(start, 0, "Constants: " + Math.max(0, count - 1));
        this.pool = new int[count];
        for (int i = 1; i < count; i++) {
            int tag = this.b[this.at];
            this.pool[i] = this.at;
            int size = switch (tag) {
                case 1 -> 3 + peek2(this.at + 1);
                case 3, 4, 9, 10, 11, 12, 17, 18 -> 5;
                case 5, 6 -> 9;
                case 7, 8, 16, 19, 20 -> 3;
                case 15 -> 4;
                default -> throw new IllegalArgumentException();
            };
            this.at += size;
            if (tag == 5 || tag == 6) i++;
        }
        for (int i = 1; i < count; i++) if (this.pool[i] != 0) line(this.pool[i], 1, "#" + i + " " + KINDS[this.b[this.pool[i]]] + ": " + constant(i, 0));
        start = this.at;
        int access = u2();
        line(start, 0, String.format("Access: 0x%04X %s", access, Asm.flags(access, 'c').strip()));
        line(this.at, 0, "This class: " + next());
        line(this.at, 0, "Parent class: " + next());
        start = this.at;
        count = u2();
        line(start, 0, "Interfaces: " + count);
        for (int i = 0; i < count; i++) line(this.at, 1, next());
        for (char kind : new char[] {'f', 'm'}) {
            start = this.at;
            count = u2();
            line(start, 0, (kind == 'f' ? "Fields: " : "Methods: ") + count);
            for (int i = 0; i < count; i++) {
                start = this.at;
                access = u2();
                String name = next(), desc = next();
                line(start, 1, String.format("%s %s (0x%04X %s)", name, desc, access, Asm.flags(access, kind).strip()).replace(" )", ")"));
                attributes(2);
            }
        }
        attributes(0);
        if (this.at < this.b.length) line(this.at, 0, "Extra bytes at the end: " + (this.b.length - this.at));
    }

    private void attributes(int depth) {
        int start = this.at, count = u2();
        if (count > 0 || depth == 0) line(start, depth, "Attributes: " + count);
        for (int i = 0; i < count; i++) {
            start = this.at;
            String name = next();
            int length = u4(), from = this.at;
            line(start, depth + 1, name + " (" + (length & 0xFFFFFFFFL) + " bytes)");
            if (length < 0 || length > this.b.length - from) throw new IllegalArgumentException();
            try {
                details(name, depth + 2, length);
            } catch (RuntimeException odd) {
                line(this.at, depth + 2, "The content of this attribute isn't valid");
            }
            this.at = from + length;
        }
    }

    private void details(String name, int depth, int length) {
        int start = this.at;
        switch (name) {
            case "Code" -> {
                int stack = u2(), vars = u2(), size = u4();
                line(start, depth, "Stack: " + stack + ", variables: " + vars + ", code: " + size + " bytes");
                this.at += size;
                int blocks = u2();
                for (int i = 0; i < blocks; i++) line(this.at, depth, "Try " + u2() + " to " + u2() + ", handler " + u2() + ", catches " + next());
                attributes(depth);
            }
            case "SourceFile", "Signature", "ConstantValue", "NestHost", "ModuleMainClass" -> line(start, depth, next());
            case "Exceptions", "NestMembers", "PermittedSubclasses", "ModulePackages" -> {
                int count = u2();
                for (int i = 0; i < count; i++) line(this.at, depth, next());
            }
            case "InnerClasses" -> {
                int count = u2();
                for (int i = 0; i < count; i++) line(this.at, depth, next() + " in " + next() + " as " + next() + " (" + Asm.flags(u2(), 'c').strip() + ")");
            }
            case "BootstrapMethods" -> {
                int count = u2();
                for (int i = 0; i < count; i++) {
                    line(this.at, depth, i + ": " + next());
                    int args = u2();
                    for (int k = 0; k < args; k++) line(this.at, depth + 1, next());
                }
            }
            case "EnclosingMethod" -> line(start, depth, next() + " " + next());
            case "LineNumberTable" -> line(start, depth, u2() + " entries");
            case "LocalVariableTable", "LocalVariableTypeTable" -> {
                int count = u2();
                for (int i = 0; i < count; i++) {
                    int from = this.at, pc = u2(), size = u2();
                    String text = next() + " " + next();
                    line(from, depth, u2() + ": " + text + ", from " + pc + " to " + (pc + size));
                }
            }
            case "MethodParameters" -> {
                int count = u1();
                for (int i = 0; i < count; i++) line(this.at, depth, next() + " " + Asm.flags(u2(), 'm').strip());
            }
            default -> {
                StringBuilder hex = new StringBuilder();
                for (int i = 0; i < Math.min(length, 32); i++) hex.append(String.format("%02X ", this.b[this.at + i]));
                if (length > 0) line(start, depth, hex.toString().strip() + (length > 32 ? " …" : ""));
            }
        }
    }
}
