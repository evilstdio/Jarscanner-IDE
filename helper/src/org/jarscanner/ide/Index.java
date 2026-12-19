package org.jarscanner.ide;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

                                                                                                                     
final class Index {
    record Member(int access, String name, String desc) {}

    static final class Type {
        String name;
                                                                  
        String path;
        int access;
        String parent;
        List<String> interfaces = List.of();
        final Map<String, Member> methods = new LinkedHashMap<>();
        final Map<String, Member> fields = new LinkedHashMap<>();
        private List<Type> ancestors;
                                                                            
        String missing;

        boolean own() { return this.path != null; }
    }

    final ClassStore store;
    final Map<String, Type> own = new LinkedHashMap<>();
    private final Map<String, Type> other = new HashMap<>();
    private Map<String, String> groups;
    private Map<String, Set<String>> members;
    private final Map<String, List<Type>> children = new HashMap<>();

    Index(ClassStore store) {
        this.store = store;
                                                                          
        for (boolean nested : new boolean[] {false, true}) {
            store.files.forEach((path, data) -> {
                if (path.contains("!/") != nested) return;
                Type type = read(data);
                if (type == null) return;
                type.path = path;
                if (this.own.putIfAbsent(type.name, type) != null) return;
                if (type.parent != null) this.children.computeIfAbsent(type.parent, k -> new ArrayList<>()).add(type);
                for (String name : type.interfaces) this.children.computeIfAbsent(name, k -> new ArrayList<>()).add(type);
            });
        }
    }

    private static Type read(byte[] data) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(data).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            Type type = new Type();
            type.name = node.name;
            type.access = node.access;
            type.parent = node.superName;
            type.interfaces = node.interfaces;
            for (FieldNode f : node.fields) type.fields.putIfAbsent(f.name + " " + f.desc, new Member(f.access, f.name, f.desc));
            for (MethodNode m : node.methods) type.methods.putIfAbsent(m.name + m.desc, new Member(m.access, m.name, m.desc));
            return type;
        } catch (RuntimeException damaged) {
            return null;
        }
    }

    Type get(String name) {
        if (name == null) return null;
        Type type = this.own.get(name);
        if (type != null) return type;
        if (this.other.containsKey(name)) return this.other.get(name);
        byte[] data = this.store.libraries.get(name);
        if (data == null) data = ClassStore.platform(name);
        type = data == null ? null : read(data);
        this.other.put(name, type);
        return type;
    }

    List<Type> children(String name) {
        return this.children.getOrDefault(name, List.of());
    }

                                                                    
    List<Type> ancestors(Type type) {
        if (type.ancestors != null) return type.ancestors;
        Map<String, Type> seen = new LinkedHashMap<>();
        ArrayDeque<String> todo = new ArrayDeque<>();
        if (type.parent != null) todo.add(type.parent);
        todo.addAll(type.interfaces);
        while (!todo.isEmpty()) {
            String name = todo.poll();
            if (name.equals(type.name) || seen.containsKey(name)) continue;
            Type next = get(name);
            if (next == null) {
                type.missing = name;
                continue;
            }
            seen.put(name, next);
            if (next.parent != null) todo.add(next.parent);
            todo.addAll(next.interfaces);
        }
        return type.ancestors = List.copyOf(seen.values());
    }

    boolean extendsType(String name, String parent) {
        if (name.equals(parent) || parent.equals("java/lang/Object")) return true;
        Type type = get(name);
        if (type == null) return false;
        for (Type a : ancestors(type)) if (a.name.equals(parent)) return true;
        return false;
    }

                                                                                       
    Type methodOwner(String owner, String name, String desc) {
        Type type = get(owner);
        if (type == null) return null;
        String key = name + desc;
        for (Type at = type; at != null; at = get(at.parent)) if (at.methods.containsKey(key)) return at;
        for (Type at : ancestors(type)) if (at.methods.containsKey(key)) return at;
        return null;
    }

                                                                          
    Type fieldOwner(String owner, String name, String desc) {
        Type type = get(owner);
        if (type == null) return null;
        if (field(type, name, desc) != null) return type;
        for (Type at : ancestors(type)) if (field(at, name, desc) != null) return at;
        return null;
    }

    static Member field(Type type, String name, String desc) {
        if (!desc.isEmpty()) return type.fields.get(name + " " + desc);
        for (Member m : type.fields.values()) if (m.name.equals(name)) return m;
        return null;
    }

    static String key(String owner, String name, String desc) {
        return owner + " " + name + desc;
    }

                                                        

    private String root(String key) {
        String at = key;
        for (String up; (up = this.groups.get(at)) != null && !up.equals(at); ) at = up;
                                             
        while (!key.equals(at)) {
            String up = this.groups.put(key, at);
            if (up == null) break;
            key = up;
        }
        return at;
    }

    private void join(String a, String b) {
        a = root(a);
        b = root(b);
        if (!a.equals(b)) this.groups.put(a, b);
    }

    private void link() {
        if (this.groups != null) return;
        this.groups = new HashMap<>();
        int skip = Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC;
        for (Type type : this.own.values()) {
            Map<String, String> seen = new HashMap<>();
            List<Type> line = new ArrayList<>(ancestors(type));
            line.add(0, type);
            for (Type at : line) {
                for (Member m : at.methods.values()) {
                    if ((m.access & skip) != 0 || m.name.startsWith("<")) continue;
                    String key = key(at.name, m.name, m.desc);
                    String first = seen.putIfAbsent(m.name + m.desc, key);
                    if (first != null) join(key, first);
                }
            }
            if (type.methods.values().stream().anyMatch(m -> (m.access & Opcodes.ACC_BRIDGE) != 0)) bridges(type);
        }
        this.members = new HashMap<>();
        for (String key : new ArrayList<>(this.groups.keySet())) {
            this.members.computeIfAbsent(root(key), k -> new LinkedHashSet<>(List.of(k))).add(key);
        }
    }

                                                                                                       
    private void bridges(Type type) {
        ClassNode node = new ClassNode();
        try {
            new ClassReader(this.store.files.get(type.path)).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException damaged) {
            return;
        }
        for (MethodNode m : node.methods) {
            if ((m.access & Opcodes.ACC_BRIDGE) == 0) continue;
            for (AbstractInsnNode insn : m.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(type.name) && call.name.equals(m.name) && !call.desc.equals(m.desc)) {
                    join(key(type.name, m.name, m.desc), key(type.name, call.name, call.desc));
                }
            }
        }
    }

                                                                                                                 
    String group(String owner, String name, String desc) {
        Type type = methodOwner(owner, name, desc);
        if (type == null) return null;
        link();
        return root(key(type.name, name, desc));
    }

                                                              
    Set<String> groupMembers(String group) {
        link();
        return this.members.getOrDefault(group, new HashSet<>(Set.of(group)));
    }

                                                                                          
    String outside(String group) {
        for (String key : groupMembers(group)) {
            String owner = key.substring(0, key.indexOf(' '));
            if (!this.own.containsKey(owner)) return owner;
        }
        return null;
    }

    static boolean isIdentifier(String name) {
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.codePointAt(0))) return false;
        if (!name.codePoints().allMatch(c -> Character.isJavaIdentifierPart(c) && !Character.isIdentifierIgnorable(c))) return false;
        return !javax.lang.model.SourceVersion.isKeyword(name);
    }
}
