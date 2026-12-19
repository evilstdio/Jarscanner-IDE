package org.jarscanner.ide;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

                                                                                                                      
final class Names {
                                                                                                           
    static final class Rules {
        boolean classes = true, packages = true, methods = true, fields = true;
        boolean all, illegal = true, space, foreign, keywords;
        int shorter, longer;
        Pattern only, never;

                                    
        static Rules parse(String text) {
            Rules r = new Rules();
            r.illegal = false;
            for (String line : text.split("\n")) {
                int cut = line.indexOf('=');
                if (cut < 0) continue;
                String value = line.substring(cut + 1).strip();
                boolean on = value.equals("true");
                switch (line.substring(0, cut).strip()) {
                    case "classes" -> r.classes = on;
                    case "packages" -> r.packages = on;
                    case "methods" -> r.methods = on;
                    case "fields" -> r.fields = on;
                    case "all" -> r.all = on;
                    case "illegal" -> r.illegal = on;
                    case "space" -> r.space = on;
                    case "foreign" -> r.foreign = on;
                    case "keywords" -> r.keywords = on;
                    case "shorter" -> r.shorter = number(value);
                    case "longer" -> r.longer = number(value);
                    case "only" -> r.only = pattern(value);
                    case "never" -> r.never = pattern(value);
                    default -> {}
                }
            }
            return r;
        }

        private static int number(String value) { return value.matches("\\d{1,6}") ? Integer.parseInt(value) : 0; }

        private static Pattern pattern(String value) {
            try {
                return value.isEmpty() ? null : Pattern.compile(value);
            } catch (PatternSyntaxException wrong) {
                throw new IllegalArgumentException("This pattern isn't valid: " + wrong.getDescription() + ".");
            }
        }

                                                                                             
        boolean fits(String name, String path) {
            if (this.never != null && this.never.matcher(path).find()) return false;
            return this.all || (this.illegal && !Index.isIdentifier(name)) || (this.keywords && javax.lang.model.SourceVersion.isKeyword(name))
                || (this.space && name.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isIdentifierIgnorable(c)))
                || (this.foreign && name.chars().anyMatch(c -> c > 126 || c < 33)) || name.length() < this.shorter || (this.longer > 0 && name.length() > this.longer)
                || (this.only != null && this.only.matcher(path).find());
        }
    }

    private static final Set<String> KEEP = Set.of("main", "premain", "agentmain", "values", "valueOf", "readObject", "writeObject", "readResolve", "writeReplace", "readObjectNoData", "serialVersionUID", "$VALUES", "ENUM$VALUES");

    private final Index index;
    private final Rules rules;
    private final Set<String> taken = new HashSet<>();
    private final Map<String, Integer> counts = new HashMap<>();
    private final Mapping out = new Mapping();

    private Names(Index index, Rules rules) {
        this.index = index;
        this.rules = rules;
    }

    static Mapping generate(Index index, Rules rules) { return new Names(index, rules).run(); }

    private String fresh(String word) {
        while (true) {
            String name = word + this.counts.merge(word, 1, Integer::sum);
            if (this.taken.add(name.toLowerCase(Locale.ROOT))) return name;
        }
    }

    private Mapping run() {
        for (Index.Type type : this.index.own.values()) {
                                                                             
            for (String part : type.name.split("[/$]")) this.taken.add(part.toLowerCase(Locale.ROOT));
            type.methods.values().forEach(m -> this.taken.add(m.name().toLowerCase(Locale.ROOT)));
            type.fields.values().forEach(m -> this.taken.add(m.name().toLowerCase(Locale.ROOT)));
        }
        Map<String, String> folders = new HashMap<>();
        Set<String> groups = new HashSet<>();
        for (String name : new TreeSet<>(this.index.own.keySet())) {
            Index.Type type = this.index.own.get(name);
            if ((type.access & Opcodes.ACC_MODULE) != 0 || name.endsWith("package-info")) continue;
            type(type, folders);
            if (this.rules.fields) {
                for (Index.Member f : type.fields.values()) {
                    if (KEEP.contains(f.name()) || !this.rules.fits(f.name(), name + "." + f.name())) continue;
                    boolean constant = (f.access() & (Opcodes.ACC_STATIC | Opcodes.ACC_FINAL)) == (Opcodes.ACC_STATIC | Opcodes.ACC_FINAL);
                    this.out.members.put(new Mapping.Member(false, name, f.name(), f.desc()), constant ? fresh(word(f.desc()).toUpperCase(Locale.ROOT) + "_") : fresh(word(f.desc()) + "Field"));
                }
            }
            if (!this.rules.methods) continue;
            for (Index.Member m : type.methods.values()) {
                                                                         
                if (m.name().startsWith("<") || KEEP.contains(m.name()) || (m.access() & Opcodes.ACC_NATIVE) != 0 || !this.rules.fits(m.name(), name + "." + m.name())) continue;
                String group = this.index.group(name, m.name(), m.desc());
                if (this.index.outside(group) != null || !groups.add(group)) continue;
                String back = m.desc().substring(m.desc().indexOf(')') + 1);
                this.out.members.put(new Mapping.Member(true, name, m.name(), m.desc()), fresh(back.equals("V") ? "method" : back.equals("Z") ? "is" : "get" + upper(word(back))));
            }
        }
        return this.out;
    }

    private void type(Index.Type type, Map<String, String> folders) {
        int slash = type.name.lastIndexOf('/');
        String folder = slash < 0 ? "" : type.name.substring(0, slash);
        String base = type.name.substring(slash + 1);
        String newFolder = this.rules.packages ? folder(folder, folders) : folder;
        int dollar = base.lastIndexOf('$');
        String outer = dollar > 0 ? type.name.substring(0, slash + 1 + dollar) : null;
        boolean inner = outer != null && this.index.own.containsKey(outer);
        String last = inner ? base.substring(dollar + 1) : base;
                                                                              
        String name = this.rules.classes && !(inner && last.matches("\\d+\\w*")) && this.rules.fits(last, type.name) ? fresh(word(type)) : last;
        String full = inner ? this.out.name(outer) + "$" + name : (newFolder.isEmpty() ? "" : newFolder + "/") + name;
        if (!full.equals(type.name)) this.out.classes.put(type.name, full);
    }

    private String folder(String folder, Map<String, String> folders) {
        if (folder.isEmpty()) return folder;
        String known = folders.get(folder);
        if (known != null) return known;
        int slash = folder.lastIndexOf('/');
        String last = folder.substring(slash + 1);
        String name = this.rules.fits(last, folder) ? fresh("pkg") : last;
        String result = slash < 0 ? name : folder(folder.substring(0, slash), folders) + "/" + name;
        folders.put(folder, result);
        return result;
    }

    private String word(Index.Type type) {
        if ((type.access & Opcodes.ACC_ANNOTATION) != 0) return "Annotation";
        if ((type.access & Opcodes.ACC_INTERFACE) != 0) return "Interface";
        if ((type.access & Opcodes.ACC_ENUM) != 0) return "Enum";
        for (Index.Type parent : this.index.ancestors(type)) {
            if (parent.own() || parent.name.equals("java/lang/Object")) continue;
            String name = parent.name.substring(Math.max(parent.name.lastIndexOf('/'), parent.name.lastIndexOf('$')) + 1);
            if (Set.of("Exception", "Thread", "Runnable", "ClassLoader", "Record", "Comparator", "Map", "List", "InputStream", "OutputStream", "RuntimeException", "Error").contains(name)) return name.equals("RuntimeException") ? "Exception" : name;
        }
        return "Class";
    }

    private static String word(String desc) {
        Type type = Type.getType(desc);
        String name = type.getSort() == Type.ARRAY ? word(type.getElementType().getDescriptor()) + "Array" : type.getClassName().replaceAll(".*[.$]", "");
        return name.length() > 30 || !name.matches("[A-Za-z][A-Za-z0-9]*") || (type.getSort() == Type.OBJECT && name.length() < 3) ? "object" : Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private static String upper(String word) { return Character.toUpperCase(word.charAt(0)) + word.substring(1); }

                                            

                                                                                    
    static Mapping fromEnums(Index index, Set<String> only) {
        Mapping out = new Mapping();
        for (Index.Type type : index.own.values()) {
            if ((type.access & Opcodes.ACC_ENUM) == 0 || !only.contains(type.path)) continue;
            ClassNode node = Code.read(index.store.files.get(type.path), ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
            if (node == null) continue;
            Set<String> used = new HashSet<>();
            type.fields.values().forEach(f -> used.add(f.name()));
            for (MethodNode m : node.methods) {
                if (!m.name.equals("<clinit>")) continue;
                String first = null;
                boolean fresh = false;
                for (AbstractInsnNode insn : m.instructions) {
                    if (insn.getOpcode() == Opcodes.NEW) {
                        fresh = true;
                        first = null;
                    } else if (fresh && first == null && insn instanceof LdcInsnNode l && l.cst instanceof String s) {
                        first = s;
                    } else if (insn instanceof FieldInsnNode f && f.getOpcode() == Opcodes.PUTSTATIC && f.owner.equals(node.name)) {
                        Index.Member field = type.fields.get(f.name + " " + f.desc);
                        if (first != null && field != null && (field.access() & Opcodes.ACC_ENUM) != 0 && !first.equals(f.name) && Index.isIdentifier(first) && used.add(first)) {
                            out.members.put(new Mapping.Member(false, node.name, f.name, f.desc), first);
                        }
                        fresh = false;
                        first = null;
                    }
                }
            }
        }
        return out;
    }

                                                                                     
    static Mapping fromSources(Index index, Set<String> only) {
        Map<String, String> wanted = new HashMap<>();
        Map<String, Integer> claims = new HashMap<>();
        for (Index.Type type : index.own.values()) {
            if (Code.shown(index.store, type.path) != type.path) continue;
            String[] source = {null};
            try {
                new ClassReader(index.store.files.get(type.path)).accept(new org.objectweb.asm.ClassVisitor(Opcodes.ASM9) {
                    @Override public void visitSource(String file, String debug) { source[0] = file; }
                }, ClassReader.SKIP_CODE);
            } catch (RuntimeException damaged) {
                continue;
            }
            if (source[0] == null || !source[0].matches(".+\\.(java|kt|scala|groovy)")) continue;
            String name = source[0].substring(0, source[0].lastIndexOf('.'));
            if (!Index.isIdentifier(name)) continue;
            String target = type.name.substring(0, type.name.lastIndexOf('/') + 1) + name;
            claims.merge(target, 1, Integer::sum);
            if (!target.equals(type.name) && only.contains(type.path)) wanted.put(type.name, target);
        }
        Mapping out = new Mapping();
        wanted.forEach((from, to) -> {
            if (claims.get(to) == 1 && !index.own.containsKey(to)) out.classes.put(from, to);
        });
        return out;
    }

    static Mapping fromKotlin(Index index, Set<String> only) {
        Mapping out = new Mapping();
        Set<String> used = new HashSet<>(index.own.keySet());
        Map<Index.Type, Kotlin> all = new HashMap<>();
        for (Index.Type type : index.own.values()) {
            if (!only.contains(type.path)) continue;
            ClassNode node = Code.read(index.store.files.get(type.path), ClassReader.SKIP_CODE);
            Kotlin data = node == null ? null : Kotlin.read(node);
            if (data == null) continue;
            all.put(type, data);
            if (data.name != null && !data.name.equals(type.name) && validName(data.name) && used.add(data.name)) out.classes.put(type.name, data.name);
        }
        all.forEach((type, data) -> {
            Set<String> names = new HashSet<>();
            type.methods.values().forEach(m -> names.add(m.name()));
            type.fields.values().forEach(m -> names.add(m.name()));
                                                                                              
            Set<String> noted = new HashSet<>();
            Map<String, Integer> rivals = new HashMap<>();
            for (Kotlin.Member k : data.members) {
                noted.add(k.method() + k.jvmName());
                if (!names.contains(k.name()) || !k.name().equals(k.jvmName())) rivals.merge(look(k), 1, Integer::sum);
            }
            for (Kotlin.Member k : data.members) {
                Map<String, Index.Member> members = k.method() ? type.methods : type.fields;
                Index.Member found = k.desc() == null ? null : members.get(k.method() ? k.jvmName() + k.desc() : k.jvmName() + " " + k.desc());
                if (found == null && !names.contains(k.name()) && rivals.get(look(k)) == 1) {
                                                                                                 
                    List<Index.Member> same = members.values().stream().filter(m -> !m.name().startsWith("<") && (m.access() & Opcodes.ACC_SYNTHETIC) == 0 && !noted.contains(k.method() + m.name()) && like(out, k, m)).limit(2).toList();
                    if (same.size() == 1) found = same.get(0);
                }
                if (found == null || found.name().startsWith("<") || found.name().equals(k.name()) || !Index.isIdentifier(k.name()) || (found.name().startsWith(k.name()) && found.name().matches(".*[-$].*"))) continue;
                out.members.put(new Mapping.Member(k.method(), type.name, found.name(), found.desc()), k.name());
            }
        });
        return out;
    }

    private static String look(Kotlin.Member k) { return k.method() + " " + (k.desc() == null ? k.params() : k.desc()); }

    private static boolean like(Mapping names, Kotlin.Member k, Index.Member m) {
        if (k.desc() != null) return names.desc(m.desc()).equals(k.desc());
        return k.method() && Type.getArgumentTypes(m.desc()).length == k.params();
    }

    private static boolean validName(String name) {
        for (String part : name.split("[/$]")) if (part.isEmpty() || !(part.matches("\\d+") || Index.isIdentifier(part))) return false;
        return true;
    }
}
