package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;

                                                                                                     
final class Xref {
    record Symbol(String kind, String owner, String name, String desc) {
        String line() { return this.kind + "\t" + Asm.escape(this.owner) + "\t" + Asm.escape(this.name) + "\t" + Asm.desc(this.desc); }

        static Symbol of(String line) {
            String[] p = line.split("\t", -1);
            return new Symbol(p[0], Asm.unescape(p[1]), Asm.unescape(p[2]), Asm.unescape(p[3]));
        }
    }

                                                               
    static final class Hits {
        final StringBuilder text = new StringBuilder();
        private final Set<String> seen = new HashSet<>();
        int count;

        void add(String path, String kind, int number, String what) {
            String line = path + "\t" + kind + "\t" + number + "\t" + what.replaceAll("[\\t\\r\\n]+", " ") + "\n";
            if (this.count >= 5000 || !this.seen.add(line)) return;
            this.count++;
            this.text.append(line);
        }
    }

    static String where(ClassNode node, MethodNode method) {
        String type = node.name.substring(node.name.lastIndexOf('/') + 1).replace('$', '.');
        return method.name.equals("<clinit>") ? type + " static code" : method.name.equals("<init>") ? "new " + type : type + "." + method.name;
    }

       
                                                                                                                  
                                                                                              
       
    static List<Symbol> at(Index index, String path, String word, int line, String links) {
        Set<Symbol> exact = new LinkedHashSet<>();
        Set<Symbol> declared = new LinkedHashSet<>();
        Set<Symbol> used = new LinkedHashSet<>();
        Map<Symbol, Integer> first = new HashMap<>();
        Map<Integer, Integer> lines = new HashMap<>();
        for (String pair : links.split(" ")) {
            int cut = pair.indexOf(':');
            if (cut > 0) lines.merge(Integer.parseInt(pair.substring(cut + 1)), Integer.parseInt(pair.substring(0, cut)), Math::min);
        }
        Code.walk(index.store, path, new HashSet<>(), new Code.Visitor() {
            @Override public void type(String shown, String file, ClassNode node) {
                if (simple(node.name).equals(word)) declared.add(new Symbol("class", node.name, "", ""));
                for (FieldNode f : node.fields) if (f.name.equals(word)) declared.add(new Symbol("field", node.name, f.name, f.desc));
            }

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                if (insn == null) {
                    if (!method.name.equals(word)) return;
                    Symbol symbol = new Symbol("method", node.name, method.name, method.desc);
                    declared.add(symbol);
                    for (int i = number, end = number + method.instructions.size(); i < end; i++) {
                        Integer at = lines.get(i);
                        if (at != null) first.merge(symbol, at, Math::min);
                    }
                    return;
                }
                boolean here = lines.getOrDefault(number, -1) == line;
                for (Symbol s : symbols(index, insn)) {
                    boolean same = s.kind.equals("class") ? simple(s.owner).equals(word) : s.name.equals(word);
                    if (same) (here ? exact : used).add(s);
                }
            }
        });
        if (!exact.isEmpty()) return List.copyOf(exact);
                                                                         
        Symbol nearest = null;
        for (Map.Entry<Symbol, Integer> e : first.entrySet()) {
            int distance = e.getValue() - line;
            if (distance >= 0 && distance <= 12 && (nearest == null || e.getValue() < first.get(nearest))) nearest = e.getKey();
        }
        if (nearest != null) return List.of(nearest);
        if (declared.size() == 1 || used.isEmpty()) {
            if (!declared.isEmpty()) return List.copyOf(declared);
        } else if (declared.isEmpty()) return List.copyOf(used);
        else {
            declared.addAll(used);
            return List.copyOf(declared);
        }
                                                               
        for (Index.Type type : index.own.values()) if (simple(type.name).equals(word)) declared.add(new Symbol("class", type.name, "", ""));
        return List.copyOf(declared);
    }

    private static String simple(String name) {
        return name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('$')) + 1);
    }

                                                                                                           
    static Set<Symbol> symbols(Index index, AbstractInsnNode insn) {
        Set<Symbol> out = new LinkedHashSet<>();
        switch (insn) {
            case MethodInsnNode m -> {
                out.add(method(index, m.owner, m.name, m.desc));
                type(out, m.owner);
            }
            case FieldInsnNode f -> {
                out.add(field(index, f.owner, f.name, f.desc));
                type(out, f.owner);
            }
            case TypeInsnNode t -> type(out, t.desc);
            case MultiANewArrayInsnNode t -> type(out, t.desc);
            case LdcInsnNode l -> constant(index, out, l.cst);
            case InvokeDynamicInsnNode d -> {
                for (Object arg : d.bsmArgs) constant(index, out, arg);
            }
            default -> {}
        }
        return out;
    }

    private static void constant(Index index, Set<Symbol> out, Object value) {
        if (value instanceof Type t && t.getSort() != Type.METHOD) type(out, t.getSort() == Type.OBJECT ? t.getInternalName() : t.getDescriptor());
        if (value instanceof Handle h) out.add(h.getDesc().startsWith("(") ? method(index, h.getOwner(), h.getName(), h.getDesc()) : field(index, h.getOwner(), h.getName(), h.getDesc()));
    }

    private static void type(Set<Symbol> out, String name) {
        if (name.startsWith("[")) {
            Type element = Type.getType(name).getElementType();
            if (element.getSort() != Type.OBJECT) return;
            name = element.getInternalName();
        }
        out.add(new Symbol("class", name, "", ""));
    }

    private static Symbol method(Index index, String owner, String name, String desc) {
        if (name.equals("<init>")) return new Symbol("class", owner, "", "");
        Index.Type type = index.methodOwner(owner, name, desc);
        return new Symbol("method", type == null ? owner : type.name, name, desc);
    }

    private static Symbol field(Index index, String owner, String name, String desc) {
        Index.Type type = index.fieldOwner(owner, name, desc);
        return new Symbol("field", type == null ? owner : type.name, name, desc);
    }

                                                                                                    
    static Hits uses(Index index, Symbol wanted) {
        Hits hits = new Hits();
        boolean isMethod = wanted.kind.equals("method");
        String group = isMethod ? index.group(wanted.owner, wanted.name, wanted.desc) : null;
        Map<Symbol, Boolean> known = new HashMap<>();
        Code.walk(index.store, new Code.Visitor() {
            private boolean matches(Symbol s) {
                if (!s.kind.equals(wanted.kind)) return false;
                if (!isMethod) return s.equals(wanted);
                if (!s.name.equals(wanted.name)) return false;
                if (s.equals(wanted)) return true;
                return known.computeIfAbsent(s, k -> group != null && group.equals(index.group(k.owner, k.name, k.desc)));
            }

            @Override public void type(String shown, String path, ClassNode node) {
                String name = node.name.substring(node.name.lastIndexOf('/') + 1).replace('$', '.');
                if (!wanted.kind.equals("class")) return;
                if (wanted.owner.equals(node.superName)) hits.add(shown, "extends", 0, name);
                if (node.interfaces.contains(wanted.owner)) hits.add(shown, "implements", 0, name);
                String desc = "L" + wanted.owner + ";";
                for (FieldNode f : node.fields) if (f.desc.endsWith(desc)) hits.add(shown, "field", 0, name + "." + f.name);
                for (MethodNode m : node.methods) {
                    if (m.desc.contains(desc) || m.exceptions.contains(wanted.owner)) hits.add(shown, "method", 0, name + "." + m.name);
                    for (TryCatchBlockNode t : m.tryCatchBlocks) if (wanted.owner.equals(t.type)) hits.add(shown, "catches", 0, where(node, m));
                }
            }

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                if (insn == null) {
                    if (!isMethod || !method.name.equals(wanted.name) || node.name.equals(wanted.owner)) return;
                    if (matches(new Symbol("method", node.name, method.name, method.desc))) hits.add(shown, "overrides", number, where(node, method));
                    return;
                }
                for (Symbol s : symbols(index, insn)) {
                    if (!matches(s)) continue;
                    String kind = switch (insn.getOpcode()) {
                        case Opcodes.GETFIELD, Opcodes.GETSTATIC -> "reads";
                        case Opcodes.PUTFIELD, Opcodes.PUTSTATIC -> "writes";
                        case Opcodes.NEW -> "creates";
                        case Opcodes.CHECKCAST -> "casts";
                        case Opcodes.INSTANCEOF -> "checks";
                        default -> isMethod ? insn instanceof MethodInsnNode ? "calls" : "refers" : "uses";
                    };
                    if (kind.equals("uses") && insn instanceof MethodInsnNode m && m.name.equals("<init>")) continue;
                    hits.add(shown, wanted.kind.equals("class") && insn instanceof FieldInsnNode ? "uses" : kind, number, where(node, method));
                }
            }
        });
        return hits;
    }

                                                                                                         
    static String declared(Index index, Symbol symbol) {
        Index.Type type = index.own.get(symbol.owner);
        if (type == null) return "";
        String shown = Code.shown(index.store, type.path);
        int[] number = {0};
        Code.walk(index.store, shown, new HashSet<>(), new Code.Visitor() {
            @Override public void type(String at, String file, ClassNode node) {}

            @Override public void insn(String at, ClassNode node, MethodNode method, AbstractInsnNode insn, int first) {
                if (insn == null && node.name.equals(symbol.owner) && method.name.equals(symbol.name) && method.desc.equals(symbol.desc)) number[0] = first;
            }
        });
        return shown + "\t" + number[0] + "\n";
    }

                                                                                                  
    static String members(Index index, String query) {
        String wanted = query.toLowerCase(java.util.Locale.ROOT);
        List<String[]> found = new java.util.ArrayList<>();
        for (Index.Type type : index.own.values()) {
            String shown = null;
            for (boolean method : new boolean[] {true, false}) {
                for (Index.Member m : (method ? type.methods : type.fields).values()) {
                    String name = m.name().toLowerCase(java.util.Locale.ROOT);
                    if (!name.contains(wanted) || name.startsWith("<") || (m.access() & Opcodes.ACC_SYNTHETIC) != 0) continue;
                    if (shown == null) shown = Code.shown(index.store, type.path);
                    String rank = name.equals(wanted) ? "0" : name.startsWith(wanted) ? "1" : "2";
                    found.add(new String[] {rank + String.format("%05d", name.length()) + name, new Symbol(method ? "method" : "field", type.name, m.name(), m.desc()).line() + "\t" + shown});
                }
            }
        }
        StringBuilder out = new StringBuilder();
        found.stream().sorted(java.util.Comparator.comparing(f -> f[0])).limit(200).forEach(f -> out.append(f[1]).append('\n'));
        return out.toString();
    }

                                                                                                        
    static String outline(Index index, String path) {
        StringBuilder out = new StringBuilder();
        Map<String, Integer> seen = new LinkedHashMap<>();
        Code.walk(index.store, path, new HashSet<>(), new Code.Visitor() {
            @Override public void type(String shown, String file, ClassNode node) {
                out.append("class\t").append(Asm.escape(node.name)).append("\t\t\t").append(node.access).append("\t0\n");
                for (FieldNode f : node.fields) out.append("field\t").append(Asm.escape(node.name)).append('\t').append(Asm.escape(f.name)).append('\t').append(Asm.desc(f.desc)).append('\t').append(f.access).append("\t0\n");
            }

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                if (insn == null && seen.putIfAbsent(node.name + method.name + method.desc, number) == null) {
                    out.append("method\t").append(Asm.escape(node.name)).append('\t').append(Asm.escape(method.name)).append('\t').append(Asm.desc(method.desc)).append('\t').append(method.access).append('\t').append(number).append('\n');
                }
            }
        });
        return out.toString();
    }

                                                                                                         
    static String hierarchy(Index index, String name) {
        Index.Type type = index.get(name);
        if (type == null) return "";
        StringBuilder out = new StringBuilder();
        for (Index.Type parent : index.ancestors(type)) out.append("-1\t").append(parent.name).append('\t').append(parent.own() ? parent.path : "").append('\n');
        if (type.missing != null) out.append("-1\t").append(type.missing).append("\t\n");
        children(index, type, 1, new HashSet<>(Set.of(name)), out);
        return out.toString();
    }

    private static void children(Index index, Index.Type type, int depth, Set<String> seen, StringBuilder out) {
        for (Index.Type child : index.children(type.name)) {
            if (!seen.add(child.name) || seen.size() > 2000) continue;
            out.append(depth).append('\t').append(child.name).append('\t').append(child.path).append('\n');
            children(index, child, depth + 1, seen, out);
        }
    }

    private static List<String> platform;

                                                                                       
    static String classes(Index index, String query) {
        if (platform == null) {
            List<String> found = new ArrayList<>();
            java.nio.file.Path root = java.nio.file.FileSystems.getFileSystem(java.net.URI.create("jrt:/")).getPath("/modules");
            try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(root)) {
                files.map(f -> root.relativize(f).toString()).filter(f -> f.endsWith(".class") && f.matches("[^/]+/javax?/.*") && !f.contains("$")).forEach(f -> found.add(f.substring(f.indexOf('/') + 1, f.length() - 6)));
            } catch (java.io.IOException | RuntimeException missing) {
                                                                         
            }
            found.sort(null);
            platform = found;
        }
        String find = query.toLowerCase(java.util.Locale.ROOT);
        Set<String> names = new LinkedHashSet<>();
        for (List<String> list : List.of(List.copyOf(index.own.keySet()), platform)) {
            for (String name : list) {
                if (names.size() >= 300) break;
                String low = name.toLowerCase(java.util.Locale.ROOT);
                if (low.startsWith(find) || low.startsWith(find, Math.max(low.lastIndexOf('/'), low.lastIndexOf('$')) + 1)) names.add(Asm.escape(name));
            }
        }
        return String.join("\n", names);
    }

                                                                                                                      
    static String complete(Index index, String name) {
        Index.Type type = index.get(name);
        if (type == null) return "";
        List<Index.Type> types = new ArrayList<>(List.of(type));
        types.addAll(index.ancestors(type));
        StringBuilder out = new StringBuilder();
        Set<String> seen = new HashSet<>();
        for (Index.Type t : types) {
            for (boolean method : new boolean[] {true, false}) {
                for (Index.Member m : (method ? t.methods : t.fields).values()) {
                    if (m.name().equals("<clinit>") || (t != type && m.name().equals("<init>")) || !seen.add(method + m.name() + m.desc())) continue;
                    out.append(method ? "method\t" : "field\t").append(Asm.escape(m.name())).append('\t').append(Asm.desc(m.desc())).append('\t').append(m.access()).append('\t').append(Asm.escape(t.name)).append('\n');
                }
            }
        }
        return out.toString();
    }
}
