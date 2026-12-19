package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.CheckClassAdapter;

                                                                                                                  
final class Transforms {
    private static final int LONG = 255;

    record Tool(String id, String group, String title, String about) {}

    static final List<Tool> TOOLS = new ArrayList<>();

    private static void tool(String id, String group, String title, String about) { TOOLS.add(new Tool(id, group, title, about)); }

    static {
        tool("calls", "Values", "Inline call results", "Works out methods that are only given fixed values, such as string decryptors, and puts the result in place of the call.");
        tool("statics", "Values", "Inline fixed fields", "Replaces reads of fields that are set once to a fixed value.");
        tool("constants", "Values", "Work out fixed sums", "Replaces calculations on fixed numbers and texts with their result.");
        tool("variables", "Values", "Remove unused variables", "Removes variables that are set but never read.");
        tool("predicates", "Flow", "Simplify fake conditions", "Removes conditions and switches that always go the same way.");
        tool("gotos", "Flow", "Straighten jumps", "Moves code that is only reached by one jump back to where it belongs.");
        tool("dead", "Flow", "Remove dead code", "Removes instructions that can never run.");
        tool("trycatch", "Flow", "Remove useless try blocks", "Removes try blocks around code that can't fail, and handlers that only throw the same error again.");
        tool("catches", "Flow", "Merge equal handlers", "Joins catch blocks with exactly the same code.");
        tool("frames", "Structure", "Rebuild stack maps", "Throws away the stored stack maps and works them out again.");
        tool("variabletable", "Structure", "Clean variable names", "Removes broken or unreadable entries from the list of variable names.");
        tool("signatures", "Structure", "Remove broken generic types", "Removes generic type details that aren't valid or don't fit.");
        tool("annotations", "Structure", "Remove broken annotations", "Removes annotations that aren't valid.");
        tool("duplicates", "Structure", "Remove repeated annotations", "Keeps only the first of several equal annotations.");
        tool("longannotations", "Structure", "Remove overlong annotations", "Removes annotations with extremely long names or texts.");
        tool("longexceptions", "Structure", "Remove overlong exceptions", "Removes extremely long names from the list of exceptions a method throws.");
        tool("varargs", "Structure", "Fix wrong varargs", "Removes the varargs mark from methods that don't end with an array.");
        tool("attributes", "Structure", "Remove unknown attributes", "Removes data Java doesn't know, which some obfuscators add to crash tools.");
        tool("cycles", "Structure", "Remove impossible classes", "Deletes classes that extend themselves in a circle. Java can't load them.");
        tool("enums", "Names", "Restore enum names", "Gives enum constants the name that is still stored inside the enum.");
        tool("sources", "Names", "Restore names from source files", "Names classes after the source file that is noted in them.");
        tool("kotlin", "Names", "Restore Kotlin names", "Reads the real names of classes, functions and properties from Kotlin's own notes.");
        tool("illegal", "Names", "Replace impossible names", "Gives a readable name to everything whose name can't be used in Java code.");
    }

    private Index index;
    private final ClassStore store;
    private Vm vm;
    private final Set<MethodNode> dirty = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, Integer> counts = new LinkedHashMap<>();
    private final long until;
    private Map<String, Object> fixed;
    private final Map<String, Object> results = new HashMap<>();
    private static final Object UNKNOWN = new Object();

    private Transforms(ClassStore store, int seconds) {
        this.store = store;
        this.index = store.index();
        this.until = System.nanoTime() + seconds * 1_000_000_000L;
    }

       
                                                      
                                                     
       
    static Changes run(ClassStore original, List<String> ids, int passes, Collection<String> files, int seconds) {
        ClassStore store = original.copy();
        Transforms t = new Transforms(store, seconds);
        Changes all = new Changes();
        Set<String> paths = new TreeSet<>(files.isEmpty() ? store.files.keySet() : files);
        int pass = 0;
        for (boolean changed = true; changed && pass < Math.max(1, passes); pass++) {
            changed = false;
            for (String id : ids) {
                if (System.nanoTime() > t.until) break;
                Changes step = t.step(id, paths);
                if (step.files.isEmpty()) continue;
                changed = true;
                step.files.forEach((path, data) -> {
                    if (data == null) {
                        store.remove(path);
                        paths.remove(path);
                    }
                });
                step.files.forEach((path, data) -> {
                    if (data != null) {
                        store.put(path, data);
                        if (!files.isEmpty() && step.names.isEmpty()) return;
                        paths.add(path);
                    }
                });
                all.then(step);
                t.refresh();
            }
        }
        all.files.entrySet().removeIf(e -> e.getValue() == null ? !original.files.containsKey(e.getKey()) : Arrays.equals(e.getValue(), original.files.get(e.getKey())));
        StringBuilder note = new StringBuilder();
        t.counts.forEach((what, n) -> note.append(note.isEmpty() ? "" : "\n").append(Changes.count(n, what)));
        if (System.nanoTime() > t.until) note.append(note.isEmpty() ? "" : "\n").append("Stopped early because it took too long");
        all.note = note.isEmpty() ? "Nothing to clean up" : note.toString();
        return all;
    }

    private void refresh() {
        this.index = this.store.index();
        this.vm = null;
        this.fixed = null;
        this.changed = null;
        this.results.clear();
    }

    private void count(String what, int n) {
        if (n > 0) this.counts.merge(what, n, Integer::sum);
    }

    private Changes step(String id, Set<String> paths) {
        Mapping names = switch (id) {
            case "enums" -> Names.fromEnums(this.index, paths);
            case "sources" -> Names.fromSources(this.index, paths);
            case "kotlin" -> Names.fromKotlin(this.index, paths);
            case "illegal" -> {
                Mapping all = Names.generate(this.index, new Names.Rules());
                                                                            
                all.classes.keySet().removeIf(n -> !paths.contains(this.index.own.get(n).path));
                all.members.keySet().removeIf(m -> !paths.contains(this.index.own.get(m.owner()).path));
                yield all;
            }
            default -> null;
        };
        if (names != null) {
            if (names.isEmpty()) return new Changes();
            Changes changes = Renamer.apply(this.index, names);
            if (!changes.files.isEmpty()) count("name", names.classes.size() + names.members.size());
            return changes;
        }
        Changes changes = new Changes();
        if (id.equals("cycles")) {
            for (Index.Type type : this.index.own.values()) {
                if (paths.contains(type.path) && loops(type)) changes.files.put(type.path, null);
            }
            count("impossible class", changes.files.size());
            return changes;
        }
        for (String path : paths) {
            if (System.nanoTime() > this.until) break;
            byte[] data = this.store.files.get(path);
            ClassNode node = data == null ? null : Code.read(data, 0);
            if (node == null) continue;
            this.dirty.clear();
            int done;
            try {
                done = edit(id, node);
            } catch (RuntimeException strange) {
                continue;
            }
            if (done == 0) continue;
            byte[] out = write(node);
            if (out == null) continue;
            count(WORDS.get(id), done);
            changes.files.put(path, out);
        }
        return changes;
    }

    private static final Map<String, String> WORDS = Map.ofEntries(Map.entry("calls", "call"), Map.entry("statics", "field read"), Map.entry("constants", "calculation"), Map.entry("variables", "unused variable"),
        Map.entry("predicates", "fake condition"), Map.entry("gotos", "jump"), Map.entry("dead", "dead instruction"), Map.entry("trycatch", "try block"), Map.entry("catches", "equal handler"),
        Map.entry("frames", "rebuilt stack map"), Map.entry("variabletable", "variable name"), Map.entry("signatures", "broken generic type"), Map.entry("annotations", "broken annotation"),
        Map.entry("duplicates", "repeated annotation"), Map.entry("longannotations", "overlong annotation"), Map.entry("longexceptions", "overlong exception"), Map.entry("varargs", "wrong varargs mark"),
        Map.entry("attributes", "unknown attribute"));

                                                                             
    private byte[] write(ClassNode node) {
        try {
            for (int i = 0; i < node.methods.size(); i++) {
                MethodNode method = node.methods.get(i);
                if (!this.dirty.contains(method)) continue;
                MethodNode done = Assembler.withFrames(this.index, node, method, missing -> {});
                method.instructions = done.instructions;
                method.tryCatchBlocks = done.tryCatchBlocks;
                method.maxLocals = Math.max(done.maxLocals, method.maxLocals);
                method.maxStack = done.maxStack;
                method.localVariables = done.localVariables;
                method.visibleLocalVariableAnnotations = null;
                method.invisibleLocalVariableAnnotations = null;
            }
            ClassWriter writer = new ClassWriter(0);
            node.accept(writer);
            return writer.toByteArray();
        } catch (RuntimeException tooLarge) {
            return null;
        }
    }

    private int edit(String id, ClassNode node) {
        int done = 0;
        switch (id) {
            case "signatures": return signatures(node);
            case "annotations": return notes(node, list -> list.removeIf(a -> !validNote(a)));
            case "duplicates":
                return notes(node, list -> {
                    Set<String> seen = new HashSet<>();
                    list.removeIf(a -> !seen.add(a.desc + (a instanceof TypeAnnotationNode t ? t.typeRef + " " + t.typePath : "")));
                });
            case "longannotations": return notes(node, list -> list.removeIf(a -> a.desc.length() > LONG || size(a.values) > 4000 && !a.desc.equals("Lkotlin/Metadata;") && !a.desc.startsWith("Lscala/reflect/")));
            case "attributes": return attributes(node);
            default:
        }
        for (MethodNode m : node.methods) {
            switch (id) {
                case "longexceptions": {
                    int before = m.exceptions.size();
                    m.exceptions.removeIf(e -> e.length() > LONG);
                    done += before - m.exceptions.size();
                    continue;
                }
                case "varargs": {
                    Type[] args = Type.getArgumentTypes(m.desc);
                    if ((m.access & Opcodes.ACC_VARARGS) != 0 && (args.length == 0 || args[args.length - 1].getSort() != Type.ARRAY)) {
                        m.access &= ~Opcodes.ACC_VARARGS;
                        done++;
                    }
                    continue;
                }
                case "variabletable":
                    done += variableTable(m);
                    continue;
                default:
            }
            if (!Asm.hasBody(m) || m.instructions.size() == 0) continue;
            int n = switch (id) {
                case "frames" -> stale(node, m) ? 1 : 0;
                case "dead" -> dead(node, m);
                case "constants" -> constants(node, m);
                case "predicates" -> predicates(node, m);
                case "gotos" -> gotos(m);
                case "trycatch" -> tryBlocks(m);
                case "catches" -> catches(m);
                case "variables" -> unusedVariables(m);
                case "statics" -> statics(node, m);
                case "calls" -> calls(node, m);
                default -> throw new IllegalArgumentException("There is no tool called " + id + ".");
            };
            if (n == 0) continue;
            done += n;
            this.dirty.add(m);
        }
        return done;
    }

                                        

    private boolean loops(Index.Type type) {
        Set<String> seen = new HashSet<>();
        List<String> todo = new ArrayList<>(type.interfaces);
        if (type.parent != null) todo.add(type.parent);
        while (!todo.isEmpty()) {
            String name = todo.remove(todo.size() - 1);
            if (name.equals(type.name)) return true;
            Index.Type next = this.index.own.get(name);
            if (next == null || !seen.add(name)) continue;
            if (next.parent != null) todo.add(next.parent);
            todo.addAll(next.interfaces);
        }
        return false;
    }

    private interface NoteEdit { void edit(List<AnnotationNode> list); }

    private static int notes(ClassNode node, NoteEdit edit) {
        int[] done = {0};
        node.visibleAnnotations = notes(node.visibleAnnotations, edit, done);
        node.invisibleAnnotations = notes(node.invisibleAnnotations, edit, done);
        node.visibleTypeAnnotations = notes(node.visibleTypeAnnotations, edit, done);
        node.invisibleTypeAnnotations = notes(node.invisibleTypeAnnotations, edit, done);
        for (FieldNode f : node.fields) {
            f.visibleAnnotations = notes(f.visibleAnnotations, edit, done);
            f.invisibleAnnotations = notes(f.invisibleAnnotations, edit, done);
            f.visibleTypeAnnotations = notes(f.visibleTypeAnnotations, edit, done);
            f.invisibleTypeAnnotations = notes(f.invisibleTypeAnnotations, edit, done);
        }
        for (MethodNode m : node.methods) {
            m.visibleAnnotations = notes(m.visibleAnnotations, edit, done);
            m.invisibleAnnotations = notes(m.invisibleAnnotations, edit, done);
            m.visibleTypeAnnotations = notes(m.visibleTypeAnnotations, edit, done);
            m.invisibleTypeAnnotations = notes(m.invisibleTypeAnnotations, edit, done);
            for (List<AnnotationNode>[] all : Arrays.asList(m.visibleParameterAnnotations, m.invisibleParameterAnnotations)) {
                if (all != null) for (int i = 0; i < all.length; i++) all[i] = notes(all[i], edit, done);
            }
        }
        return done[0];
    }

    @SuppressWarnings("unchecked")
    private static <T extends AnnotationNode> List<T> notes(List<T> list, NoteEdit edit, int[] done) {
        if (list == null) return null;
        List<T> copy = new ArrayList<>(list);
        edit.edit((List<AnnotationNode>) copy);
        done[0] += list.size() - copy.size();
        return copy.isEmpty() ? null : copy;
    }

    private static boolean validNote(AnnotationNode note) {
        return note.desc != null && note.desc.startsWith("L") && AsmReader.isType(note.desc) && note.desc.length() > 2 && validName(note.desc.substring(1, note.desc.length() - 1)) && validValues(note.values, true);
    }

    private static boolean validName(String name) {
        for (String part : name.split("/", -1)) if (part.isEmpty() || part.codePoints().anyMatch(c -> c < 33 || ";[.<>".indexOf(c) >= 0)) return false;
        return true;
    }

    private static boolean validValues(List<?> values, boolean named) {
        if (values == null) return true;
        Set<Object> names = new HashSet<>();
        for (int i = 0; i < values.size(); i++) {
            if (named && i % 2 == 0) {
                if (!(values.get(i) instanceof String name) || name.isEmpty() || !names.add(name)) return false;
                continue;
            }
            boolean fine = switch (values.get(i)) {
                case String[] e -> e.length == 2 && AsmReader.isType(e[0]) && !e[1].isEmpty();
                case AnnotationNode a -> validNote(a);
                case List<?> l -> validValues(l, false);
                case Type t -> t.getSort() != Type.OBJECT || AsmReader.isType(t.getDescriptor());
                case null -> false;
                default -> true;
            };
            if (!fine) return false;
        }
        return true;
    }

    private static long size(Object value) {
        return switch (value) {
            case null -> 0;
            case String s -> s.length();
            case String[] e -> e[0].length() + e[1].length();
            case List<?> l -> l.stream().mapToLong(Transforms::size).sum();
            case AnnotationNode a -> a.desc.length() + size(a.values);
            default -> 8;
        };
    }

    private static int attributes(ClassNode node) {
        int done = node.attrs == null ? 0 : node.attrs.size();
        node.attrs = null;
        for (FieldNode f : node.fields) {
            done += f.attrs == null ? 0 : f.attrs.size();
            f.attrs = null;
        }
        for (MethodNode m : node.methods) {
            done += m.attrs == null ? 0 : m.attrs.size();
            m.attrs = null;
        }
        if (node.sourceDebug != null) {
            node.sourceDebug = null;
            done++;
        }
        return done;
    }

    private interface Check { void run(); }

    private static boolean valid(String signature, Check check) {
        if (signature == null) return true;
        try {
            check.run();
            return true;
        } catch (RuntimeException wrong) {
            return false;
        }
    }

                                                                                                        
    private static String plain(String signature) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < signature.length(); i++) {
            char c = signature.charAt(i);
            if (c == '<') depth++;
            else if (c == '>') depth--;
            else if (depth == 0) {
                if (c == 'T' && (out.isEmpty() || out.charAt(out.length() - 1) == '[')) return null;
                out.append(c == '.' ? '$' : c);
            }
        }
        return out.toString();
    }

    private static int signatures(ClassNode node) {
        int done = 0;
        if (!valid(node.signature, () -> CheckClassAdapter.checkClassSignature(node.signature))) {
            node.signature = null;
            done++;
        }
        for (FieldNode f : node.fields) {
            boolean fine = valid(f.signature, () -> CheckClassAdapter.checkFieldSignature(f.signature));
            if (fine && f.signature != null) {
                String plain = plain(f.signature);
                fine = plain == null || plain.equals(f.desc);
            }
            if (fine) continue;
            f.signature = null;
            done++;
        }
        for (MethodNode m : node.methods) {
            boolean fine = valid(m.signature, () -> CheckClassAdapter.checkMethodSignature(m.signature));
            if (fine && m.signature != null) {
                int[] args = {0};
                new org.objectweb.asm.signature.SignatureReader(m.signature).accept(new org.objectweb.asm.signature.SignatureVisitor(Opcodes.ASM9) {
                    @Override public org.objectweb.asm.signature.SignatureVisitor visitParameterType() {
                        args[0]++;
                        return new org.objectweb.asm.signature.SignatureVisitor(Opcodes.ASM9) {};
                    }
                });
                                                                                       
                int real = Type.getArgumentTypes(m.desc).length;
                fine = args[0] == real || (m.name.equals("<init>") && args[0] < real);
            }
            if (!fine) {
                m.signature = null;
                done++;
            }
            if (m.localVariables == null) continue;
            for (LocalVariableNode v : m.localVariables) {
                if (valid(v.signature, () -> CheckClassAdapter.checkFieldSignature(v.signature))) continue;
                v.signature = null;
                done++;
            }
        }
        return done;
    }

    private static int variableTable(MethodNode m) {
        if (m.localVariables == null || m.localVariables.isEmpty()) return 0;
        int before = m.localVariables.size();
        Set<String> seen = new HashSet<>();
        m.localVariables.removeIf(v -> {
            int from = m.instructions.indexOf(v.start), to = m.instructions.indexOf(v.end);
            return !Index.isIdentifier(v.name) && !v.name.equals("this") || !AsmReader.isType(v.desc) || v.index >= m.maxLocals || from >= to || !seen.add(v.index + " " + from) || !seen.add(v.name + " " + from);
        });
                                                
        long names = m.localVariables.stream().map(v -> v.name).distinct().count();
        if (names == 1 && m.localVariables.stream().map(v -> v.index).distinct().count() > 2) m.localVariables.clear();
        int removed = before - m.localVariables.size();
        if (m.localVariables.isEmpty()) m.localVariables = null;
        return removed;
    }

                     

    private org.objectweb.asm.tree.analysis.Frame<Values.V>[] frames(ClassNode node, MethodNode m) {
        try {
            return Assembler.frames(this.index, node.name, m, false);
        } catch (org.objectweb.asm.tree.analysis.AnalyzerException | RuntimeException strange) {
            return null;
        }
    }

    static boolean ends(int op) { return op == Opcodes.GOTO || op == Opcodes.ATHROW || op >= Opcodes.IRETURN && op <= Opcodes.RETURN || op == Opcodes.TABLESWITCH || op == Opcodes.LOOKUPSWITCH || op == Opcodes.RET; }

    private static AbstractInsnNode next(AbstractInsnNode insn) {
        for (insn = insn.getNext(); insn != null && insn.getOpcode() < 0; ) insn = insn.getNext();
        return insn;
    }

                                                                       
    private static AbstractInsnNode straight(AbstractInsnNode insn, Set<LabelNode> used) {
        for (insn = insn.getNext(); insn != null && insn.getOpcode() < 0; insn = insn.getNext()) if (insn instanceof LabelNode l && used.contains(l)) return null;
        return insn;
    }

    private static Set<LabelNode> used(MethodNode m) {
        Set<LabelNode> out = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (AbstractInsnNode insn : m.instructions) out.addAll(Asm.targets(insn));
        for (TryCatchBlockNode t : m.tryCatchBlocks) out.addAll(List.of(t.start, t.end, t.handler));
        return out;
    }

    private boolean stale(ClassNode node, MethodNode m) {
        if ((node.version & 0xFFFF) < Opcodes.V1_6) return false;
        List<String> old = frameTexts(m);
        MethodNode copy = new MethodNode(m.access, m.name, m.desc, null, null);
        m.accept(copy);
        return !old.equals(frameTexts(Assembler.withFrames(this.index, node, copy, missing -> {})));
    }

    private static List<String> frameTexts(MethodNode m) {
        List<String> out = new ArrayList<>();
        Map<LabelNode, Integer> labels = new IdentityHashMap<>();
        int at = 0;
        for (AbstractInsnNode insn : m.instructions) {
            if (insn.getOpcode() >= 0) at++;
            if (insn instanceof LabelNode l) labels.put(l, at);
        }
        at = 0;
        for (AbstractInsnNode insn : m.instructions) {
            if (insn.getOpcode() >= 0) at++;
            if (insn instanceof FrameNode f) out.add(at + " " + f.type + " " + shown(f.local, labels) + " " + shown(f.stack, labels));
        }
        return out;
    }

    private static String shown(List<Object> values, Map<LabelNode, Integer> labels) {
        return values == null ? "" : values.stream().map(v -> v instanceof LabelNode l ? "new" + labels.get(l) : String.valueOf(v)).toList().toString();
    }

    private int dead(ClassNode node, MethodNode m) {
        var frames = frames(node, m);
        if (frames == null) return 0;
        int done = 0, at = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (frames[at++] != null || insn.getOpcode() < 0) continue;
            m.instructions.remove(insn);
            done++;
        }
        return done + emptyBlocks(m);
    }

    private static int emptyBlocks(MethodNode m) {
        int before = m.tryCatchBlocks.size();
        m.tryCatchBlocks.removeIf(t -> {
            for (AbstractInsnNode insn = t.start; insn != null && insn != t.end; insn = insn.getNext()) if (insn.getOpcode() >= 0) return false;
            return true;
        });
        if (before != m.tryCatchBlocks.size() && m.tryCatchBlocks.isEmpty()) m.visibleTypeAnnotations = m.invisibleTypeAnnotations = null;
        return before - m.tryCatchBlocks.size();
    }

    static AbstractInsnNode push(Object value) {
        return switch (value) {
            case Integer i when i >= -1 && i <= 5 -> new InsnNode(Opcodes.ICONST_0 + i);
            case Integer i when i == i.byteValue() -> new IntInsnNode(Opcodes.BIPUSH, i);
            case Integer i when i == i.shortValue() -> new IntInsnNode(Opcodes.SIPUSH, i);
            case Long l when l == 0 || l == 1 -> new InsnNode(Opcodes.LCONST_0 + l.intValue());
            case Float f when f.equals(0F) || f.equals(1F) || f.equals(2F) -> new InsnNode(Opcodes.FCONST_0 + f.intValue());
            case Double d when d.equals(0D) || d.equals(1D) -> new InsnNode(Opcodes.DCONST_0 + d.intValue());
            default -> new LdcInsnNode(value);
        };
    }

    private static boolean fits(Object value) {
        if (!(value instanceof String s)) return value instanceof Number;
                                                                  
        long bytes = 0;
        for (int i = 0; i < s.length(); i++) bytes += s.charAt(i) > 0 && s.charAt(i) < 128 ? 1 : s.charAt(i) < 2048 ? 2 : 3;
        return bytes <= 65535;
    }

                                                                                   
    private static void drop(MethodNode m, AbstractInsnNode insn, org.objectweb.asm.tree.analysis.Frame<Values.V> frame, int count) {
        for (int i = 0; i < count; i++) m.instructions.insertBefore(insn, new InsnNode(frame.getStack(frame.getStackSize() - 1 - i).getSize() == 2 ? Opcodes.POP2 : Opcodes.POP));
    }

    private int constants(ClassNode node, MethodNode m) {
        var frames = frames(node, m);
        if (frames == null) return 0;
        Values values = new Values(this.index, false);
        AbstractInsnNode[] all = m.instructions.toArray();
        int done = 0;
        for (int i = 0; i < all.length; i++) {
            AbstractInsnNode insn = all[i];
            int op = insn.getOpcode();
            if (op < 0 || frames[i] == null) continue;
            int takes;
            if (op >= Opcodes.ILOAD && op <= Opcodes.DLOAD) takes = 0;
            else if (op >= Opcodes.INEG && op <= Opcodes.DNEG || op >= Opcodes.I2L && op <= Opcodes.I2S) takes = 1;
            else if (op >= Opcodes.IADD && op <= Opcodes.LXOR && op != Opcodes.IINC || op >= Opcodes.LCMP && op <= Opcodes.DCMPG) takes = 2;
            else if (insn instanceof MethodInsnNode call && !Type.getReturnType(call.desc).equals(Type.VOID_TYPE)) takes = Type.getArgumentTypes(call.desc).length + (op == Opcodes.INVOKESTATIC ? 0 : 1);
            else continue;
            Object result;
            try {
                var after = new org.objectweb.asm.tree.analysis.Frame<>(frames[i]);
                after.execute(insn, values);
                result = after.getStack(after.getStackSize() - 1).constant();
            } catch (org.objectweb.asm.tree.analysis.AnalyzerException | RuntimeException strange) {
                continue;
            }
            if (result == null || !fits(result)) continue;
            drop(m, insn, frames[i], takes);
            m.instructions.set(insn, push(result));
            done++;
        }
        if (done > 0) pairs(m);
        return done;
    }

                                                                 
    private static void pairs(MethodNode m) {
        Set<LabelNode> used = used(m);
        for (boolean changed = true; changed; ) {
            changed = false;
            for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; ) {
                AbstractInsnNode after = straight(insn, used);
                int op = insn.getOpcode();
                boolean wide = op == Opcodes.LLOAD || op == Opcodes.DLOAD || op == Opcodes.LCONST_0 || op == Opcodes.LCONST_1 || op == Opcodes.DCONST_0 || op == Opcodes.DCONST_1 || insn instanceof LdcInsnNode l && (l.cst instanceof Long || l.cst instanceof Double);
                boolean simple = op >= Opcodes.ACONST_NULL && op <= Opcodes.SIPUSH || op >= Opcodes.ILOAD && op <= Opcodes.ALOAD || op == Opcodes.DUP || insn instanceof LdcInsnNode l && (l.cst instanceof Number || l.cst instanceof String);
                if (op >= 0 && after != null && simple && after.getOpcode() == (wide ? Opcodes.POP2 : Opcodes.POP)) {
                    AbstractInsnNode back = insn.getPrevious();
                    m.instructions.remove(after);
                    m.instructions.remove(insn);
                    while (back != null && back.getOpcode() < 0) back = back.getPrevious();
                    insn = back != null ? back : m.instructions.getFirst();
                    changed = true;
                    continue;
                }
                insn = insn.getNext();
            }
        }
    }

    private int predicates(ClassNode node, MethodNode m) {
        var frames = frames(node, m);
        if (frames == null) return 0;
        AbstractInsnNode[] all = m.instructions.toArray();
        int done = 0;
        for (int i = 0; i < all.length; i++) {
            AbstractInsnNode insn = all[i];
            var frame = frames[i];
            int op = insn.getOpcode();
            if (op < 0 || frame == null || op == Opcodes.GOTO || op == Opcodes.JSR) continue;
            LabelNode target = null;
            int takes = 1;
            Object top = frame.getStackSize() == 0 ? null : frame.getStack(frame.getStackSize() - 1).constant();
            if (insn instanceof JumpInsnNode jump) {
                boolean two = op >= Opcodes.IF_ICMPEQ && op <= Opcodes.IF_ACMPNE;
                if (two) takes = 2;
                Boolean taken = next(jump) == next(jump.label) ? (Boolean) false : Values.jump(op, two ? frame.getStack(frame.getStackSize() - 2).constant() : top, two ? top : null);
                if (taken == null) continue;
                if (taken) target = jump.label;
            } else if (insn instanceof TableSwitchInsnNode t) {
                if (t.labels.stream().allMatch(l -> l == t.dflt)) target = t.dflt;
                else if (top instanceof Integer key) target = key >= t.min && key <= t.max ? t.labels.get(key - t.min) : t.dflt;
                else continue;
            } else if (insn instanceof LookupSwitchInsnNode t) {
                if (t.labels.stream().allMatch(l -> l == t.dflt)) target = t.dflt;
                else if (top instanceof Integer key) target = t.keys.contains(key) ? t.labels.get(t.keys.indexOf(key)) : t.dflt;
                else continue;
            } else continue;
            drop(m, insn, frame, takes);
            if (target == null) m.instructions.remove(insn);
            else m.instructions.set(insn, new JumpInsnNode(Opcodes.GOTO, target));
            done++;
        }
        if (done > 0) {
            pairs(m);
            dead(node, m);
        }
        return done;
    }

    private static int gotos(MethodNode m) {
        int done = 0;
                                                                  
        for (AbstractInsnNode insn : m.instructions) {
            if (!(insn instanceof JumpInsnNode jump)) continue;
            Set<LabelNode> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            while (seen.add(jump.label) && next(jump.label) instanceof JumpInsnNode on && on.getOpcode() == Opcodes.GOTO && on != jump && on.label != jump.label && !seen.contains(on.label)) {
                jump.label = on.label;
                done++;
            }
        }
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (insn.getOpcode() == Opcodes.GOTO && next(insn) != null && next(insn) == next(((JumpInsnNode) insn).label)) {
                m.instructions.remove(insn);
                done++;
            }
        }
        Map<LabelNode, Integer> uses = new IdentityHashMap<>();
        for (AbstractInsnNode insn : m.instructions) for (LabelNode l : Asm.targets(insn)) uses.merge(l, 1, Integer::sum);
        Set<LabelNode> edges = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (TryCatchBlockNode t : m.tryCatchBlocks) edges.addAll(List.of(t.start, t.end, t.handler));
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (insn.getOpcode() != Opcodes.GOTO || insn.getNext() == null && insn.getPrevious() == null) continue;
            LabelNode target = ((JumpInsnNode) insn).label;
                                                                        
            AbstractInsnNode first = target;
            while (first.getPrevious() != null && first.getPrevious().getOpcode() < 0) first = first.getPrevious();
            int entries = 0;
            boolean edge = false;
            for (AbstractInsnNode at = first; at != null && at.getOpcode() < 0; at = at.getNext()) {
                if (!(at instanceof LabelNode l)) continue;
                entries += uses.getOrDefault(l, 0);
                edge |= edges.contains(l);
            }
            if (entries != 1 || edge || first.getPrevious() == null || !ends(first.getPrevious().getOpcode()) || first.getPrevious() == insn) continue;
            List<AbstractInsnNode> block = new ArrayList<>();
            boolean fine = false;
            for (AbstractInsnNode at = first; at != null && at != insn; at = at.getNext()) {
                if (at instanceof LabelNode l && edges.contains(l)) break;
                block.add(at);
                if (at.getOpcode() >= 0 && ends(at.getOpcode())) {
                    fine = true;
                    break;
                }
            }
            if (!fine || !cover(m, insn).equals(cover(m, target))) continue;
            for (AbstractInsnNode at : block) {
                m.instructions.remove(at);
                m.instructions.insertBefore(insn, at);
            }
            m.instructions.remove(insn);
            uses.remove(target);
            done++;
        }
                                                               
        if (done > 0) m.localVariables = null;
        return done;
    }

    private static List<Integer> cover(MethodNode m, AbstractInsnNode insn) {
        int at = m.instructions.indexOf(insn);
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < m.tryCatchBlocks.size(); i++) {
            TryCatchBlockNode t = m.tryCatchBlocks.get(i);
            if (at >= m.instructions.indexOf(t.start) && at < m.instructions.indexOf(t.end)) out.add(i);
        }
        return out;
    }

    private static boolean canFail(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op < 0 || op <= Opcodes.SIPUSH || op >= Opcodes.ILOAD && op <= Opcodes.ALOAD || op >= Opcodes.ISTORE && op <= Opcodes.ASTORE || op >= Opcodes.POP && op <= Opcodes.DMUL) return false;
        if (insn instanceof LdcInsnNode l) return !(l.cst instanceof Number || l.cst instanceof String);
        if (op == Opcodes.IDIV || op == Opcodes.LDIV || op == Opcodes.IREM || op == Opcodes.LREM) return true;
        return !(op >= Opcodes.FDIV && op <= Opcodes.GOTO || op == Opcodes.TABLESWITCH || op == Opcodes.LOOKUPSWITCH || op == Opcodes.IFNULL || op == Opcodes.IFNONNULL || op == Opcodes.INSTANCEOF);
    }

    private static int tryBlocks(MethodNode m) {
        int before = m.tryCatchBlocks.size();
        if (before == 0) return 0;
        Set<String> seen = new HashSet<>();
        m.tryCatchBlocks.removeIf(t -> {
            int from = m.instructions.indexOf(t.start), to = m.instructions.indexOf(t.end);
                                                                                      
            if (from >= to || !seen.add(from + " " + to + " " + t.type)) return true;
            boolean fails = false;
            for (AbstractInsnNode insn = t.start; insn != null && insn != t.end; insn = insn.getNext()) fails |= canFail(insn);
            return !fails;
        });
                                                                                                           
        for (int i = m.tryCatchBlocks.size() - 1; i >= 0; i--) {
            TryCatchBlockNode t = m.tryCatchBlocks.get(i);
            AbstractInsnNode first = next(t.handler);
            boolean again = first != null && first.getOpcode() == Opcodes.ATHROW;
            if (first instanceof VarInsnNode store && store.getOpcode() == Opcodes.ASTORE && next(first) instanceof VarInsnNode load && load.getOpcode() == Opcodes.ALOAD && load.var == store.var) {
                again = next(load) != null && next(load).getOpcode() == Opcodes.ATHROW;
            }
            if (!again || !cover(m, first).isEmpty()) continue;
            int from = m.instructions.indexOf(t.start), to = m.instructions.indexOf(t.end);
            boolean later = false;
            for (int k = i + 1; k < m.tryCatchBlocks.size(); k++) {
                TryCatchBlockNode o = m.tryCatchBlocks.get(k);
                later |= m.instructions.indexOf(o.start) < to && m.instructions.indexOf(o.end) > from;
            }
            if (!later) m.tryCatchBlocks.remove(i);
        }
        return before - m.tryCatchBlocks.size();
    }

    private static int catches(MethodNode m) {
        Map<String, LabelNode> first = new HashMap<>();
        Map<LabelNode, LabelNode> merged = new IdentityHashMap<>();
        Map<AbstractInsnNode, String> texts = Assembler.printed(m);
        int done = 0;
        for (TryCatchBlockNode t : m.tryCatchBlocks) {
            if (merged.containsKey(t.handler) || first.containsValue(t.handler)) continue;
            StringBuilder code = new StringBuilder(cover(m, t.handler).toString());
            AbstractInsnNode at = t.handler;
            int length = 0;
            for (; at != null && length < 200; at = at.getNext()) {
                if (at.getOpcode() < 0) continue;
                                                                                     
                code.append(texts.get(at)).append('\n');
                length++;
                if (ends(at.getOpcode())) break;
            }
            if (at == null || length >= 200) continue;
            LabelNode same = first.putIfAbsent(code.toString(), t.handler);
            if (same != null && next(same) != next(t.handler)) merged.put(t.handler, same);
        }
        for (TryCatchBlockNode t : m.tryCatchBlocks) {
            LabelNode same = merged.get(t.handler);
            if (same == null) continue;
            t.handler = same;
            done++;
        }
        return done;
    }

    private static int unusedVariables(MethodNode m) {
        Set<Integer> read = new HashSet<>();
        for (AbstractInsnNode insn : m.instructions) {
            int op = insn.getOpcode();
            if (op >= Opcodes.ILOAD && op <= Opcodes.ALOAD || op == Opcodes.RET) read.add(((VarInsnNode) insn).var);
        }
        int done = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            int op = insn.getOpcode();
            if (insn instanceof IincInsnNode i && !read.contains(i.var)) {
                m.instructions.remove(insn);
                done++;
            } else if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE && !read.contains(((VarInsnNode) insn).var)) {
                                                                       
                AbstractInsnNode back = insn.getPrevious();
                while (back != null && back.getOpcode() < 0 && !(back instanceof LabelNode l && handler(m, l))) back = back.getPrevious();
                if (op == Opcodes.ASTORE && back instanceof LabelNode) continue;
                m.instructions.set(insn, new InsnNode(op == Opcodes.LSTORE || op == Opcodes.DSTORE ? Opcodes.POP2 : Opcodes.POP));
                done++;
            }
        }
        if (done == 0) return 0;
        if (m.localVariables != null) {
            Set<Integer> kept = new HashSet<>(read);
            for (int i = 0; i < Type.getArgumentsAndReturnSizes(m.desc) >> 2; i++) kept.add(i);
            m.localVariables.removeIf(v -> !kept.contains(v.index));
        }
        pairs(m);
        return done;
    }

    private static boolean handler(MethodNode m, LabelNode label) {
        for (TryCatchBlockNode t : m.tryCatchBlocks) if (t.handler == label) return true;
        return false;
    }

                                         

    private Map<String, Object> fixedFields() {
        if (this.fixed != null) return this.fixed;
        Map<String, Object> found = new HashMap<>();
        Set<String> spoiled = new HashSet<>();
        Map<String, Integer> writes = new HashMap<>();
        Code.walk(this.store, new Code.Visitor() {
            private org.objectweb.asm.tree.analysis.Frame<Values.V>[] frames;

            @Override public void type(String shown, String path, ClassNode node) {
                for (FieldNode f : node.fields) if ((f.access & (Opcodes.ACC_STATIC | Opcodes.ACC_FINAL)) == (Opcodes.ACC_STATIC | Opcodes.ACC_FINAL) && f.value != null) found.put(node.name + " " + f.name + " " + f.desc, f.value);
            }

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                boolean setup = method.name.equals("<clinit>");
                if (insn == null) this.frames = setup ? frames(node, method) : null;
                if (!(insn instanceof FieldInsnNode f) || f.getOpcode() != Opcodes.PUTSTATIC) return;
                Index.Type owner = Transforms.this.index.fieldOwner(f.owner, f.name, f.desc);
                String key = (owner == null ? f.owner : owner.name) + " " + f.name + " " + f.desc;
                var frame = this.frames == null ? null : this.frames[method.instructions.indexOf(insn)];
                Object value = frame == null ? null : frame.getStack(frame.getStackSize() - 1).constant();
                boolean straight = setup && owner != null && owner.name.equals(node.name) && value != null && fits(value) && always(method, insn);
                if (!straight || writes.merge(key, 1, Integer::sum) > 1) spoiled.add(key);
                else found.put(key, value);
            }
        });
        spoiled.forEach(found::remove);
        return this.fixed = found;
    }

                                                                                        
    private static boolean always(MethodNode m, AbstractInsnNode insn) {
        int at = m.instructions.indexOf(insn);
        for (AbstractInsnNode other : m.instructions) {
            int from = m.instructions.indexOf(other);
            if (from < at && (other.getOpcode() >= Opcodes.IRETURN && other.getOpcode() <= Opcodes.RETURN)) return false;
            for (LabelNode l : Asm.targets(other)) if ((from < at) != (m.instructions.indexOf(l) <= at)) return false;
        }
        return m.tryCatchBlocks.stream().noneMatch(t -> at >= m.instructions.indexOf(t.start) && at < m.instructions.indexOf(t.end));
    }

    private int statics(ClassNode node, MethodNode m) {
        int done = 0;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (insn instanceof FieldInsnNode a && a.getOpcode() == Opcodes.GETSTATIC && a.desc.equals("[Ljava/lang/String;")) {
                done += element(node, m, a);
                continue;
            }
            if (!(insn instanceof FieldInsnNode f) || f.getOpcode() != Opcodes.GETSTATIC || !"IJFDZBCSLjava/lang/String;".contains(f.desc)) continue;
            Index.Type owner = this.index.fieldOwner(f.owner, f.name, f.desc);
            if (owner == null || !owner.own()) continue;
            Object value = fixedFields().get(owner.name + " " + f.name + " " + f.desc);
                                                                            
            if (value == null || (m.name.equals("<clinit>") && owner.name.equals(node.name))) continue;
            m.instructions.set(insn, push(value));
            done++;
        }
        return done;
    }

    private Vm vm() {
        if (this.vm == null) this.vm = new Vm(this.index, Math.max(1, (this.until - System.nanoTime()) / 1_000_000_000L));
        return this.vm;
    }

                                                                                                       
    private int element(ClassNode node, MethodNode m, FieldInsnNode f) {
        Set<LabelNode> used = used(m);
        AbstractInsnNode position = straight(f, used), load = position == null ? null : straight(position, used);
        if (load == null || load.getOpcode() != Opcodes.AALOAD || !(Values.number(position) instanceof Integer at)) return 0;
        Index.Type owner = this.index.fieldOwner(f.owner, f.name, f.desc);
        if (owner == null || !owner.own() || (m.name.equals("<clinit>") && owner.name.equals(node.name)) || changed().contains(owner.name + " " + f.name)) return 0;
        Object value = this.results.computeIfAbsent("[" + owner.name + " " + f.name, k -> {
            try {
                Object list = vm().field(owner.name, f.name, f.desc);
                return list == null ? UNKNOWN : list;
            } catch (Vm.Stop unknown) {
                return UNKNOWN;
            }
        });
        if (!(value instanceof Object[] list) || at < 0 || at >= list.length || !(list[at] instanceof String text) || !fits(text)) return 0;
        m.instructions.remove(f);
        m.instructions.remove(position);
        m.instructions.set(load, push(text));
        return 1;
    }

    private Set<String> changed;

                                                                                        
    private Set<String> changed() {
        if (this.changed != null) return this.changed;
        Set<String> out = new HashSet<>();
        Code.walk(this.store, new Code.Visitor() {
            @Override public void type(String shown, String path, ClassNode node) {}

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                if (insn != null || method.name.equals("<clinit>")) return;
                Set<String> lists = new HashSet<>();
                boolean writes = false;
                for (AbstractInsnNode at : method.instructions) {
                    writes |= at.getOpcode() == Opcodes.AASTORE;
                    if (!(at instanceof FieldInsnNode f) || !f.desc.equals("[Ljava/lang/String;")) continue;
                    if (f.getOpcode() == Opcodes.PUTSTATIC) out.add(f.owner + " " + f.name);
                    if (f.getOpcode() == Opcodes.GETSTATIC) lists.add(f.owner + " " + f.name);
                }
                if (writes) out.addAll(lists);
            }
        });
        return this.changed = out;
    }

    private int calls(ClassNode node, MethodNode m) {
        var frames = frames(node, m);
        if (frames == null) return 0;
        AbstractInsnNode[] all = m.instructions.toArray();
        int done = 0;
        for (int i = 0; i < all.length; i++) {
            if (!(all[i] instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC || frames[i] == null) continue;
            Type back = Type.getReturnType(call.desc);
            if (!back.getDescriptor().equals("Ljava/lang/String;") && (back.getSort() < Type.BOOLEAN || back.getSort() > Type.DOUBLE)) continue;
            Index.Type owner = this.index.methodOwner(call.owner, call.name, call.desc);
            int takes = Type.getArgumentTypes(call.desc).length;
            if (owner == null || !owner.own() || takes == 0) continue;
            List<Object> args = new ArrayList<>();
            for (int k = takes; k > 0; k--) {
                Object value = frames[i].getStack(frames[i].getStackSize() - k).constant();
                args.add(value == Values.NULL ? null : value);
                if (value == null) args = new ArrayList<>(List.of(UNKNOWN));
            }
            if (args.contains(UNKNOWN) || args.stream().anyMatch(a -> a != null && Vm.constant(a) == null)) continue;
            Object result = result(call, args, node.name, m.name);
            if (result == UNKNOWN || !fits(result)) continue;
            drop(m, call, frames[i], takes);
            m.instructions.set(call, push(result));
            done++;
        }
        if (done > 0) pairs(m);
        return done;
    }

    private Object result(MethodInsnNode call, List<Object> args, String type, String method) {
        if (vm().outOfTime()) return UNKNOWN;
                                                                                    
        return this.results.computeIfAbsent(call.owner + call.name + call.desc + args + type + "." + method, k -> {
            try {
                Object first = this.vm.call(call.owner, call.name, call.desc, new ArrayList<>(args), type, method);
                Object again = this.vm.call(call.owner, call.name, call.desc, new ArrayList<>(args), type, method);
                                                                                         
                return Vm.constant(first) != null && first.equals(again) ? first : UNKNOWN;
            } catch (Vm.Stop unknown) {
                return UNKNOWN;
            }
        });
    }

                                                          
    static List<String> all() {
        return new ArrayList<>(new LinkedHashSet<>(List.of("attributes", "annotations", "duplicates", "longannotations", "longexceptions", "signatures", "varargs", "variabletable", "cycles",
            "dead", "constants", "statics", "calls", "constants", "predicates", "gotos", "trycatch", "catches", "dead", "variables", "kotlin", "sources", "enums", "illegal")));
    }

    static String list() {
        StringBuilder out = new StringBuilder();
        List<String> order = all();
        for (Tool t : TOOLS) out.append(t.id).append('\t').append(t.group).append('\t').append(t.title).append('\t').append(t.about).append('\t').append(order.indexOf(t.id)).append('\n');
        return out.toString();
    }
}
