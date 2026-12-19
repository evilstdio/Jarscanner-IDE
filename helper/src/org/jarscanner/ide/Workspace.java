package org.jarscanner.ide;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

                                                                                                             
public final class Workspace {
    private final TreeMap<String, byte[]> files;
    private final ClassStore store;
    private final Map<String, byte[]> before;
    private Mapping names = new Mapping();
    private final StringBuilder log = new StringBuilder();

    Workspace(Map<String, byte[]> files) {
        this.files = new TreeMap<>(files);
        this.before = new TreeMap<>(files);
        this.store = new ClassStore();
        files.forEach((path, data) -> {
            if (path.endsWith(".class")) this.store.put(path, data);
        });
    }

                                
    public List<String> classes() { return new ArrayList<>(new TreeMap<>(this.store.index().own).keySet()); }

                                                
    public List<String> files() { return new ArrayList<>(this.files.keySet()); }

                                                                                       
    public ClassNode type(String name) {
        Index.Type type = this.store.index().own.get(name.replace('.', '/'));
        return type == null ? null : Code.read(this.store.files.get(type.path), ClassReader.EXPAND_FRAMES);
    }

                                                                                               
    public void update(ClassNode node) {
        Index.Type known = this.store.index().own.get(node.name);
        ClassWriter writer = new Assembler.Writer(this.store.index(), ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);
        write(known != null ? known.path : node.name + ".class", writer.toByteArray());
    }

    public byte[] read(String path) { return this.files.get(path); }

    public String text(String path) {
        byte[] data = this.files.get(path);
        return data == null ? null : new String(data, StandardCharsets.UTF_8);
    }

    public void write(String path, byte[] data) {
        this.files.put(path, data);
        if (path.endsWith(".class")) this.store.put(path, data);
    }

    public void write(String path, String text) { write(path, text.getBytes(StandardCharsets.UTF_8)); }

    public void delete(String path) {
        this.files.remove(path);
        this.store.remove(path);
    }

                                
    public String source(String name) throws Exception { return Decompilers.run(this.store, "Vineflower", path(name)).source(); }

                                                                    
    public String bytecode(String name) throws Exception { return Bytecode.print(this.store, path(name)).text(); }

    public void assemble(String name, String text) throws IOException {
        Assembler.Result result = Assembler.assemble(this.store.index(), path(name), text);
        if (result.problems().contains("error\t")) throw new IllegalArgumentException(result.problems());
        result.classes().forEach((path, data) -> {
            if (data == null) delete(path);
            else write(path, data);
        });
    }

    private String path(String name) throws IOException {
        Index.Type type = this.store.index().own.get(name.replace('.', '/'));
        if (type == null) throw new IOException("There is no class " + name + ".");
        return type.path;
    }

    public void renameClass(String from, String to) {
        Mapping map = new Mapping();
        map.classes.put(from.replace('.', '/'), to.replace('.', '/'));
        rename(map);
    }

    public void renameMethod(String owner, String name, String desc, String to) { renameMember(true, owner, name, desc, to); }

    public void renameField(String owner, String name, String desc, String to) { renameMember(false, owner, name, desc, to); }

    private void renameMember(boolean method, String owner, String name, String desc, String to) {
        Mapping map = new Mapping();
        map.members.put(new Mapping.Member(method, owner.replace('.', '/'), name, desc), to);
        rename(map);
    }

    private void rename(Mapping map) { apply(Renamer.apply(this.store.index(), map)); }

                                                                  
    public void clean(String... tools) {
        Changes changes = Transforms.run(this.store, tools.length == 0 ? Transforms.all() : Arrays.asList(tools), 5, List.of(), 600);
        apply(changes);
        log(changes.note);
    }

    private void apply(Changes changes) {
        changes.files.forEach((path, data) -> {
            if (data == null) delete(path);
        });
        changes.files.forEach((path, data) -> {
            if (data != null) write(path, data);
        });
        this.names = this.names.then(changes.names);
    }

    public void log(Object text) {
        if (this.log.length() < 1 << 20) this.log.append(text).append('\n');
    }

    String logged() { return this.log.toString(); }

    Changes changes() {
        Changes out = new Changes();
        out.names = this.names;
        this.files.forEach((path, data) -> {
            if (!Arrays.equals(data, this.before.get(path))) out.files.put(path, data);
        });
        this.before.keySet().forEach(path -> {
            if (!this.files.containsKey(path)) out.files.put(path, null);
        });
        return out;
    }
}
