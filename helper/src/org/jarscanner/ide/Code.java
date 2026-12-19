package org.jarscanner.ide;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

                                                                                          
final class Code {
    interface Visitor {
        void type(String shown, String path, ClassNode node);
                                                                                                        
        void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number);
    }

                                                                                     
    static String shown(ClassStore store, String path) {
        int start = path.lastIndexOf('/') + 1;
        int dollar = path.indexOf('$', start + 1);
        if (dollar < 0 || !path.endsWith(".class")) return path;
        String outer = path.substring(0, dollar) + ".class";
        return store.files.containsKey(outer) ? outer : path;
    }

    static void walk(ClassStore store, Visitor visitor) {
        Set<String> seen = new HashSet<>();
        for (String path : store.files.keySet()) {
            if (!seen.contains(path) && shown(store, path).equals(path)) walk(store, path, seen, visitor);
        }
    }

    static void walk(ClassStore store, String shown, Set<String> seen, Visitor visitor) {
        int number = 0;
        List<String> family = store.family(shown);
        for (String path : family.isEmpty() ? List.of(shown) : family) {
            if (!seen.add(path)) continue;
            ClassNode node = read(store.files.get(path), ClassReader.SKIP_FRAMES);
            if (node == null) continue;
            visitor.type(shown, path, node);
            for (MethodNode method : node.methods) {
                visitor.insn(shown, node, method, null, number + 1);
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn.getOpcode() >= 0) visitor.insn(shown, node, method, insn, ++number);
                }
            }
        }
    }

    static ClassNode read(byte[] data, int flags) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(data).accept(node, flags);
            return node;
        } catch (RuntimeException damaged) {
            return null;
        }
    }
}
