package org.jarscanner.ide;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

   
                                                                                                                 
                                                                                                             
   
final class Bytecode {
    private static final int LAST = 65_000;

    record View(String text, String lines) {}

    static View print(ClassStore store, String path) throws Exception {
        Out out = new Out();
        List<String> family = store.family(path);
        if (family.isEmpty()) store.get(path);
        for (String member : family) {
            if (out.text.length() > 0) out.add("\n");
            try {
                print(store.files.get(member), out);
            } catch (RuntimeException error) {
                out.add("// " + member + " can't be shown: " + Main.message(error).replace('\n', ' ') + "\n");
            }
        }
        return new View(out.text.toString(), out.lines.toString());
    }

    private static final class Out {
        final StringBuilder text = new StringBuilder();
        final StringBuilder lines = new StringBuilder();
        int line = 1;
        int instruction;

        void add(String value) {
            this.text.append(value);
            for (int i = 0; i < value.length(); i++) if (value.charAt(i) == '\n') this.line++;
        }
    }

    private static void print(byte[] data, Out out) {
        ClassNode type = new ClassNode();
        new ClassReader(data).accept(type, ClassReader.SKIP_FRAMES);
        Asm.print(type, (line, insn) -> {
            if (insn != null) out.lines.append(out.line).append(':').append(++out.instruction).append(' ');
            out.add(line + "\n");
        });
    }

                                                                                           
    static Map<String, byte[]> numbered(ClassStore store, List<String> family) {
        Map<String, byte[]> result = new HashMap<>();
        int[] next = {0};
        for (String path : family) {
            byte[] data = store.files.get(path);
            int before = next[0];
            try {
                ClassWriter writer = new ClassWriter(0);
                new ClassReader(data).accept(new ClassVisitor(Opcodes.ASM9, writer) {
                    @Override
                    public void visit(int v, int a, String n, String s, String p, String[] i) {
                        super.visit(v, n.contains("$") ? a : a & ~Opcodes.ACC_SYNTHETIC, n, s, p, i);
                    }

                    @Override
                    public FieldVisitor visitField(int a, String n, String d, String s, Object v) {
                        return super.visitField(n.contains("$") ? a : a & ~Opcodes.ACC_SYNTHETIC, n, d, s, v);
                    }

                    @Override
                    public MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                                                                                                    
                        if ((a & Opcodes.ACC_BRIDGE) == 0 && !n.contains("lambda$") && !n.startsWith("access$")
                                && !n.startsWith("$") && !n.startsWith("<")) {
                            a &= ~Opcodes.ACC_SYNTHETIC;
                        }
                        return new Numbering(super.visitMethod(a, n, d, s, e), next);
                    }
                }, 0);
                result.put(path, writer.toByteArray());
            } catch (RuntimeException damaged) {
                result.put(path, data);
                next[0] = before;
            }
        }
        return result;
    }

    private static final class Numbering extends MethodVisitor {
        private final int[] next;

        Numbering(MethodVisitor out, int[] next) {
            super(Opcodes.ASM9, out);
            this.next = next;
        }

        private void mark() {
            if (++this.next[0] > LAST) return;
            Label label = new Label();
            super.visitLabel(label);
            super.visitLineNumber(this.next[0], label);
        }

        @Override public void visitLineNumber(int line, Label start) {}
        @Override public void visitInsn(int o) { mark(); super.visitInsn(o); }
        @Override public void visitIntInsn(int o, int v) { mark(); super.visitIntInsn(o, v); }
        @Override public void visitVarInsn(int o, int v) { mark(); super.visitVarInsn(o, v); }
        @Override public void visitTypeInsn(int o, String t) { mark(); super.visitTypeInsn(o, t); }
        @Override public void visitFieldInsn(int o, String w, String n, String d) { mark(); super.visitFieldInsn(o, w, n, d); }
        @Override public void visitMethodInsn(int o, String w, String n, String d, boolean i) { mark(); super.visitMethodInsn(o, w, n, d, i); }
        @Override public void visitInvokeDynamicInsn(String n, String d, Handle b, Object... a) { mark(); super.visitInvokeDynamicInsn(n, d, b, a); }
        @Override public void visitJumpInsn(int o, Label l) { mark(); super.visitJumpInsn(o, l); }
        @Override public void visitLdcInsn(Object v) { mark(); super.visitLdcInsn(v); }
        @Override public void visitIincInsn(int v, int i) { mark(); super.visitIincInsn(v, i); }
        @Override public void visitTableSwitchInsn(int a, int b, Label d, Label... l) { mark(); super.visitTableSwitchInsn(a, b, d, l); }
        @Override public void visitLookupSwitchInsn(Label d, int[] k, Label[] l) { mark(); super.visitLookupSwitchInsn(d, k, l); }
        @Override public void visitMultiANewArrayInsn(String d, int n) { mark(); super.visitMultiANewArrayInsn(d, n); }
    }
}
