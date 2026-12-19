package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.Printer;

                                                                                                          
final class AsmReader {
    static final class Problem extends RuntimeException {
        final int line, from, to;

        Problem(int line, int from, int to, String message) {
            super(message, null, false, false);
            this.line = line;
            this.from = from;
            this.to = to;
        }

                                                   
        @Override public String toString() {
            return "error\t" + this.line + "\t" + this.from + "\t" + this.to + "\t" + getMessage().replaceAll("[\\t\\r\\n]+", " ");
        }
    }

                                                                     
    static final class Body {
        MethodNode method;
        int start, end;
        String text;
        final Map<AbstractInsnNode, Integer> lines = new IdentityHashMap<>();
        final Map<Integer, String> names = new HashMap<>();
        boolean broken;
    }

    static final class Unit {
                                           
        int version;
        int access, line;
        String name, parent = "java/lang/Object";
        final List<String> interfaces = new ArrayList<>();
        final List<FieldNode> fields = new ArrayList<>();
        final List<Body> methods = new ArrayList<>();
    }

    final List<Unit> units = new ArrayList<>();
    final List<Problem> problems = new ArrayList<>();
    private final String[] lines;

    AsmReader(String text) {
        this.lines = text.replace("\r\n", "\n").split("\n", -1);
        Unit unit = null;
        int version = 0;
        for (int i = 0; i < this.lines.length; i++) {
            try {
                Line line = new Line(this.lines[i], i + 1);
                if (line.done()) continue;
                if (unit == null) {
                    if (line.skip("VERSION")) {
                        version = version(line);
                        continue;
                    }
                    unit = new Unit();
                    unit.version = version;
                    version = 0;
                    head(unit, line);
                    this.units.add(unit);
                } else if (line.skip("}")) {
                    line.end();
                    unit = null;
                } else {
                    i = member(unit, line, i);
                }
            } catch (Problem problem) {
                this.problems.add(problem);
            }
        }
        if (unit != null && this.problems.isEmpty()) this.problems.add(new Problem(this.lines.length, 1, 2, "A closing } is missing."));
    }

                                  

    private record Token(String text, int from, int to, boolean quoted) {}

    private static final class Line {
        final int number;
        final String raw;
        final List<Token> tokens = new ArrayList<>();
        int at;

        Line(String raw, int number) {
            this.number = number;
            this.raw = raw;
            int i = 0;
            while (i < raw.length() && !raw.startsWith("//", i)) {
                char c = raw.charAt(i);
                if (Character.isWhitespace(c)) {
                    i++;
                } else if (c == '"') {
                    i = text(i);
                } else if (",:={}".indexOf(c) >= 0) {
                    this.tokens.add(new Token(String.valueOf(c), i + 1, ++i + 1, false));
                } else {
                    int start = i;
                    while (i < raw.length() && !Character.isWhitespace(raw.charAt(i)) && ",:={}\"".indexOf(raw.charAt(i)) < 0) i++;
                    this.tokens.add(new Token(raw.substring(start, i), start + 1, i + 1, false));
                }
            }
        }

        private int text(int start) {
            StringBuilder text = new StringBuilder();
            for (int i = start + 1; i < this.raw.length(); i++) {
                char c = this.raw.charAt(i);
                if (c == '"') {
                    this.tokens.add(new Token(text.toString(), start + 1, i + 2, true));
                    return i + 1;
                }
                if (c != '\\') {
                    text.append(c);
                    continue;
                }
                char e = ++i < this.raw.length() ? this.raw.charAt(i) : ' ';
                int known = "nrtbf0\"\\'".indexOf(e);
                if (known >= 0) {
                    text.append("\n\r\t\b\f\0\"\\'".charAt(known));
                } else if (e == 'u' && i + 4 < this.raw.length() && this.raw.substring(i + 1, i + 5).matches("[0-9a-fA-F]{4}")) {
                    text.append((char) Integer.parseInt(this.raw.substring(i + 1, i + 5), 16));
                    i += 4;
                } else {
                    throw new Problem(this.number, i, i + 2, e == 'u' ? "\\u needs four hex digits." : "\\" + e + " isn't a known escape.");
                }
            }
            throw new Problem(this.number, start + 1, this.raw.length() + 1, "This text has no closing quote.");
        }

        boolean done() { return this.at >= this.tokens.size(); }

        boolean skip(String text) {
            if (done() || this.tokens.get(this.at).quoted || !this.tokens.get(this.at).text.equals(text)) return false;
            this.at++;
            return true;
        }

        Token next(String what) {
            int end = this.raw.stripTrailing().length();
            if (done()) throw new Problem(this.number, Math.max(1, end), end + 2, "Expected " + what + " here.");
            return this.tokens.get(this.at++);
        }

                                                        
        Problem bad(String message) {
            Token t = this.tokens.get(Math.max(0, this.at - 1));
            return new Problem(this.number, t.from, t.to, message);
        }

        void need(String text) {
            Token t = next(text);
            if (t.quoted || !t.text.equals(text)) throw bad("Expected " + text + " here.");
        }

        void end() {
            if (done()) return;
            this.at++;
            throw bad("This doesn't belong here.");
        }

        String word(String what) {
            Token t = next(what);
            if (t.quoted || ",:={}".contains(t.text)) throw bad("Expected " + what + " here.");
            return t.text;
        }

        int flags(char kind) {
            int access = 0;
            while (!done()) {
                int bit = Asm.flag(this.tokens.get(this.at).text, kind);
                if (bit == 0) break;
                access |= bit;
                this.at++;
            }
            return access;
        }

        String type(String what) {
            String name = Asm.unescape(word(what));
            boolean array = name.startsWith("[");
            if (array ? !isType(name) : name.isEmpty() || name.indexOf(';') >= 0) throw bad("Expected " + what + ", such as java/lang/String.");
            return name;
        }

        String descriptor() {
            String desc = Asm.unescape(word("a type"));
            if (!isType(desc)) throw bad(desc + " isn't a type here. Use I, Z, Ljava/lang/String; and so on.");
            return desc;
        }

        String methodDescriptor() {
            String desc = Asm.unescape(word("a method descriptor"));
            if (!isMethodType(desc)) throw bad(desc + " isn't a method descriptor, such as (I)V.");
            return desc;
        }

        int integer(long low, long high) {
            String text = word("a number");
            try {
                long value = Long.decode(text);
                if (value >= low && value <= high) return (int) value;
            } catch (NumberFormatException notANumber) {
                throw bad(text + " isn't a whole number.");
            }
            throw bad("Use a number from " + low + " to " + high + ".");
        }

                           
        String[] member() {
            String text = word("owner.name");
            int dot = text.indexOf('.');
            if (dot <= 0 || dot == text.length() - 1) throw bad("Expected the class and the name here, such as java/lang/System.out.");
            return new String[] {Asm.unescape(text.substring(0, dot)), Asm.unescape(text.substring(dot + 1))};
        }

        Handle handle() {
            int kind = List.of(Printer.HANDLE_TAG).indexOf(word("a handle"));
            if (kind < 1) throw bad("Expected a handle such as H_INVOKESTATIC here.");
            String[] member = member();
            String desc = kind <= Opcodes.H_PUTSTATIC ? descriptor() : methodDescriptor();
            return new Handle(kind, member[0], member[1], desc, skip("itf") || kind == Opcodes.H_INVOKEINTERFACE);
        }

        Object[] args() {
            need("{");
            List<Object> out = new ArrayList<>();
            while (!skip("}")) {
                if (!out.isEmpty()) need(",");
                out.add(constant());
            }
            return out.toArray();
        }

        Object constant() {
            if (!done() && this.tokens.get(this.at).quoted) return next("").text;
            String text = word("a value");
            if (text.equals("CONDY")) return new ConstantDynamic(Asm.unescape(word("a name")), descriptor(), handle(), args());
            if (text.startsWith("H_")) {
                this.at--;
                return handle();
            }
            String plain = Asm.unescape(text);
            if (isMethodType(plain)) return Type.getMethodType(plain);
            if (plain.length() > 1 && isType(plain)) return Type.getType(plain);
            try {
                char end = Character.toUpperCase(text.charAt(text.length() - 1));
                String cut = text.substring(0, text.length() - 1);
                if (text.matches("-?0[xX][0-9a-fA-F]+")) return Long.decode(text).intValue();
                if (end == 'L') return Long.decode(cut);
                if (end == 'F') return Float.parseFloat(cut);
                if (end == 'D') return Double.parseDouble(cut);
                if (text.indexOf('.') >= 0) return Double.parseDouble(text);
                return Integer.parseInt(text);
            } catch (NumberFormatException notANumber) {
                throw bad("Expected a number, a text in quotes or a type here.");
            }
        }
    }

    static boolean isType(String desc) {
        String rest = desc.substring((int) desc.chars().takeWhile(c -> c == '[').count());
        if (desc.length() - rest.length() > 255) return false;
        return rest.length() == 1 ? "ZBCSIJFD".contains(rest)
            : rest.length() > 2 && rest.charAt(0) == 'L' && rest.indexOf(';') == rest.length() - 1 && rest.indexOf('.') < 0 && rest.indexOf('[') < 0;
    }

    static boolean isMethodType(String desc) {
        int end = desc.lastIndexOf(')');
        if (!desc.startsWith("(") || end < 0) return false;
        String back = desc.substring(end + 1);
        if (!back.equals("V") && !isType(back)) return false;
        for (int i = 1; i < end; ) {
            int start = i;
            while (i < end && desc.charAt(i) == '[') i++;
            if (i < end && desc.charAt(i) == 'L') i = desc.indexOf(';', i);
            if (i < 0 || i >= end || !isType(desc.substring(start, ++i))) return false;
        }
        return true;
    }

                                    

    private static int version(Line line) {
        String text = line.word("a class version");
        if (!text.matches("\\d{2,3}(\\.\\d{1,5})?")) throw line.bad("Expected a class version, such as 61 for Java 17.");
        line.end();
        String[] part = text.split("\\.");
        return Integer.parseInt(part[0]) | (part.length > 1 ? Integer.parseInt(part[1]) << 16 : 0);
    }

    private static void head(Unit unit, Line line) {
        unit.line = line.number;
        unit.access = line.flags('c');
        if (!line.skip("class") && (unit.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_MODULE)) == 0) {
            line.next("class");
            throw line.bad("Expected a class, such as: public class a/Name {");
        }
        unit.name = line.type("a class name");
        if (line.skip("extends")) unit.parent = line.type("a class name");
        if (line.skip("implements")) {
            do unit.interfaces.add(line.type("a class name"));
            while (line.skip(","));
        }
        line.need("{");
        line.end();
    }

                                                                                                         
    private int member(Unit unit, Line line, int at) {
        boolean method = line.tokens.stream().filter(t -> !t.quoted).takeWhile(t -> !t.text.equals("=")).anyMatch(t -> t.text.indexOf('(') >= 0);
        if (!method) {
            int access = line.flags('f');
            FieldNode field = new FieldNode(access, Asm.unescape(line.word("a field name")), line.descriptor(), null, null);
            if (line.skip("=")) field.value = value(line, field.desc);
            line.end();
            for (FieldNode other : unit.fields) if (other.name.equals(field.name) && other.desc.equals(field.desc)) throw line.bad("This class already has the field " + field.name + ".");
            unit.fields.add(field);
            return at;
        }
        Body body = new Body();
        body.start = line.number;
        body.method = new MethodNode(0, "broken", "()V", null, null);
        unit.methods.add(body);
        boolean open = this.lines[at].stripTrailing().endsWith("{");
        try {
            int access = line.flags('m');
            String head = line.word("a method");
            int bracket = head.indexOf('(');
            if (bracket <= 0) throw line.bad("Expected a method, such as name(I)V.");
            String name = Asm.unescape(head.substring(0, bracket));
            String desc = Asm.unescape(head.substring(bracket));
            if (!isMethodType(desc)) throw line.bad(desc + " isn't a method descriptor, such as (I)V.");
            body.method = new MethodNode(access, name, desc, null, null);
            for (Body other : unit.methods) if (other != body && other.method.name.equals(name) && other.method.desc.equals(desc)) throw line.bad("This class already has the method " + name + desc + ".");
            if (line.skip("throws")) {
                do body.method.exceptions.add(line.type("a class name"));
                while (line.skip(","));
            }
            line.skip("{");
            line.end();
            if (open != Asm.hasBody(body.method)) throw line.bad(open ? "An abstract or native method has no code." : "Expected { and the code of this method.");
        } catch (Problem problem) {
            this.problems.add(problem);
            body.broken = true;
        }
        int last = open ? new Code(body).read(at + 1) : at;
        body.end = last + 1;
        StringBuilder text = new StringBuilder();
        for (int i = at; i <= last; i++) text.append(this.lines[i].stripTrailing()).append('\n');
        body.text = text.toString();
        return last;
    }

    private static Object value(Line line, String desc) {
        Object value = line.constant();
        boolean fits = switch (desc) {
            case "I", "Z", "B", "C", "S" -> value instanceof Integer;
            case "J" -> value instanceof Long;
            case "F" -> value instanceof Float;
            case "D" -> value instanceof Double;
            default -> value instanceof String && desc.equals("Ljava/lang/String;");
        };
        if (!fits) throw line.bad("This value doesn't fit the type " + desc + ". Long, float and double values end in L, F or D.");
        return value;
    }

                     

    private static final Pattern SLOT = Pattern.compile("^\\s*(?:[ILFDA](?:LOAD|STORE)|RET|IINC)\\s+(\\d{1,5})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern VARS = Pattern.compile("=\\s*(\\d{1,5})");
    private static final Pattern SWITCH = Pattern.compile("^\\s*(?:TABLE|LOOKUP)SWITCH\\s*\\{[^}]*$", Pattern.CASE_INSENSITIVE);

    private final class Code {
        private final Body body;
        private final MethodNode method;
        private final Map<String, LabelNode> labels = new HashMap<>();
                                                                                 
        private final Map<String, Problem> wanted = new LinkedHashMap<>();
        private final Map<String, Integer> slots = new HashMap<>();
        private int free;
        private int at;

        Code(Body body) {
            this.body = body;
            this.method = body.method;
            this.method.tryCatchBlocks = new ArrayList<>();
            boolean fixed = (this.method.access & Opcodes.ACC_STATIC) != 0;
            if (!fixed) this.slots.put("this", 0);
            this.free = (Type.getArgumentsAndReturnSizes(this.method.desc) >> 2) - (fixed ? 1 : 0);
        }

        int read(int from) {
            reserve(from);
            for (this.at = from; this.at < lines.length; this.at++) {
                try {
                    Line line = new Line(lines[this.at], this.at + 1);
                    if (line.done()) continue;
                    if (line.skip("}")) {
                        line.end();
                        break;
                    }
                    line(line);
                } catch (Problem problem) {
                    fail(problem);
                }
            }
            this.wanted.forEach((name, place) -> {
                if (!this.body.lines.containsKey(this.labels.get(name))) fail(place);
            });
            this.slots.forEach((name, slot) -> this.body.names.putIfAbsent(slot, name));
            return Math.min(this.at, lines.length - 1);
        }

        private void fail(Problem problem) {
            problems.add(problem);
            this.body.broken = true;
        }

                                                                      
        private void reserve(int from) {
            boolean inSwitch = false;
            for (int i = from; i < lines.length; i++) {
                String line = lines[i];
                if (line.strip().equals("}")) {
                    if (!inSwitch) return;
                    inSwitch = false;
                }
                inSwitch |= SWITCH.matcher(line).find();
                Matcher slot = SLOT.matcher(line);
                if (slot.find()) this.free = Math.max(this.free, Integer.parseInt(slot.group(1)) + 2);
                Matcher vars = VARS.matcher(line);
                if (line.strip().startsWith("VARS ")) while (vars.find()) this.free = Math.max(this.free, Integer.parseInt(vars.group(1)) + 2);
            }
        }

        private void line(Line line) {
            if (line.tokens.size() == 2 && !line.tokens.get(1).quoted && line.tokens.get(1).text.equals(":")) {
                String name = line.word("a label");
                LabelNode label = this.labels.computeIfAbsent(name, k -> new LabelNode());
                if (this.body.lines.putIfAbsent(label, line.number) != null) throw line.bad("The label " + name + " is already used.");
                this.method.instructions.add(label);
                return;
            }
            String word = line.word("an instruction");
            if (word.equals("VARS")) {
                while (!line.done()) {
                    String name = line.word("a variable name");
                    line.need("=");
                    this.slots.put(name, line.integer(0, 65535));
                    if (!line.done()) line.need(",");
                }
                return;
            }
            if (word.equals("TRYCATCH")) {
                LabelNode start = label(line), end = label(line), handler = label(line);
                String type = line.skip("*") ? null : line.type("an exception class or *");
                line.end();
                this.method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, type));
                return;
            }
            Integer op = Asm.OPCODES.get(word.toUpperCase(Locale.ROOT));
            if (op == null) throw line.bad(word + " isn't an instruction.");
            AbstractInsnNode insn;
            if (op == Opcodes.TABLESWITCH || op == Opcodes.LOOKUPSWITCH) {
                insn = cases(op, line);
            } else {
                insn = insn(op, line);
                line.end();
            }
            this.body.lines.put(insn, line.number);
            this.method.instructions.add(insn);
        }

        private LabelNode label(Line line) {
            String name = line.word("a label");
            this.wanted.putIfAbsent(name, line.bad("There is no label " + name + " in this method."));
            return this.labels.computeIfAbsent(name, k -> new LabelNode());
        }

        private int slot(Line line, int size) {
            String name = line.word("a variable");
            if (name.matches("\\d{1,5}")) return Integer.parseInt(name);
            Integer slot = this.slots.get(name);
            if (slot == null) {
                this.slots.put(name, slot = this.free);
                this.free += size;
            }
            return slot;
        }

        private AbstractInsnNode cases(int op, Line first) {
            Line line = first;
            line.need("{");
            List<Integer> keys = new ArrayList<>();
            List<LabelNode> targets = new ArrayList<>();
            LabelNode other = null;
            while (true) {
                line.skip(",");
                if (line.done()) {
                    if (++this.at >= lines.length) throw first.bad("This switch has no closing }.");
                    line = new Line(lines[this.at], this.at + 1);
                    continue;
                }
                if (line.skip("}")) break;
                boolean last = line.skip("default");
                if (!last) keys.add(line.integer(Integer.MIN_VALUE, Integer.MAX_VALUE));
                line.need(":");
                LabelNode target = label(line);
                if (last) other = target;
                else targets.add(target);
            }
            line.end();
            boolean table = op == Opcodes.TABLESWITCH;
            if (other == null) throw first.bad("This switch has no default.");
            if (table && keys.isEmpty()) throw first.bad("TABLESWITCH needs at least one number.");
            for (int i = 1; i < keys.size(); i++) {
                if (keys.get(i) <= keys.get(i - 1)) throw first.bad("The numbers of a switch have to go up.");
                if (table && keys.get(i) != keys.get(i - 1) + 1) throw first.bad("TABLESWITCH needs numbers without gaps. Use LOOKUPSWITCH instead.");
            }
            LabelNode[] all = targets.toArray(LabelNode[]::new);
            return table ? new TableSwitchInsnNode(keys.get(0), keys.get(keys.size() - 1), other, all)
                : new LookupSwitchInsnNode(other, keys.stream().mapToInt(Integer::intValue).toArray(), all);
        }

        private AbstractInsnNode insn(int op, Line line) {
            switch (op) {
                case Opcodes.BIPUSH: return new IntInsnNode(op, line.integer(-128, 127));
                case Opcodes.SIPUSH: return new IntInsnNode(op, line.integer(-32768, 32767));
                case Opcodes.NEWARRAY:
                    int kind = Asm.ARRAYS.indexOf(line.word("a primitive type"));
                    if (kind < 0) throw line.bad("Expected int, byte or another primitive type. Use ANEWARRAY for objects.");
                    return new IntInsnNode(op, kind + 4);
                case Opcodes.ILOAD: case Opcodes.FLOAD: case Opcodes.ALOAD: case Opcodes.ISTORE: case Opcodes.FSTORE: case Opcodes.ASTORE: case Opcodes.RET:
                    return new VarInsnNode(op, slot(line, 1));
                case Opcodes.LLOAD: case Opcodes.DLOAD: case Opcodes.LSTORE: case Opcodes.DSTORE: return new VarInsnNode(op, slot(line, 2));
                case Opcodes.IINC: return new IincInsnNode(slot(line, 1), line.integer(-32768, 32767));
                case Opcodes.NEW: case Opcodes.ANEWARRAY: case Opcodes.CHECKCAST: case Opcodes.INSTANCEOF: return new TypeInsnNode(op, line.type("a class name"));
                case Opcodes.GETFIELD: case Opcodes.PUTFIELD: case Opcodes.GETSTATIC: case Opcodes.PUTSTATIC:
                    String[] field = line.member();
                    return new FieldInsnNode(op, field[0], field[1], line.descriptor());
                case Opcodes.INVOKEVIRTUAL: case Opcodes.INVOKESPECIAL: case Opcodes.INVOKESTATIC: case Opcodes.INVOKEINTERFACE:
                    String[] call = line.member();
                    String desc = line.methodDescriptor();
                    return new MethodInsnNode(op, call[0], call[1], desc, line.skip("itf") || op == Opcodes.INVOKEINTERFACE);
                case Opcodes.INVOKEDYNAMIC: return new InvokeDynamicInsnNode(Asm.unescape(line.word("a method name")), line.methodDescriptor(), line.handle(), line.args());
                case Opcodes.LDC: return new LdcInsnNode(line.constant());
                case Opcodes.MULTIANEWARRAY:
                    String type = line.descriptor();
                    int dims = line.integer(1, 255);
                    if (!type.startsWith("[".repeat(dims))) throw line.bad("The type has fewer than " + dims + " dimensions.");
                    return new MultiANewArrayInsnNode(type, dims);
                default:
                    String name = Printer.OPCODES[op];
                    return name.startsWith("IF") || name.equals("GOTO") || name.equals("JSR") ? new JumpInsnNode(op, label(line)) : new InsnNode(op);
            }
        }
    }
}
