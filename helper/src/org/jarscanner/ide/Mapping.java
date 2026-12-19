package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import org.objectweb.asm.Type;

   
                                                                         
                                                                                                              
   
final class Mapping {
    record Member(boolean method, String owner, String name, String desc) {}

    final Map<String, String> classes = new TreeMap<>();
    final Map<Member, String> members = new LinkedHashMap<>();

    boolean isEmpty() { return this.classes.isEmpty() && this.members.isEmpty(); }

    static Mapping parse(String text) {
        Mapping map = new Mapping();
        for (String line : text.split("\n")) {
            String[] p = line.split("\t", -1);
            for (int i = 1; i < p.length; i++) p[i] = Asm.unescape(p[i]);
            if (p[0].equals("c") && p.length == 3) map.classes.put(p[1], p[2]);
            else if (p.length == 5) map.members.put(new Member(p[0].equals("m"), p[1], p[2], p[3]), p[4]);
        }
        return map;
    }

    @Override public String toString() {
        StringBuilder out = new StringBuilder();
        this.classes.forEach((a, b) -> out.append("c\t").append(Asm.escape(a)).append('\t').append(Asm.escape(b)).append('\n'));
        this.members.forEach((m, name) -> out.append(m.method ? "m\t" : "f\t").append(Asm.escape(m.owner)).append('\t').append(Asm.escape(m.name)).append('\t').append(Asm.desc(m.desc)).append('\t').append(Asm.escape(name)).append('\n'));
        return out.toString();
    }

    String name(String type) { return this.classes.getOrDefault(type, type); }
    String desc(String desc) { return desc(desc, this::name); }

    static String desc(String desc, UnaryOperator<String> names) {
        if (desc.indexOf('L') < 0) return desc;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < desc.length(); i++) {
            char c = desc.charAt(i);
            out.append(c);
            if (c != 'L') continue;
            int end = desc.indexOf(';', i);
            if (end < 0) return desc;
            out.append(names.apply(desc.substring(i + 1, end))).append(';');
            i = end;
        }
        return out.toString();
    }

    Mapping reversed() {
        Mapping back = new Mapping();
        this.classes.forEach((a, b) -> back.classes.put(b, a));
        this.members.forEach((m, name) -> back.members.put(new Member(m.method, name(m.owner), name, desc(m.desc)), m.name));
        return back;
    }

                                                                                         
    Mapping then(Mapping next) {
        Mapping back = reversed();
        Mapping out = new Mapping();
        this.classes.forEach((a, b) -> out.classes.put(a, next.name(b)));
        next.classes.forEach((a, b) -> out.classes.put(back.name(a), b));
        out.classes.entrySet().removeIf(e -> e.getKey().equals(e.getValue()));
        out.members.putAll(this.members);
        next.members.forEach((m, name) -> {
            String old = back.members.getOrDefault(m, m.name);
            Member key = new Member(m.method, back.name(m.owner), old, back.desc(m.desc));
            if (old.equals(name)) out.members.remove(key);
            else out.members.put(key, name);
        });
        return out;
    }

                                          

    static final List<String> FORMATS = List.of("Tiny v2", "Tiny v1", "SRG", "TSRG", "ProGuard", "Enigma");

    private record Group(String owner, List<Map.Entry<Member, String>> fields, List<Map.Entry<Member, String>> methods) {}

    private Collection<Group> grouped() {
        Map<String, Group> all = new TreeMap<>();
        for (String name : this.classes.keySet()) all.put(name, new Group(name, new ArrayList<>(), new ArrayList<>()));
        for (Map.Entry<Member, String> e : this.members.entrySet()) {
            Group g = all.computeIfAbsent(e.getKey().owner, k -> new Group(k, new ArrayList<>(), new ArrayList<>()));
            (e.getKey().method ? g.methods : g.fields).add(e);
        }
        return all.values();
    }

    String export(String format) {
        StringBuilder out = new StringBuilder();
        if (format.equals("Tiny v2")) out.append("tiny\t2\t0\toriginal\tnamed\n");
        if (format.equals("Tiny v1")) out.append("v1\toriginal\tnamed\n");
        for (Group g : grouped()) {
            String a = g.owner;
            String b = name(a);
            switch (format) {
                case "Tiny v2" -> {
                    out.append("c\t").append(a).append('\t').append(b).append('\n');
                    g.fields.forEach(e -> out.append("\tf\t").append(e.getKey().desc).append('\t').append(e.getKey().name).append('\t').append(e.getValue()).append('\n'));
                    g.methods.forEach(e -> out.append("\tm\t").append(e.getKey().desc).append('\t').append(e.getKey().name).append('\t').append(e.getValue()).append('\n'));
                }
                case "Tiny v1" -> {
                    out.append("CLASS\t").append(a).append('\t').append(b).append('\n');
                    g.fields.forEach(e -> out.append("FIELD\t").append(a).append('\t').append(e.getKey().desc).append('\t').append(e.getKey().name).append('\t').append(e.getValue()).append('\n'));
                    g.methods.forEach(e -> out.append("METHOD\t").append(a).append('\t').append(e.getKey().desc).append('\t').append(e.getKey().name).append('\t').append(e.getValue()).append('\n'));
                }
                case "SRG" -> {
                    out.append("CL: ").append(a).append(' ').append(b).append('\n');
                    g.fields.forEach(e -> out.append("FD: ").append(a).append('/').append(e.getKey().name).append(' ').append(b).append('/').append(e.getValue()).append('\n'));
                    g.methods.forEach(e -> out.append("MD: ").append(a).append('/').append(e.getKey().name).append(' ').append(e.getKey().desc).append(' ').append(b).append('/').append(e.getValue()).append(' ').append(desc(e.getKey().desc)).append('\n'));
                }
                case "TSRG" -> {
                    out.append(a).append(' ').append(b).append('\n');
                    g.fields.forEach(e -> out.append('\t').append(e.getKey().name).append(' ').append(e.getValue()).append('\n'));
                    g.methods.forEach(e -> out.append('\t').append(e.getKey().name).append(' ').append(e.getKey().desc).append(' ').append(e.getValue()).append('\n'));
                }
                case "ProGuard" -> {
                    out.append(a.replace('/', '.')).append(" -> ").append(b.replace('/', '.')).append(":\n");
                    g.fields.forEach(e -> out.append("    ").append(Type.getType(e.getKey().desc).getClassName()).append(' ').append(e.getKey().name).append(" -> ").append(e.getValue()).append('\n'));
                    g.methods.forEach(e -> {
                        Type type = Type.getMethodType(e.getKey().desc);
                        List<String> args = new ArrayList<>();
                        for (Type t : type.getArgumentTypes()) args.add(t.getClassName());
                        out.append("    ").append(type.getReturnType().getClassName()).append(' ').append(e.getKey().name).append('(').append(String.join(",", args)).append(") -> ").append(e.getValue()).append('\n');
                    });
                }
                case "Enigma" -> {
                    out.append("CLASS ").append(a).append(b.equals(a) ? "" : " " + b).append('\n');
                    g.fields.forEach(e -> out.append("\tFIELD ").append(e.getKey().name).append(' ').append(e.getValue()).append(' ').append(e.getKey().desc).append('\n'));
                    g.methods.forEach(e -> out.append("\tMETHOD ").append(e.getKey().name).append(' ').append(e.getValue()).append(' ').append(e.getKey().desc).append('\n'));
                }
                default -> throw new IllegalArgumentException("Unknown mapping format " + format);
            }
        }
        return out.toString();
    }

                                                                                                                   
    static Mapping read(String text) {
        text = text.replace("\r\n", "\n").replace("\uFEFF", "");
        String first = text.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).findFirst().orElse("");
        Mapping map = new Mapping();
        if (first.startsWith("tiny\t2")) tiny2(map, text);
        else if (first.startsWith("v1\t")) tiny1(map, text);
        else if (first.matches("(PK|CL|FD|MD): .*")) srg(map, text);
        else if (first.startsWith("CLASS ")) enigma(map, text);
        else if (first.matches(".* -> .*:")) proguard(map, text);
        else if (first.startsWith("tsrg2") || first.matches("\\S+ \\S+( \\S+)*")) tsrg(map, text);
        else throw new IllegalArgumentException("This isn't a mapping file in a known format.");
        if (map.isEmpty()) throw new IllegalArgumentException("This file has no names in it.");
        map.classes.entrySet().removeIf(e -> e.getKey().equals(e.getValue()) || e.getValue().isEmpty());
        map.members.entrySet().removeIf(e -> e.getKey().name.equals(e.getValue()) || e.getValue().isEmpty());
        return map;
    }

    private static void tiny2(Mapping map, String text) {
        String owner = "";
        for (String line : text.split("\n")) {
            String[] p = line.split("\t");
            if (line.startsWith("c\t") && p.length > 2) map.classes.put(owner = p[1], p[p.length - 1]);
            else if (p.length > 4 && p[0].isEmpty() && (p[1].equals("f") || p[1].equals("m"))) map.members.put(new Member(p[1].equals("m"), owner, p[3], p[2]), p[p.length - 1]);
        }
    }

    private static void tiny1(Mapping map, String text) {
        for (String line : text.split("\n")) {
            String[] p = line.split("\t");
            if (p[0].equals("CLASS") && p.length > 2) map.classes.put(p[1], p[p.length - 1]);
            else if (p.length > 4 && (p[0].equals("FIELD") || p[0].equals("METHOD"))) map.members.put(new Member(p[0].equals("METHOD"), p[1], p[3], p[2]), p[p.length - 1]);
        }
    }

    private static void srg(Mapping map, String text) {
        for (String line : text.split("\n")) {
            String[] p = line.strip().split(" ");
            if (p[0].equals("CL:") && p.length > 2) map.classes.put(p[1], p[2]);
                                                        
            else if (p[0].equals("FD:") && p.length > 2) map.members.put(member(false, p[1], p.length > 4 ? p[2] : ""), last(p[p.length > 4 ? 3 : 2]));
            else if (p[0].equals("MD:") && p.length > 4) map.members.put(member(true, p[1], p[2]), last(p[3]));
        }
    }

    private static Member member(boolean method, String path, String desc) {
        int cut = path.lastIndexOf('/');
        return new Member(method, path.substring(0, Math.max(0, cut)), path.substring(cut + 1), desc);
    }

    private static String last(String path) { return path.substring(path.lastIndexOf('/') + 1); }

    private static void tsrg(Mapping map, String text) {
        String owner = "";
        for (String line : text.split("\n")) {
            if (line.startsWith("tsrg2") || line.startsWith("\t\t") || line.isBlank()) continue;
            String[] p = line.strip().split(" ");
            if (!line.startsWith("\t")) {
                if (p.length > 1 && !p[0].endsWith("/")) map.classes.put(owner = p[0], p[p.length - 1]);
            } else if (p.length > 2 && p[1].startsWith("(")) map.members.put(new Member(true, owner, p[0], p[1]), p[p.length - 1]);
            else if (p.length > 1) map.members.put(new Member(false, owner, p[0], p.length > 2 && p[1].matches("\\[*([BCDFIJSZ]|L.*;)") ? p[1] : ""), p[p.length - 1]);
        }
    }

    private static void enigma(Mapping map, String text) {
        List<String[]> open = new ArrayList<>();
        for (String line : text.split("\n")) {
            String clean = line.strip();
            if (clean.isEmpty() || clean.startsWith("#")) continue;
            int depth = 0;
            while (depth < line.length() && line.charAt(depth) == '\t') depth++;
            String[] p = clean.split(" ");
            while (open.size() > depth) open.remove(open.size() - 1);
            String[] parent = open.isEmpty() ? null : open.get(open.size() - 1);
            if (p[0].equals("CLASS")) {
                String old = parent == null || p[1].contains("/") ? p[1] : parent[0] + "$" + p[1];
                String name = p.length > 2 && !p[2].startsWith("ACC:") ? p[2] : p[1];
                String full = parent == null || name.contains("/") ? name : parent[1] + "$" + name;
                map.classes.put(old, full);
                open.add(new String[] {old, full});
            } else if (parent != null && p.length > 3 && (p[0].equals("FIELD") || p[0].equals("METHOD"))) {
                map.members.put(new Member(p[0].equals("METHOD"), parent[0], p[1], p[p.length - 1]), p[2]);
            }
        }
    }

    private static void proguard(Mapping map, String text) {
        String owner = "";
        for (String line : text.split("\n")) {
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            int arrow = line.indexOf(" -> ");
            if (arrow < 0) continue;
            String left = line.substring(0, arrow).strip();
            String right = line.substring(arrow + 4).strip();
            if (!Character.isWhitespace(line.charAt(0))) {
                map.classes.put(owner = left.replace('.', '/'), right.replaceAll(":$", "").replace('.', '/'));
                continue;
            }
            left = left.replaceFirst("^(\\d+:)+", "").replaceFirst("(:\\d+)+$", "");
            int space = left.indexOf(' ');
            if (space < 0) continue;
            String type = descriptor(left.substring(0, space));
            String name = left.substring(space + 1);
            int bracket = name.indexOf('(');
                                                                                                              
            if ((bracket < 0 ? name : name.substring(0, bracket)).contains(".")) continue;
            if (bracket < 0) map.members.put(new Member(false, owner, name, type), right);
            else {
                StringBuilder desc = new StringBuilder("(");
                for (String arg : name.substring(bracket + 1, name.lastIndexOf(')')).split(",")) if (!arg.isBlank()) desc.append(descriptor(arg.strip()));
                map.members.putIfAbsent(new Member(true, owner, name.substring(0, bracket), desc.append(')').append(type).toString()), right);
            }
        }
    }

    private static final Map<String, String> PRIMITIVES = new HashMap<>(Map.of("void", "V", "int", "I", "long", "J", "boolean", "Z", "byte", "B", "char", "C", "short", "S", "float", "F", "double", "D"));

    private static String descriptor(String type) {
        String arrays = "";
        while (type.endsWith("[]")) {
            arrays += "[";
            type = type.substring(0, type.length() - 2);
        }
        String simple = PRIMITIVES.get(type);
        return arrays + (simple != null ? simple : "L" + type.replace('.', '/') + ";");
    }
}
