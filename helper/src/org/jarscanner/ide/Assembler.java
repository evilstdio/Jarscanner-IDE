package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Frame;

                                                                                                                  
final class Assembler {
                                                                                            
    static final class Writer extends ClassWriter {
        private final Index index;
                                                                   
        String missing;

        Writer(Index index, int flags) {
            super(flags);
            this.index = index;
        }

        @Override protected String getCommonSuperClass(String a, String b) {
            String common = Values.common(this.index, a, b);
            if (common.equals("java/lang/Object")) for (String name : new String[] {a, b}) if (!Values.known(this.index, name)) this.missing = name;
            return common;
        }
    }

                                                                                                                                        
    record Result(String problems, Map<String, byte[]> classes) {}

    static Result assemble(Index index, String path, String text) {
        AsmReader read = new AsmReader(text);
        List<AsmReader.Problem> problems = new ArrayList<>(read.problems);
        List<String> warnings = new ArrayList<>();
        Map<String, byte[]> classes = new TreeMap<>();
        Map<String, String> paths = new LinkedHashMap<>();
        Map<String, ClassNode> old = new HashMap<>();
        for (String file : index.store.family(path)) {
            ClassNode node = Code.read(index.store.files.get(file), 0);
            if (node == null) continue;
            paths.put(node.name, file);
            old.put(node.name, node);
        }
        String main = paths.isEmpty() ? ClassStore.nameOf(path, new byte[0]) : paths.keySet().iterator().next();
        Map<String, Boolean> seen = new HashMap<>();
        for (AsmReader.Unit unit : read.units) {
            if (seen.put(unit.name, true) != null) problems.add(new AsmReader.Problem(unit.line, 1, 200, unit.name + " is in this text twice."));
            else if (!unit.name.equals(main) && !unit.name.startsWith(main + "$")) problems.add(new AsmReader.Problem(unit.line, 1, 200, "This text has to hold " + main + " and its inner classes. Use Rename to change a name everywhere."));
            else build(index, unit, old.get(unit.name), paths.getOrDefault(unit.name, path.substring(0, path.length() - 6) + unit.name.substring(main.length()) + ".class"), problems, warnings, classes);
        }
        if (problems.isEmpty() && !seen.containsKey(main)) problems.add(new AsmReader.Problem(1, 1, 2, "The class " + main + " is missing. Delete the file to remove it."));
        paths.forEach((name, file) -> {
            if (!seen.containsKey(name)) classes.put(file, null);
        });
        StringBuilder out = new StringBuilder();
        problems.stream().sorted((a, b) -> Integer.compare(a.line, b.line)).limit(200).forEach(p -> out.append(p).append('\n'));
        warnings.forEach(w -> out.append(w).append('\n'));
        return new Result(out.toString(), problems.isEmpty() ? classes : Map.of());
    }

    private static void build(Index index, AsmReader.Unit unit, ClassNode old, String file, List<AsmReader.Problem> problems, List<String> warnings, Map<String, byte[]> classes) {
        ClassNode node = old != null ? old : new ClassNode();
        String before = old == null ? null : shape(old);
        int keep = ~Asm.mask('c');
        node.access = old == null ? unit.access | ((unit.access & Opcodes.ACC_INTERFACE) != 0 ? Opcodes.ACC_ABSTRACT : Opcodes.ACC_SUPER) : unit.access | (old.access & keep);
        if (unit.version != 0) node.version = unit.version;
        else if (old == null) node.version = Opcodes.V1_8;
                                                                          
        if (old != null && !(unit.parent.equals(old.superName) && unit.interfaces.equals(old.interfaces))) node.signature = null;
        node.name = unit.name;
        if (!"java/lang/Object".equals(node.name) && (node.access & Opcodes.ACC_MODULE) == 0) node.superName = unit.parent;
        node.interfaces = new ArrayList<>(unit.interfaces);

        Map<String, FieldNode> fields = new HashMap<>();
        for (FieldNode f : node.fields) fields.put(f.name + " " + f.desc, f);
        List<FieldNode> newFields = new ArrayList<>();
        for (FieldNode f : unit.fields) {
            FieldNode known = fields.get(f.name + " " + f.desc);
            if (known != null) {
                known.access = f.access | (known.access & ~Asm.mask('f'));
                known.value = f.value;
            }
            newFields.add(known != null ? known : f);
        }
        node.fields = newFields;

        Map<String, MethodNode> methods = new HashMap<>();
        for (MethodNode m : node.methods) methods.put(m.name + m.desc, m);
        List<MethodNode> newMethods = new ArrayList<>();
        List<AsmReader.Body> changed = new ArrayList<>();
        for (AsmReader.Body body : unit.methods) {
            MethodNode known = methods.get(body.method.name + body.method.desc);
            if (known != null && !body.broken && Asm.text(known).equals(body.text)) {
                newMethods.add(known);
                continue;
            }
            MethodNode fresh = body.method;
            if (known != null) keepDetails(known, body);
            if (!body.broken && Asm.hasBody(fresh)) {
                try {
                    frames(index, node.name, fresh, true);
                    for (AbstractInsnNode insn : fresh.instructions) tooNew(insn, node.version & 0xFFFF);
                } catch (AnalyzerException error) {
                    body.broken = true;
                    problems.add(at(body, error));
                }
            }
            changed.add(body);
            newMethods.add(fresh);
        }
        node.methods = newMethods;
        if (!problems.isEmpty() || (changed.isEmpty() && shape(node).equals(before))) return;

        for (AsmReader.Body body : changed) {
            if (!Asm.hasBody(body.method)) continue;
            try {
                MethodNode done = withFrames(index, node, body.method, name -> warnings.add("warning\t" + body.start + "\t1\t200\t" + Main.dotted(name)
                    + " isn't in this JAR, so Java may refuse this method. Add the library it comes from in the settings."));
                names(done, body);
                newMethods.set(newMethods.indexOf(body.method), done);
            } catch (RuntimeException error) {
                problems.add(new AsmReader.Problem(body.start, 1, 200, "This method can't be written: " + Main.message(error)));
            }
        }
        if (!problems.isEmpty()) return;
        try {
            ClassWriter writer = new ClassWriter(0);
            node.accept(writer);
            classes.put(file, writer.toByteArray());
        } catch (RuntimeException error) {
            problems.add(new AsmReader.Problem(unit.line, 1, 200, "This class can't be written: " + Main.message(error)));
        }
    }

                                                           
    private static void tooNew(AbstractInsnNode insn, int version) throws AnalyzerException {
        int needed = insn instanceof InvokeDynamicInsnNode ? 51 : 0;
        if (insn instanceof LdcInsnNode l) needed = l.cst instanceof org.objectweb.asm.ConstantDynamic ? 55 : l.cst instanceof org.objectweb.asm.Handle || l.cst instanceof Type t && t.getSort() == Type.METHOD ? 51 : l.cst instanceof Type ? 49 : 0;
        if (insn instanceof MethodInsnNode m && m.itf && m.getOpcode() != Opcodes.INVOKEINTERFACE) needed = 52;
        if (version < needed) throw new AnalyzerException(insn, "This needs Java " + (needed - 44) + ". Change the first line to VERSION " + needed + ".");
    }

                                                                             
    private static String shape(ClassNode node) {
        StringBuilder out = new StringBuilder(node.version + Asm.head(node) + "\n");
        for (FieldNode f : node.fields) out.append(Asm.field(f)).append('\n');
        for (MethodNode m : node.methods) out.append(Asm.methodHead(m)).append('\n');
        return out.toString();
    }

    private static AsmReader.Problem at(AsmReader.Body body, AnalyzerException error) {
        Integer line = error.node == null ? null : body.lines.get(error.node);
        String message = error.getMessage() == null ? "This code doesn't work out." : error.getMessage().replaceFirst("^Error at instruction \\d+: ", "");
        if (message.contains("empty stack") || error.getCause() instanceof IndexOutOfBoundsException) message = "This needs more values on the stack than there are.";
        else if (message.contains("Incompatible stack heights")) message = "Code that jumps here leaves a different number of values on the stack.";
        else if (message.contains("Execution can fall off")) message = "The code runs past the end of the method. End it with a return, a jump or ATHROW.";
        return new AsmReader.Problem(line == null ? body.start : line, 1, 200, message);
    }

    private static void keepDetails(MethodNode old, AsmReader.Body body) {
        MethodNode m = body.method;
        m.access |= old.access & ~Asm.mask('m');
        m.signature = old.signature;
        m.parameters = old.parameters;
        m.visibleAnnotations = old.visibleAnnotations;
        m.invisibleAnnotations = old.invisibleAnnotations;
        m.visibleTypeAnnotations = old.visibleTypeAnnotations;
        m.invisibleTypeAnnotations = old.invisibleTypeAnnotations;
        m.visibleParameterAnnotations = old.visibleParameterAnnotations;
        m.invisibleParameterAnnotations = old.invisibleParameterAnnotations;
        m.visibleAnnotableParameterCount = old.visibleAnnotableParameterCount;
        m.invisibleAnnotableParameterCount = old.invisibleAnnotableParameterCount;
        m.annotationDefault = old.annotationDefault;
        m.attrs = old.attrs;
        body.method.localVariables = old.localVariables == null ? null : new ArrayList<>(old.localVariables);
    }

                                                                                   
    static Frame<Values.V>[] frames(Index index, String owner, MethodNode method, boolean check) throws AnalyzerException {
        return new Analyzer<>(new Values(index, check)).analyzeAndComputeMaxs(owner, method);
    }

                                                                 
    static MethodNode withFrames(Index index, ClassNode owner, MethodNode method, java.util.function.Consumer<String> missing) {
        List<LocalVariableNode> variables = method.localVariables;
        method.localVariables = null;
        boolean old = (owner.version & 0xFFFF) < Opcodes.V1_6;
        Writer writer = new Writer(index, old ? ClassWriter.COMPUTE_MAXS : ClassWriter.COMPUTE_FRAMES);
        writer.visit(owner.version, owner.access, owner.name, null, owner.superName, null);
        for (AbstractInsnNode insn : method.instructions.toArray()) if (insn instanceof FrameNode) method.instructions.remove(insn);
        method.accept(writer);
        writer.visitEnd();
        if (writer.missing != null) missing.accept(writer.missing);
        ClassNode result = new ClassNode();
        new ClassReader(writer.toByteArray()).accept(result, 0);
        method.localVariables = variables;
        return result.methods.get(0);
    }

                                                                       
    private static void names(MethodNode done, AsmReader.Body body) {
        Map<Integer, LocalVariableNode> old = new HashMap<>();
        if (body.method.localVariables != null) for (LocalVariableNode v : body.method.localVariables) old.putIfAbsent(v.index, v);
        LabelNode start = new LabelNode(), end = new LabelNode();
        List<LocalVariableNode> list = new ArrayList<>();
        Type[] args = Type.getArgumentTypes(done.desc);
        Map<Integer, String> types = new HashMap<>();
        int slot = (done.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (Type arg : args) {
            types.put(slot, arg.getDescriptor());
            slot += arg.getSize();
        }
        for (AbstractInsnNode insn : done.instructions) {
            if (!(insn instanceof VarInsnNode v)) continue;
            String kind = switch (v.getOpcode()) {
                case Opcodes.ISTORE -> "I";
                case Opcodes.LSTORE -> "J";
                case Opcodes.FSTORE -> "F";
                case Opcodes.DSTORE -> "D";
                case Opcodes.ASTORE -> "Ljava/lang/Object;";
                default -> null;
            };
            if (kind != null) types.putIfAbsent(v.var, kind);
        }
        new TreeMap<>(body.names).forEach((index, name) -> {
            LocalVariableNode known = old.get(index);
            String desc = known != null ? known.desc : types.get(index);
            if (desc != null && !name.equals("this")) list.add(new LocalVariableNode(name, desc, known == null ? null : known.signature, start, end, index));
        });
        if (list.isEmpty()) return;
        done.instructions.insert(start);
        done.instructions.add(end);
        done.localVariables = list;
        for (LocalVariableNode v : list) done.maxLocals = Math.max(done.maxLocals, v.index + Type.getType(v.desc).getSize());
    }

                                           

       
                                                                                                                       
                                                                                          
       
    static String state(Index index, String text, int line) {
        AsmReader read = new AsmReader(text);
        for (AsmReader.Unit unit : read.units) {
            for (AsmReader.Body body : unit.methods) {
                if (line <= body.start || line >= body.end || !Asm.hasBody(body.method)) continue;
                Frame<Values.V>[] frames;
                Analyzer<Values.V> analyzer = new Analyzer<>(new Values(index, false));
                try {
                    frames = analyzer.analyzeAndComputeMaxs(unit.name, body.method);
                } catch (AnalyzerException | RuntimeException error) {
                    frames = analyzer.getFrames();
                }
                AbstractInsnNode found = null;
                for (AbstractInsnNode insn : body.method.instructions) {
                    Integer at = body.lines.get(insn);
                    if (at != null && at <= line && (found == null || at > body.lines.get(found))) found = insn;
                }
                if (found == null || frames == null) return "";
                int position = body.method.instructions.indexOf(found);
                Frame<Values.V> frame = position < frames.length ? frames[position] : null;
                if (frame == null) return "never\n";
                StringBuilder out = new StringBuilder("stack\n");
                for (int i = frame.getStackSize() - 1; i >= 0; i--) out.append(shown(frame.getStack(i))).append('\n');
                out.append("vars\n");
                for (int i = 0; i < frame.getLocals(); i++) {
                    Values.V v = frame.getLocal(i);
                    if (v.type() != null) out.append(i).append('\t').append(body.names.getOrDefault(i, "")).append('\t').append(shown(v)).append('\n');
                }
                return out.toString();
            }
        }
        return "";
    }

    private static String shown(Values.V value) {
        String text = value.toString();
        return text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }

                                                                                                 
    static Map<AbstractInsnNode, String> printed(MethodNode method) {
        Map<AbstractInsnNode, String> out = new IdentityHashMap<>();
        Asm.Labels labels = Asm.labels(method);
        Map<Integer, String> names = Asm.names(method);
        for (AbstractInsnNode insn : method.instructions) if (insn.getOpcode() >= 0) out.put(insn, Asm.insn(insn, labels, names));
        return out;
    }
}
