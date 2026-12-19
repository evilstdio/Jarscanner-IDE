package org.jarscanner.ide;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.Remapper;

                                                                                                 
final class Renamer {
    private final Index index;
    private final Mapping wanted;
    private final Map<String, String> fields = new HashMap<>();
    private final Map<String, String> groups = new HashMap<>();
    private final Mapping done = new Mapping();
    int unknown;
    int fixed;

    private Renamer(Index index, Mapping wanted) {
        this.index = index;
        this.wanted = wanted;
    }

    static Changes apply(Index index, Mapping wanted) {
        return new Renamer(index, wanted).run();
    }

    private Changes run() {
        this.wanted.classes.forEach((a, b) -> {
            if (this.index.own.containsKey(a)) this.done.classes.put(a, b);
            else this.unknown++;
        });
                                                                                            
        for (String name : this.index.own.keySet()) {
            if (this.done.classes.containsKey(name)) continue;
            for (int cut = name.lastIndexOf('$'); cut > name.lastIndexOf('/') + 1; cut = name.lastIndexOf('$', cut - 1)) {
                String outer = this.done.classes.get(name.substring(0, cut));
                if (outer == null) continue;
                this.done.classes.put(name, outer + name.substring(cut));
                break;
            }
        }
        this.wanted.members.forEach((m, name) -> {
            if (m.method()) method(m, name);
            else field(m, name);
        });

        Changes changes = new Changes();
        int[] damaged = {0};
        int[] updated = {0};
        Set<String> taken = new HashSet<>(this.index.store.files.keySet());
        for (Index.Type type : this.index.own.values()) if (this.done.classes.containsKey(type.name)) taken.remove(type.path);
        this.index.store.files.forEach((path, data) -> {
            boolean[] hit = {false};
            byte[] out;
            String name;
            try {
                ClassWriter writer = new ClassWriter(0);
                ClassReader reader = new ClassReader(data);
                name = reader.getClassName();
                reader.accept(new Uses(writer, new Names(hit)), 0);
                out = writer.toByteArray();
            } catch (RuntimeException error) {
                damaged[0]++;
                return;
            }
            if (!hit[0]) return;
            updated[0]++;
            String to = this.done.classes.get(name);
            String target = to == null ? path : moved(path, name, to);
            if (!target.equals(path)) {
                if (!taken.add(target)) throw new IllegalArgumentException(Main.dotted(to) + " already exists.");
                changes.files.putIfAbsent(path, null);
            }
            changes.files.put(target, out);
        });
        changes.names = this.done;
        changes.note = Changes.count(updated[0], "class") + " updated";
        if (damaged[0] > 0) changes.note += ", " + damaged[0] + " damaged and left alone";
        if (this.fixed > 0) changes.note += ", " + Changes.count(this.fixed, "name") + " kept because code outside the JAR needs them";
        if (this.unknown > 0) changes.note += ", " + Changes.count(this.unknown, "name") + " not found in this JAR";
        return changes;
    }

    static String moved(String path, String from, String to) {
        String base = path.substring(0, path.length() - (path.endsWith(".class") ? 6 : 0));
        if (base.endsWith(from)) return base.substring(0, base.length() - from.length()) + to + ".class";
        return path.substring(0, path.lastIndexOf('/') + 1) + to.substring(to.lastIndexOf('/') + 1) + ".class";
    }

    private void method(Mapping.Member m, String name) {
        Index.Type type = this.index.methodOwner(m.owner(), m.name(), m.desc());
        if (type == null) {
            this.unknown++;
            return;
        }
        String group = this.index.group(type.name, m.name(), m.desc());
        if (this.index.outside(group) != null) {
            this.fixed++;
            return;
        }
        this.groups.put(group, name);
        for (String key : this.index.groupMembers(group)) {
            int space = key.indexOf(' ');
            int bracket = key.indexOf('(', space);
            this.done.members.put(new Mapping.Member(true, key.substring(0, space), key.substring(space + 1, bracket), key.substring(bracket)), name);
        }
    }

    private void field(Mapping.Member m, String name) {
        Index.Type type = this.index.fieldOwner(m.owner(), m.name(), m.desc());
        Index.Member field = type == null || !type.own() ? null : Index.field(type, m.name(), m.desc());
        if (field == null) {
            this.unknown++;
            return;
        }
        this.fields.put(Index.key(type.name, field.name(), field.desc()), name);
        this.done.members.put(new Mapping.Member(false, type.name, field.name(), field.desc()), name);
                                                                             
        if ("java/lang/Record".equals(type.parent) && (field.access() & Opcodes.ACC_STATIC) == 0 && type.methods.containsKey(field.name() + "()" + field.desc())) {
            method(new Mapping.Member(true, type.name, field.name(), "()" + field.desc()), name);
        }
    }

    private final class Names extends Remapper {
        private final boolean[] hit;

        Names(boolean[] hit) {
            super(Opcodes.ASM9);
            this.hit = hit;
        }

        private String use(String old, String name) {
            if (name == null || name.equals(old)) return old;
            this.hit[0] = true;
            return name;
        }

        @Override public String map(String name) { return use(name, Renamer.this.done.classes.get(name)); }

        @Override public String mapMethodName(String owner, String name, String desc) {
            if (Renamer.this.groups.isEmpty() || owner.startsWith("[") || name.startsWith("<")) return name;
            String group = Renamer.this.index.group(owner, name, desc);
            return group == null ? name : use(name, Renamer.this.groups.get(group));
        }

        @Override public String mapFieldName(String owner, String name, String desc) {
            if (Renamer.this.fields.isEmpty()) return name;
            Index.Type type = Renamer.this.index.fieldOwner(owner, name, desc);
            return type == null ? name : use(name, Renamer.this.fields.get(Index.key(type.name, name, desc)));
        }

        @Override public String mapRecordComponentName(String owner, String name, String desc) { return mapFieldName(owner, name, desc); }

        @Override public String mapAnnotationAttributeName(String desc, String name) {
            if (Renamer.this.groups.isEmpty()) return name;
            Index.Type type = Renamer.this.index.get(Type.getType(desc).getInternalName());
            if (type == null) return name;
            for (Index.Member m : type.methods.values()) if (m.name().equals(name)) return mapMethodName(type.name, name, m.desc());
            return name;
        }
    }

    private static final class Uses extends ClassRemapper {
        Uses(ClassWriter out, Remapper names) { super(Opcodes.ASM9, out, names); }

        @Override protected MethodVisitor createMethodRemapper(MethodVisitor out) {
            return new MethodRemapper(this.api, out, this.remapper) {
                @Override public void visitInvokeDynamicInsn(String name, String desc, Handle bootstrap, Object... args) {
                                                                              
                    if (bootstrap.getOwner().equals("java/lang/runtime/ObjectMethods") && args.length > 2 && args[0] instanceof Type type && args[1] instanceof String list) {
                        args = args.clone();
                        StringBuilder fields = new StringBuilder();
                        for (int i = 2; i < args.length; i++) {
                            Handle field = (Handle) args[i];
                            fields.append(i > 2 ? ";" : "").append(this.remapper.mapFieldName(field.getOwner(), field.getName(), field.getDesc()));
                        }
                        if (!list.isEmpty()) args[1] = fields.toString();
                    }
                    super.visitInvokeDynamicInsn(name, desc, bootstrap, args);
                }
            };
        }
    }
}
