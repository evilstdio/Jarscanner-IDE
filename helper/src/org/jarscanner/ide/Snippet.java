package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.*;

                                                                                                             
final class Snippet {
    private static final String IMPORTS = "import java.util.*; import java.util.function.*; import java.io.*; ";

       
                                                                             
                                                                                
       
    static List<String> compile(ClassStore store, String path, String method, String code) throws Exception {
        byte[] data = store.get(path);
        ClassNode type = Code.read(data, ClassReader.SKIP_FRAMES);
        if (type == null) throw new IllegalArgumentException("This class can't be read.");
        MethodNode target = null;
        for (MethodNode m : type.methods) if ((m.name + m.desc).equals(method)) target = m;

                                                                                              
        ClassStore open = store.copy();
        for (String member : store.family(path)) {
            ClassWriter writer = new ClassWriter(0);
            new ClassReader(store.files.get(member)).accept(new Opener(writer), ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
            open.put(member, writer.toByteArray());
        }
        int slash = type.name.lastIndexOf('/');
        String folder = slash < 0 ? "" : type.name.substring(0, slash + 1);
        String own = folder + "Snippet$Code";
        boolean extend = (type.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ENUM | Opcodes.ACC_RECORD | Opcodes.ACC_MODULE)) == 0 && type.name.indexOf('$') < 0;
        boolean fixed = target == null || (target.access & Opcodes.ACC_STATIC) != 0 || !extend;

        Map<Integer, String> slots = target == null ? new LinkedHashMap<>() : new LinkedHashMap<>(Asm.names(target));
        List<String> params = new ArrayList<>(), names = new ArrayList<>();
        Map<String, Integer> known = new LinkedHashMap<>();
        if (target != null) {
            int slot = (target.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1, i = 0;
            for (Type arg : Type.getArgumentTypes(target.desc)) {
                String name = slots.getOrDefault(slot, "arg" + ++i);
                params.add(source(store, arg) + " " + name);
                names.add(name);
                known.put(name, slot);
                slot += arg.getSize();
            }
            if (target.localVariables != null) {
                for (LocalVariableNode v : target.localVariables) {
                    if (known.containsKey(v.name) || v.name.equals("this") || !v.name.equals(slots.get(v.index))) continue;
                    params.add(source(store, Type.getType(v.desc)) + " " + v.name);
                    names.add(v.name);
                    known.put(v.name, v.index);
                }
            }
        }
        boolean returns = code.matches("(?s).*\\breturn\\b\\s*[^;\\s].*");
        String back = returns ? target == null || target.name.equals("<init>") ? "Object" : source(store, Type.getReturnType(target.desc)) : "void";
        String head = (folder.isEmpty() ? "" : "package " + Main.dotted(folder.substring(0, folder.length() - 1)) + "; ") + IMPORTS
            + (extend ? "import static " + Main.dotted(type.name) + ".*; " : "") + "abstract class Snippet$Code" + (extend ? " extends " + type.name.substring(slash + 1) : "") + " { "
            + (extend ? constructor(store, type) : "") + (fixed ? "static " : "") + back + " code(" + String.join(", ", params) + ") throws Throwable {\n";
        List<byte[]> answer = new ArrayList<>();
        String file = ClassStore.archiveOf(path) + own + ".class";
        String level = Integer.toString(Math.clamp((type.version & 0xFFFF) - 44, 8, 25));
        SourceCompiler.compile(open, level, List.of(new String[][] {{file, head + code + "\n}}"}}), answer);
        StringBuilder problems = new StringBuilder();
        for (String line : Main.text(answer, 0).split("\n")) {
            String[] p = line.split("\t", 6);
            if (p.length < 6 || !p[0].equals("error")) continue;
            problems.append("error\t").append(Math.max(1, Integer.parseInt(p[2]) - 1)).append('\t').append(p[3]).append('\t').append(p[4]).append('\t').append(p[5]).append('\n');
        }
        if (!problems.isEmpty()) return List.of(problems.toString(), "");
        ClassNode made = new ClassNode();
        for (int i = 3; i + 1 < answer.size(); i += 2) {
            if (!Main.text(answer, i).equals(file)) continue;
            new ClassReader(answer.get(i + 1)).accept(new ClassRemapper(made, new SimpleRemapper(Opcodes.ASM9, own, type.name)), ClassReader.SKIP_FRAMES);
        }
        for (MethodNode m : made.methods) if (m.name.equals("code")) return List.of("", text(m, names, known, fixed));
        throw new IllegalArgumentException("The code could not be compiled.");
    }

    private static String text(MethodNode m, List<String> params, Map<String, Integer> known, boolean fixed) {
                                                                                                            
        Map<Integer, String> names = new LinkedHashMap<>(Asm.names(m));
        int slot = fixed ? 0 : 1;
        Type[] args = Type.getArgumentTypes(m.desc);
        for (int i = 0; i < args.length; i++) {
            names.put(slot, params.get(i));
            slot += args[i].getSize();
        }
        for (int i = slot; i < m.maxLocals + 2; i++) names.putIfAbsent(i, "temp" + (i - slot + 1));
        Asm.Labels labels = new Asm.Labels("N");
        AbstractInsnNode last = m.instructions.getLast();
        while (last != null && last.getOpcode() < 0) last = last.getPrevious();
        boolean end = last != null && last.getOpcode() == Opcodes.RETURN && m.desc.endsWith("V");
        StringBuilder out = new StringBuilder();
        for (TryCatchBlockNode t : m.tryCatchBlocks) out.append("        TRYCATCH ").append(labels.of(t.start)).append(' ').append(labels.of(t.end)).append(' ').append(labels.of(t.handler)).append(' ').append(t.type == null ? "*" : Asm.escape(t.type)).append('\n');
        for (AbstractInsnNode insn : m.instructions) Asm.targets(insn).forEach(labels::of);
        for (AbstractInsnNode insn : m.instructions) {
            if (insn instanceof LabelNode l && labels.used(l)) out.append("      ").append(labels.of(l)).append(":\n");
            if (insn.getOpcode() >= 0 && !(end && insn == last)) out.append("        ").append(Asm.insn(insn, labels, names)).append('\n');
        }
        return out.toString();
    }

                                                                           
    private static String source(ClassStore store, Type type) {
        if (type.getSort() == Type.ARRAY) return source(store, type.getElementType()) + "[]".repeat(type.getDimensions());
        if (type.getSort() != Type.OBJECT) return type.getClassName();
        String name = type.getInternalName();
        for (String part : name.split("[/$]")) if (!Index.isIdentifier(part)) return "Object";
        return store.index().get(name) == null ? "Object" : name.replace('/', '.').replace('$', '.');
    }

                                                                    
    private static String constructor(ClassStore store, ClassNode type) {
        for (MethodNode m : type.methods) {
            if (!m.name.equals("<init>")) continue;
            List<String> args = new ArrayList<>();
            for (Type arg : Type.getArgumentTypes(m.desc)) args.add(arg.getSort() < Type.ARRAY ? arg.getSort() == Type.BOOLEAN ? "false" : "(" + arg.getClassName() + ") 0" : "(" + source(store, arg) + ") null");
            return "Snippet$Code() throws Throwable { super(" + String.join(", ", args) + "); } ";
        }
        return "";
    }

    private static final class Opener extends ClassVisitor {
        Opener(ClassVisitor out) { super(Opcodes.ASM9, out); }

        private static int open(int access) {
            return access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED | Opcodes.ACC_SYNTHETIC) | Opcodes.ACC_PUBLIC;
        }

        @Override public void visit(int version, int access, String name, String signature, String parent, String[] interfaces) {
            super.visit(version, open(access) & ~Opcodes.ACC_FINAL, name, signature, parent, interfaces);
        }

        @Override public void visitPermittedSubclass(String name) {}

        @Override public void visitInnerClass(String name, String outer, String inner, int access) { super.visitInnerClass(name, outer, inner, open(access)); }

        @Override public FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
            return super.visitField(open(access) & ~Opcodes.ACC_FINAL, name, desc, signature, null);
        }

        @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
            return super.visitMethod(name.equals("<clinit>") ? access : open(access) & ~Opcodes.ACC_FINAL, name, desc, signature, exceptions);
        }
    }
}
