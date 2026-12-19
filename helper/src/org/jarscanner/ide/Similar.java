package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

                                                                                
final class Similar {
    private static final class Method {
        final MethodNode node;
        final int[] marks;

        Method(MethodNode node, int[] marks) {
            this.node = node;
            this.marks = marks;
        }
    }

    private static final class Shape {
        ClassNode node;
        final List<Method> methods = new ArrayList<>();
                                                                   
        int[] marks;
    }

    private record Pair(Shape own, Shape other, double score) {}
    private record Match(Method own, Method other, double score) {}

    private static boolean java(String name) { return name.startsWith("java/") || name.startsWith("javax/"); }

    private static String shape(String desc) { return Mapping.desc(desc, n -> java(n) ? n : "?"); }

    private static int[] sorted(List<Integer> marks) { return marks.stream().mapToInt(Integer::intValue).sorted().toArray(); }

    private static Shape shape(ClassNode node) {
        Shape out = new Shape();
        out.node = node;
        List<Integer> all = new ArrayList<>();
        for (FieldNode f : node.fields) if ((f.access & Opcodes.ACC_SYNTHETIC) == 0) all.add(("f" + shape(f.desc) + (f.access & Opcodes.ACC_STATIC)).hashCode());
        for (String i : node.interfaces) if (java(i)) all.add(("i" + i).hashCode());
        if (node.superName != null && java(node.superName)) all.add(("s" + node.superName).hashCode());
        for (MethodNode m : node.methods) {
            List<Integer> marks = new ArrayList<>();
            marks.add(("m" + shape(m.desc) + (m.access & Opcodes.ACC_STATIC) + (m.name.startsWith("<") ? m.name : "")).hashCode());
            String a = "", b = "";
            for (AbstractInsnNode insn : m.instructions) {
                if (insn.getOpcode() < 0) continue;
                String text = switch (insn) {
                    case MethodInsnNode c -> java(c.owner) ? c.owner + c.name + c.desc : "call" + shape(c.desc);
                    case FieldInsnNode c -> java(c.owner) ? c.owner + c.name : insn.getOpcode() + shape(c.desc);
                    case TypeInsnNode c -> insn.getOpcode() + (java(c.desc) ? c.desc : "");
                    case LdcInsnNode c -> c.cst instanceof Type ? "type" : "c" + c.cst;
                    case IntInsnNode c -> "n" + c.operand;
                    default -> String.valueOf(insn.getOpcode());
                };
                marks.add((a + " " + b + " " + text).hashCode());
                                                                     
                if (insn instanceof LdcInsnNode l && l.cst instanceof String s && s.length() > 3) for (int i = 0; i < 3; i++) marks.add(("t" + i + s).hashCode());
                a = b;
                b = text;
            }
            out.methods.add(new Method(m, sorted(marks)));
            all.addAll(marks);
        }
        out.marks = sorted(all);
        return out;
    }

                                                        
    private static double score(int[] a, int[] b) {
        if (a.length == 0 && b.length == 0) return 1;
        int same = 0;
        for (int i = 0, k = 0; i < a.length && k < b.length; ) {
            if (a[i] == b[k]) {
                same++;
                i++;
                k++;
            } else if (a[i] < b[k]) i++;
            else k++;
        }
        return 2.0 * same / (a.length + b.length);
    }

    private static List<Shape> shapes(ClassStore store) {
        List<Shape> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        store.files.forEach((path, data) -> {
            ClassNode node = Code.read(data, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
            if (node != null && (node.access & Opcodes.ACC_MODULE) == 0 && seen.add(node.name)) out.add(shape(node));
        });
        return out;
    }

       
                                                                                                                     
                     
       
    static String compare(ClassStore store, ClassStore second, int percent) {
        List<Shape> own = shapes(store), other = shapes(second);
                                                                                           
        Map<Integer, List<Shape>> places = new HashMap<>();
        for (Shape s : other) Arrays.stream(s.marks).distinct().forEach(mark -> places.computeIfAbsent(mark, k -> new ArrayList<>(1)).add(s));
        List<Pair> pairs = new ArrayList<>();
        for (Shape a : own) {
            Map<Shape, Double> near = new HashMap<>();
            Arrays.stream(a.marks).distinct().forEach(mark -> {
                List<Shape> in = places.getOrDefault(mark, List.of());
                if (in.size() <= 40) for (Shape b : in) near.merge(b, 1.0 / in.size(), Double::sum);
            });
            near.entrySet().stream().sorted((x, y) -> Double.compare(y.getValue(), x.getValue())).limit(12).forEach(e -> {
                double score = score(a.marks, e.getKey().marks);
                                                                
                if (a.node.name.equals(e.getKey().node.name)) score += 0.02;
                if (score * 100 >= percent) pairs.add(new Pair(a, e.getKey(), score));
            });
        }
        pairs.sort((x, y) -> x.score != y.score ? Double.compare(y.score, x.score) : Integer.compare(y.own.marks.length, x.own.marks.length));
        Set<Shape> used = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Pair> found = new ArrayList<>();
        for (Pair p : pairs) {
            if (used.contains(p.own) || used.contains(p.other)) continue;
            used.add(p.own);
            used.add(p.other);
            found.add(p);
        }
        Mapping names = new Mapping();
        for (Pair p : found) names.classes.put(p.own.node.name, p.other.node.name);
        StringBuilder out = new StringBuilder();
        for (Pair p : found) {
            out.append("c\t").append(Asm.escape(p.own.node.name)).append('\t').append(Asm.escape(p.other.node.name)).append('\t').append(percent(p.score)).append('\n');
            methods(p, names, percent, out);
            fields(p, names, out);
        }
        return out.toString();
    }

    private static int percent(double score) { return (int) (Math.min(1, score) * 100); }

    private static void methods(Pair p, Mapping names, int percent, StringBuilder out) {
        List<Match> all = new ArrayList<>();
        for (Method a : p.own.methods) {
            if (a.node.name.startsWith("<")) continue;
            for (Method b : p.other.methods) {
                if (b.node.name.startsWith("<") || (a.node.access & Opcodes.ACC_STATIC) != (b.node.access & Opcodes.ACC_STATIC) || !shape(a.node.desc).equals(shape(b.node.desc))) continue;
                double score = score(a.marks, b.marks);
                                                                        
                if (names.desc(a.node.desc).equals(b.node.desc)) score += 0.05;
                if (a.node.name.equals(b.node.name)) score += 0.02;
                if (score * 100 >= percent) all.add(new Match(a, b, score));
            }
        }
        all.sort((x, y) -> Double.compare(y.score, x.score));
        Set<Method> used = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Match m : all) {
            if (used.contains(m.own) || used.contains(m.other)) continue;
                                                                  
            if (all.stream().anyMatch(o -> o != m && o.own == m.own && o.score == m.score && !used.contains(o.other))) continue;
            used.add(m.own);
            used.add(m.other);
            row(out, "m", m.own.node.name, m.own.node.desc, m.other.node.name, m.score);
        }
    }

    private static void fields(Pair p, Mapping names, StringBuilder out) {
                                                                                      
        Map<String, List<FieldNode>> own = new HashMap<>(), other = new HashMap<>();
        for (FieldNode f : p.own.node.fields) own.computeIfAbsent((f.access & Opcodes.ACC_STATIC) + names.desc(f.desc), k -> new ArrayList<>()).add(f);
        for (FieldNode f : p.other.node.fields) other.computeIfAbsent((f.access & Opcodes.ACC_STATIC) + f.desc, k -> new ArrayList<>()).add(f);
        own.forEach((key, list) -> {
            List<FieldNode> with = other.getOrDefault(key, List.of());
            if (list.size() != with.size() || (list.size() > 1 && p.score < 0.9)) return;
            for (int i = 0; i < list.size(); i++) row(out, "f", list.get(i).name, list.get(i).desc, with.get(i).name, p.score);
        });
    }

    private static void row(StringBuilder out, String kind, String name, String desc, String other, double score) {
        out.append(kind).append('\t').append(Asm.escape(name)).append('\t').append(Asm.desc(desc)).append('\t').append(Asm.escape(other)).append('\t').append(percent(score)).append('\n');
    }
}
