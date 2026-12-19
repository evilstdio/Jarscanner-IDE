package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.Printer;

                                                                                          
final class Asm {
    private static final Set<String> RESERVED = Set.of("class", "extends", "implements", "throws", "public", "private", "protected", "static", "final", "synchronized",
        "volatile", "bridge", "transient", "varargs", "native", "interface", "abstract", "strictfp", "synthetic", "annotation", "enum", "mandated", "deprecated", "record", "module", "default");
    static final Map<String, Integer> OPCODES = new HashMap<>();
    static final List<String> ARRAYS = List.of("boolean", "char", "float", "double", "byte", "short", "int", "long");

    static {
        for (int i = 0; i < Printer.OPCODES.length; i++) if (!Printer.OPCODES[i].isEmpty()) OPCODES.put(Printer.OPCODES[i], i);
    }

                      

    private static boolean plain(int c) {
        return c < 128 ? c > ' ' && "\"\\,:={}().'#".indexOf(c) < 0 && c != 127 : Character.isLetterOrDigit(c) && !Character.isIdentifierIgnorable(c);
    }

                                                                                                              
    static String escape(String name) {
        boolean reserved = RESERVED.contains(name);
        if (!reserved && name.codePoints().allMatch(Asm::plain)) return name;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (plain(c) && !(reserved && i == 0)) out.append(c);
            else out.append(String.format("\\u%04x", (int) c));
        }
        return out.toString();
    }

                                                                      
    static String desc(String desc) {
        int end = desc.lastIndexOf(')');
        return desc.startsWith("(") && end > 0 ? "(" + (end == 1 ? "" : escape(desc.substring(1, end))) + ")" + escape(desc.substring(end + 1)) : escape(desc);
    }

    static String unescape(String text) {
        if (text.indexOf('\\') < 0) return text;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 5 < text.length() && text.charAt(i + 1) == 'u') {
                try {
                    out.append((char) Integer.parseInt(text.substring(i + 2, i + 6), 16));
                    i += 5;
                    continue;
                } catch (NumberFormatException notACode) {
                                       
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    boolean odd = c < ' ' || (c >= 127 && c < 160) || Character.getType(c) == Character.FORMAT || Character.isSurrogate(c) || c == 0x2028 || c == 0x2029;
                    out.append(odd ? String.format("\\u%04x", (int) c) : String.valueOf(c));
                }
            }
        }
        return out.append('"').toString();
    }

                             

    private record Flag(String name, int bit, String kinds) {}

                                                                                               
    private static final List<Flag> FLAGS = List.of(
        new Flag("public", Opcodes.ACC_PUBLIC, "cfm"), new Flag("private", Opcodes.ACC_PRIVATE, "cfm"), new Flag("protected", Opcodes.ACC_PROTECTED, "cfm"),
        new Flag("static", Opcodes.ACC_STATIC, "cfm"), new Flag("abstract", Opcodes.ACC_ABSTRACT, "cm"), new Flag("final", Opcodes.ACC_FINAL, "cfm"),
        new Flag("synchronized", Opcodes.ACC_SYNCHRONIZED, "m"), new Flag("volatile", Opcodes.ACC_VOLATILE, "f"), new Flag("transient", Opcodes.ACC_TRANSIENT, "f"),
        new Flag("native", Opcodes.ACC_NATIVE, "m"), new Flag("strictfp", Opcodes.ACC_STRICT, "m"), new Flag("bridge", Opcodes.ACC_BRIDGE, "m"),
        new Flag("varargs", Opcodes.ACC_VARARGS, "m"), new Flag("synthetic", Opcodes.ACC_SYNTHETIC, "cfm"), new Flag("mandated", Opcodes.ACC_MANDATED, "fm"),
        new Flag("deprecated", Opcodes.ACC_DEPRECATED, "cfm"), new Flag("annotation", Opcodes.ACC_ANNOTATION, "c"), new Flag("enum", Opcodes.ACC_ENUM, "cf"),
        new Flag("record", Opcodes.ACC_RECORD, "c"), new Flag("module", Opcodes.ACC_MODULE, "c"), new Flag("interface", Opcodes.ACC_INTERFACE, "c"));

    static String flags(int access, char kind) {
        StringBuilder out = new StringBuilder();
        for (Flag f : FLAGS) if (f.kinds.indexOf(kind) >= 0 && (access & f.bit) != 0) out.append(f.name).append(' ');
        return out.toString();
    }

    static int mask(char kind) {
        int mask = 0;
        for (Flag f : FLAGS) if (f.kinds.indexOf(kind) >= 0) mask |= f.bit;
        return mask;
    }

    static int flag(String word, char kind) {
        for (Flag f : FLAGS) if (f.name.equals(word) && f.kinds.indexOf(kind) >= 0) return f.bit;
        return 0;
    }

                         

    static String head(ClassNode type) {
        String head = flags(type.access, 'c') + ((type.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_MODULE)) != 0 ? "" : "class ") + escape(type.name);
        if (type.superName != null && !type.superName.equals("java/lang/Object")) head += " extends " + escape(type.superName);
        if (!type.interfaces.isEmpty()) head += " implements " + String.join(", ", type.interfaces.stream().map(Asm::escape).toList());
        return head;
    }

    static String field(FieldNode f) {
        return flags(f.access, 'f') + escape(f.name) + " " + desc(f.desc) + (f.value == null ? "" : " = " + constant(f.value));
    }

    static String methodHead(MethodNode m) {
        String head = flags(m.access, 'm') + escape(m.name) + desc(m.desc);
        if (!m.exceptions.isEmpty()) head += " throws " + String.join(", ", m.exceptions.stream().map(Asm::escape).toList());
        return head;
    }

    static boolean hasBody(MethodNode m) {
        return (m.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0;
    }

                                                                                               
    static Map<Integer, String> names(MethodNode m) {
        Map<Integer, String> found = new HashMap<>();
        Set<Integer> mixed = new HashSet<>();
        if (m.localVariables != null) {
            for (LocalVariableNode v : m.localVariables) {
                String old = found.putIfAbsent(v.index, v.name);
                if ((old != null && !old.equals(v.name)) || (!Index.isIdentifier(v.name) && !v.name.equals("this"))) mixed.add(v.index);
            }
        }
        mixed.forEach(found::remove);
        if ((m.access & Opcodes.ACC_STATIC) == 0) found.put(0, "this");
        Set<String> seen = new HashSet<>();
        Map<Integer, String> names = new LinkedHashMap<>();
        found.keySet().stream().sorted().forEach(slot -> {
            if (seen.add(found.get(slot))) names.put(slot, found.get(slot));
        });
        return names;
    }

    static final class Labels {
        private final Map<LabelNode, String> names = new IdentityHashMap<>();
        private final String letter;

        Labels() { this("L"); }
        Labels(String letter) { this.letter = letter; }
        String of(LabelNode label) { return this.names.computeIfAbsent(label, k -> this.letter + this.names.size()); }
        boolean used(LabelNode label) { return this.names.containsKey(label); }
    }

                                                                                          
    static Labels labels(MethodNode m) {
        Map<LabelNode, Boolean> used = new IdentityHashMap<>();
        for (TryCatchBlockNode t : m.tryCatchBlocks) for (LabelNode l : List.of(t.start, t.end, t.handler)) used.put(l, true);
        for (AbstractInsnNode insn : m.instructions) for (LabelNode l : targets(insn)) used.put(l, true);
        Labels labels = new Labels();
        for (AbstractInsnNode insn : m.instructions) if (insn instanceof LabelNode l && used.containsKey(l)) labels.of(l);
        return labels;
    }

    static List<LabelNode> targets(AbstractInsnNode insn) {
        List<LabelNode> out = new ArrayList<>();
        if (insn instanceof JumpInsnNode j) out.add(j.label);
        if (insn instanceof TableSwitchInsnNode t) {
            out.addAll(t.labels);
            out.add(t.dflt);
        }
        if (insn instanceof LookupSwitchInsnNode t) {
            out.addAll(t.labels);
            out.add(t.dflt);
        }
        return out;
    }

    static String handle(Handle h) {
        return Printer.HANDLE_TAG[h.getTag()] + " " + escape(h.getOwner()) + "." + escape(h.getName()) + " " + desc(h.getDesc()) + (h.isInterface() && h.getTag() != Opcodes.H_INVOKEINTERFACE ? " itf" : "");
    }

    static String constant(Object value) {
        return switch (value) {
            case String s -> quote(s);
            case Long l -> l + "L";
            case Float f -> f + "F";
            case Double d -> d + "D";
            case Type t -> desc(t.getDescriptor());
            case Handle h -> handle(h);
            case ConstantDynamic c -> {
                List<Object> args = new ArrayList<>();
                for (int i = 0; i < c.getBootstrapMethodArgumentCount(); i++) args.add(c.getBootstrapMethodArgument(i));
                yield "CONDY " + escape(c.getName()) + " " + desc(c.getDescriptor()) + " " + handle(c.getBootstrapMethod()) + " " + args(args);
            }
            default -> String.valueOf(value);
        };
    }

    private static String args(List<Object> args) {
        return args.isEmpty() ? "{ }" : "{ " + String.join(", ", args.stream().map(Asm::constant).toList()) + " }";
    }

    static String insn(AbstractInsnNode insn, Labels labels, Map<Integer, String> names) {
        String op = Printer.OPCODES[insn.getOpcode()];
        return switch (insn) {
            case IntInsnNode i -> op + " " + (i.getOpcode() != Opcodes.NEWARRAY ? String.valueOf(i.operand) : i.operand >= 4 && i.operand <= 11 ? ARRAYS.get(i.operand - 4) : "int");
            case VarInsnNode v -> op + " " + names.getOrDefault(v.var, Integer.toString(v.var));
            case IincInsnNode v -> op + " " + names.getOrDefault(v.var, Integer.toString(v.var)) + " " + v.incr;
            case TypeInsnNode t -> op + " " + escape(t.desc);
            case FieldInsnNode f -> op + " " + escape(f.owner) + "." + escape(f.name) + " " + desc(f.desc);
            case MethodInsnNode m -> op + " " + escape(m.owner) + "." + escape(m.name) + " " + desc(m.desc) + (m.itf && m.getOpcode() != Opcodes.INVOKEINTERFACE ? " itf" : "");
            case InvokeDynamicInsnNode d -> op + " " + escape(d.name) + " " + desc(d.desc) + " " + handle(d.bsm) + " " + args(List.of(d.bsmArgs));
            case JumpInsnNode j -> op + " " + labels.of(j.label);
            case LdcInsnNode l -> op + " " + constant(l.cst);
            case MultiANewArrayInsnNode a -> op + " " + desc(a.desc) + " " + a.dims;
            case TableSwitchInsnNode t -> {
                List<Integer> keys = new ArrayList<>();
                for (int i = 0; i < t.labels.size(); i++) keys.add(t.min + i);
                yield cases(op, keys, t.labels, t.dflt, labels);
            }
            case LookupSwitchInsnNode t -> cases(op, t.keys, t.labels, t.dflt, labels);
            default -> op;
        };
    }

    private static String cases(String op, List<Integer> keys, List<LabelNode> targets, LabelNode other, Labels labels) {
        StringBuilder out = new StringBuilder(op).append(" {\n");
        for (int i = 0; i < targets.size(); i++) out.append("            ").append(keys.get(i)).append(": ").append(labels.of(targets.get(i))).append('\n');
        return out.append("            default: ").append(labels.of(other)).append("\n        }").toString();
    }

    interface Out {
                                                                           
        void line(String text, AbstractInsnNode insn);
    }

    static void print(MethodNode m, Out out) {
        if (!hasBody(m)) {
            out.line("    " + methodHead(m), null);
            return;
        }
        out.line("    " + methodHead(m) + " {", null);
        Labels labels = labels(m);
        Map<Integer, String> names = names(m);
        if (!names.isEmpty()) {
            List<String> list = new ArrayList<>();
            names.forEach((slot, name) -> list.add(name + "=" + slot));
            out.line("        VARS " + String.join(", ", list), null);
        }
        for (TryCatchBlockNode t : m.tryCatchBlocks) {
            out.line("        TRYCATCH " + labels.of(t.start) + " " + labels.of(t.end) + " " + labels.of(t.handler) + " " + (t.type == null ? "*" : escape(t.type)), null);
        }
        for (AbstractInsnNode insn : m.instructions) {
            if (insn instanceof LabelNode l && labels.used(l)) out.line("      " + labels.of(l) + ":", null);
            if (insn.getOpcode() >= 0) out.line("        " + insn(insn, labels, names), insn);
        }
        out.line("    }", null);
    }

    static String text(MethodNode m) {
        StringBuilder out = new StringBuilder();
        print(m, (line, insn) -> out.append(line).append('\n'));
        return out.toString();
    }

    static void print(ClassNode type, Out out) {
        int major = type.version & 0xFFFF;
        out.line("VERSION " + major + (type.version >>> 16 == 0 ? "" : "." + (type.version >>> 16)) + " // Java " + (major - 44), null);
        if (type.sourceFile != null) out.line("// Source file: " + type.sourceFile.replaceAll("\\p{Cntrl}", "?"), null);
        out.line(head(type) + " {", null);
        if (!type.fields.isEmpty()) out.line("", null);
        for (FieldNode f : type.fields) out.line("    " + field(f), null);
        for (MethodNode m : type.methods) {
            out.line("", null);
            print(m, out);
        }
        out.line("}", null);
    }
}
