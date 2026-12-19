package org.jarscanner.ide;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

                                                                                                      
final class ClassStore {
    final TreeMap<String, byte[]> files = new TreeMap<>();
    final Map<String, byte[]> libraries = new HashMap<>();
    private final Map<String, List<String>> byName = new HashMap<>();
    private Index index;
                                                                          
    ClassLoader helper;
                                                                                                          
    final Map<String, byte[]> repaired = new TreeMap<>();
    private final Set<String> unchecked = new TreeSet<>();
    private final Set<String> broken = new TreeSet<>();

                                                               
    Set<String> broken() {
        index();
        return this.broken;
    }

                                                                                    
    private void check(List<String> paths) {
        List<String> todo = paths.stream().filter(this.unchecked::contains).toList();
        Map<String, byte[]> bad = new ConcurrentHashMap<>();
        todo.parallelStream().filter(path -> path.endsWith(".class") && !Repair.readable(this.files.get(path))).forEach(path -> bad.put(path, Repair.repair(this.files.get(path))));
        todo.forEach(this.unchecked::remove);
        new TreeMap<>(bad).forEach((path, fixed) -> {
            if (fixed.length == 0) {
                this.broken.add(path);
                return;
            }
            byte[] old = this.files.get(path);
            put(path, fixed);
            this.unchecked.remove(path);
            this.repaired.put(path, old);
        });
    }

                                                                    
    Index index() {
        check(new ArrayList<>(this.unchecked));
        if (this.index == null) this.index = new Index(this);
        return this.index;
    }

    ClassStore copy() {
        ClassStore copy = new ClassStore();
        copy.files.putAll(this.files);
        copy.libraries.putAll(this.libraries);
        copy.unchecked.addAll(this.unchecked);
        copy.broken.addAll(this.broken);
        this.byName.forEach((name, paths) -> copy.byName.put(name, new ArrayList<>(paths)));
        return copy;
    }

    void setLibraries() {
        this.libraries.clear();
        this.index = null;
    }

    void clear() {
        this.index = null;
        this.repaired.clear();
        this.unchecked.clear();
        this.broken.clear();
        this.files.clear();
        this.byName.clear();
    }

    void put(String path, byte[] data) {
        remove(path);
        this.index = null;
        this.files.put(path, data);
        this.unchecked.add(path);
        this.byName.computeIfAbsent(nameOf(path, data), key -> new ArrayList<>(1)).add(path);
    }

    void remove(String path) {
        byte[] old = this.files.remove(path);
        if (old == null) return;
        this.index = null;
        this.repaired.remove(path);
        this.unchecked.remove(path);
        this.broken.remove(path);
        String name = nameOf(path, old);
        List<String> paths = this.byName.get(name);
        if (paths != null && paths.remove(path) && paths.isEmpty()) this.byName.remove(name);
    }

    byte[] get(String path) throws IOException {
        check(family(path));
        byte[] data = this.files.get(path);
        if (data == null) throw new IOException("This class is no longer in the JAR.");
        return data;
    }

                                                            
    byte[] original(String path) throws IOException {
        byte[] data = get(path);
        return this.repaired.getOrDefault(path, data);
    }

                                                                                                 
    byte[] find(String name, String near) {
        List<String> paths = this.byName.get(name);
        if (paths != null) {
            String archive = archiveOf(near);
            String found = paths.get(0);
            for (String path : paths) if (archiveOf(path).equals(archive)) found = path;
            if (this.unchecked.contains(found)) check(List.of(found));
            return this.files.get(found);
        }
        return this.libraries.get(name);
    }

    byte[] findAnywhere(String name, String near) {
        byte[] data = find(name, near);
        if (data == null) data = platform(name);
        if (data != null || this.helper == null) return data;
        try (InputStream in = this.helper.getResourceAsStream(name + ".class")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException error) {
            return null;
        }
    }

                                                                                                         
    static byte[] platform(String name) {
        try (InputStream in = ClassLoader.getPlatformClassLoader().getResourceAsStream(name + ".class")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException error) {
            return null;
        }
    }

                                                                                                  
    List<String> family(String path) {
        List<String> result = new ArrayList<>();
        if (this.files.containsKey(path)) result.add(path);
        if (!path.endsWith(".class")) return result;
        String prefix = path.substring(0, path.length() - 6) + "$";
        for (String key : this.files.tailMap(prefix).keySet()) {
            if (!key.startsWith(prefix)) break;
            if (key.endsWith(".class") && key.indexOf('/', prefix.length()) < 0) result.add(key);
        }
        return result;
    }

    static String archiveOf(String path) {
        int end = path.lastIndexOf("!/");
        return end < 0 ? "" : path.substring(0, end + 2);
    }

                                                                                              
    static String nameOf(String path, byte[] data) {
        String name = readName(data);
        if (name != null) return name;
        String inner = path.substring(archiveOf(path).length());
        return inner.endsWith(".class") ? inner.substring(0, inner.length() - 6) : inner;
    }

    private static String readName(byte[] b) {
        try {
            if (u2(b, 0) != 0xCAFE || u2(b, 2) != 0xBABE) return null;
            int count = u2(b, 8);
            int[] at = new int[count];
            int p = 10;
            for (int i = 1; i < count; i++) {
                at[i] = p;
                switch (b[p]) {
                    case 1 -> p += 3 + u2(b, p + 1);
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> p += 5;
                    case 5, 6 -> {
                        p += 9;
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> p += 3;
                    case 15 -> p += 4;
                    default -> {
                        return null;
                    }
                }
            }
            int utf = at[u2(b, at[u2(b, p + 2)] + 1)];
            if (b[utf] != 1) return null;
            int length = u2(b, utf + 1);
            return DataInputStream.readUTF(new DataInputStream(new ByteArrayInputStream(b, utf + 1, length + 2)));
        } catch (RuntimeException | IOException error) {
            return null;
        }
    }

    private static int u2(byte[] b, int at) {
        return (b[at] & 255) << 8 | b[at + 1] & 255;
    }
}
