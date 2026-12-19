package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.DoublePredicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

                                                                                 
final class Find {
                                                                 
    static Xref.Hits numbers(ClassStore store, String query) {
        DoublePredicate wanted = range(query.strip());
        Xref.Hits hits = new Xref.Hits();
        Code.walk(store, new Code.Visitor() {
            @Override public void type(String shown, String path, ClassNode node) {
                for (FieldNode f : node.fields) {
                    if (f.value instanceof Number n && wanted.test(n.doubleValue())) hits.add(shown, "field", 0, node.name.substring(node.name.lastIndexOf('/') + 1).replace('$', '.') + "." + f.name + " = " + Asm.constant(n));
                }
            }

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                if (insn == null) return;
                Object value = insn instanceof IincInsnNode i ? (Object) i.incr : Values.number(insn);
                if (value instanceof Number n && wanted.test(n.doubleValue())) hits.add(shown, "number", number, Xref.where(node, method) + "  " + Asm.constant(n));
                List<Integer> keys = new ArrayList<>();
                if (insn instanceof LookupSwitchInsnNode s) keys = s.keys;
                if (insn instanceof TableSwitchInsnNode s) for (int k = 0; k < s.labels.size(); k++) keys.add(s.min + k);
                for (int key : keys) if (wanted.test(key)) hits.add(shown, "case", number, Xref.where(node, method) + "  case " + key);
            }
        });
        return hits;
    }

    private static DoublePredicate range(String query) {
        try {
            int dots = query.indexOf("..");
            if (dots > 0) {
                double low = number(query.substring(0, dots)), high = number(query.substring(dots + 2));
                return v -> v >= low && v <= high;
            }
            for (String sign : new String[] {">=", "<=", ">", "<"}) {
                if (!query.startsWith(sign)) continue;
                double limit = number(query.substring(sign.length()));
                return switch (sign) {
                    case ">=" -> v -> v >= limit;
                    case "<=" -> v -> v <= limit;
                    case ">" -> v -> v > limit;
                    default -> v -> v < limit;
                };
            }
            double exact = number(query);
                                                                       
            return v -> v == exact || v == (float) exact;
        } catch (NumberFormatException wrong) {
            throw new IllegalArgumentException("Type a number such as 1337, 0x1F, 10..20 or >= 5.");
        }
    }

    private static double number(String text) {
        String t = text.strip().replace("_", "");
        if (t.matches("-?0[xX][0-9a-fA-F]{1,16}")) {
            long value = Long.parseUnsignedLong(t.replaceFirst("-?0[xX]", ""), 16);
                                                       
            return t.startsWith("-") ? -value : t.length() == 10 ? (int) value : value;
        }
        return Double.parseDouble(t.replaceFirst("[lLfFdD]$", ""));
    }

                                                                                       
    static Xref.Hits instructions(ClassStore store, String query, boolean regex) {
        List<Pattern> lines = new ArrayList<>();
        for (String line : query.split("\n")) {
            String text = line.strip();
            if (text.isEmpty()) continue;
            try {
                lines.add(text.equals("...") ? null : Pattern.compile(regex ? text : "\\Q" + text.replaceAll("\\s+", " ").replace("*", "\\E.*\\Q") + "\\E", Pattern.CASE_INSENSITIVE));
            } catch (PatternSyntaxException wrong) {
                throw new IllegalArgumentException("This pattern isn't valid: " + wrong.getDescription() + ".");
            }
        }
        while (!lines.isEmpty() && lines.get(0) == null) lines.remove(0);
        while (!lines.isEmpty() && lines.get(lines.size() - 1) == null) lines.remove(lines.size() - 1);
        if (lines.isEmpty()) throw new IllegalArgumentException("Type at least one instruction, such as INVOKESTATIC.");
        Xref.Hits hits = new Xref.Hits();
        Code.walk(store, new Code.Visitor() {
            @Override public void type(String shown, String path, ClassNode node) {}

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                if (insn != null || hits.count >= 5000 || method.instructions.size() == 0) return;
                List<String> texts = new ArrayList<>();
                Map<AbstractInsnNode, String> printed = Assembler.printed(method);
                for (AbstractInsnNode at : method.instructions) if (at.getOpcode() >= 0) texts.add(printed.get(at));
                for (int i = 0; i < texts.size(); i++) {
                    if (lines.get(0).matcher(texts.get(i)).find() && match(texts, i + 1, lines, 1)) hits.add(shown, "code", number + i, Xref.where(node, method) + "  " + texts.get(i).lines().findFirst().orElse(""));
                }
            }
        });
        return hits;
    }

    private static boolean match(List<String> texts, int at, List<Pattern> lines, int line) {
        if (line == lines.size()) return true;
        if (lines.get(line) == null) {
            for (int skip = 0; skip <= 20 && at + skip < texts.size(); skip++) if (match(texts, at + skip, lines, line + 1)) return true;
            return false;
        }
        return at < texts.size() && lines.get(line).matcher(texts.get(at)).find() && match(texts, at + 1, lines, line + 1);
    }

                                                                                                              
    static String summary(ClassStore store) {
        Index index = store.index();
        StringBuilder out = new StringBuilder();
        Map<Integer, Integer> versions = new TreeMap<>();
        Map<String, Integer> missing = new HashMap<>();
        Map<String, Integer> calls = new TreeMap<>();
        List<String> entries = new ArrayList<>(), natives = new ArrayList<>(), large = new ArrayList<>();
        int[] n = new int[6];
        Code.walk(store, new Code.Visitor() {
            @Override public void type(String shown, String path, ClassNode node) {
                n[0]++;
                n[1] += node.methods.size();
                n[2] += node.fields.size();
                versions.merge(node.version & 0xFFFF, 1, Integer::sum);
                Index.Type type = index.own.get(node.name);
                if (type != null) {
                    index.ancestors(type);
                    if (type.missing != null) missing.merge(type.missing, 1, Integer::sum);
                }
                String last = node.name.substring(Math.max(node.name.lastIndexOf('/'), node.name.lastIndexOf('$')) + 1);
                if (!last.matches("\\d+.*") && !Index.isIdentifier(last) && !node.name.endsWith("-info")) n[4]++;
                if (last.length() <= 2 && !last.matches("\\d+")) n[5]++;
            }

            @Override public void insn(String shown, ClassNode node, MethodNode m, AbstractInsnNode insn, int number) {
                if (insn == null) {
                    String name = Asm.escape(Main.dotted(node.name)).replace("\\u002e", ".");
                    boolean fixed = (m.access & Opcodes.ACC_STATIC) != 0;
                    if (fixed && m.name.equals("main") && m.desc.equals("([Ljava/lang/String;)V")) entries.add("entry\t" + name + "\tMain method\t" + shown + "\t" + number + "\n");
                    if (fixed && (m.name.equals("premain") || m.name.equals("agentmain"))) entries.add("entry\t" + name + "\tJava agent\t" + shown + "\t" + number + "\n");
                    if ((m.access & Opcodes.ACC_NATIVE) != 0) natives.add("native\t" + name + "." + Asm.escape(m.name) + "\t\t" + shown + "\t0\n");
                    if (m.instructions.size() > 3000) large.add("large\t" + name + "." + Asm.escape(m.name) + "\t" + Changes.count(m.instructions.size(), "instruction") + "\t" + shown + "\t" + number + "\n");
                    return;
                }
                n[3]++;
                if (insn instanceof MethodInsnNode call) {
                    String what = NOTABLE.get(call.owner + "." + call.name);
                    if (what == null) what = NOTABLE.get(call.owner);
                    if (what != null) calls.merge(what, 1, Integer::sum);
                }
            }
        });
        fact(out, "count", "Classes", n[0]);
        fact(out, "count", "Methods", n[1]);
        fact(out, "count", "Fields", n[2]);
        fact(out, "count", "Instructions", n[3]);
        versions.forEach((v, count) -> fact(out, "java", v < 49 ? "Java 1." + (v - 44) : "Java " + (v - 44), count));
        if (!store.repaired.isEmpty()) fact(out, "sign", "Damaged classes, repaired for viewing", store.repaired.size());
        if (!store.broken().isEmpty()) fact(out, "sign", "Classes that can't be read at all", store.broken().size());
        if (n[4] > 0) fact(out, "sign", "Classes with a name Java code can't use", n[4]);
        if (n[5] > 10 && n[5] * 3 > n[0]) fact(out, "sign", "Classes with a name of one or two letters", n[5]);
        calls.forEach((what, count) -> fact(out, "use", what, count));
        entries.stream().limit(50).forEach(out::append);
        natives.stream().limit(50).forEach(out::append);
        large.stream().limit(50).forEach(out::append);
        missing.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(50).forEach(e -> fact(out, "missing", Asm.escape(e.getKey()), e.getValue()));
        return out.toString();
    }

    private static void fact(StringBuilder out, String kind, String text, int n) {
        out.append(kind).append('\t').append(text).append('\t').append(String.format(Locale.ENGLISH, "%,d", n)).append("\t\t0\n");
    }

    private static final Map<String, String> NOTABLE = Map.ofEntries(Map.entry("java/lang/Runtime.exec", "Starts other programs"), Map.entry("java/lang/ProcessBuilder", "Starts other programs"),
        Map.entry("java/lang/ClassLoader.defineClass", "Loads classes while running"), Map.entry("java/lang/invoke/MethodHandles$Lookup.defineClass", "Loads classes while running"), Map.entry("java/net/URLClassLoader", "Loads classes while running"),
        Map.entry("java/lang/System.load", "Loads native code"), Map.entry("java/lang/System.loadLibrary", "Loads native code"), Map.entry("java/lang/Runtime.load", "Loads native code"),
        Map.entry("java/net/URL.openConnection", "Connects to the internet"), Map.entry("java/net/URL.openStream", "Connects to the internet"), Map.entry("java/net/Socket", "Connects to the internet"), Map.entry("java/net/http/HttpClient", "Connects to the internet"),
        Map.entry("java/lang/reflect/Method.invoke", "Calls methods by reflection"), Map.entry("java/lang/reflect/Field.setAccessible", "Opens private members"), Map.entry("java/lang/reflect/Method.setAccessible", "Opens private members"),
        Map.entry("java/io/ObjectInputStream.readObject", "Reads stored objects"), Map.entry("javax/crypto/Cipher", "Uses encryption"), Map.entry("java/awt/Robot", "Controls mouse, keyboard or screen"), Map.entry("javax/script/ScriptEngineManager", "Runs scripts"));
}
