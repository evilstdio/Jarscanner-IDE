package org.jarscanner.ide;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

                                                                                                                        
final class Jar {
    final TreeMap<String, byte[]> files = new TreeMap<>();
    final ClassStore store = new ClassStore();
                              
    String names = "";
    private final Map<String, byte[]> before = new HashMap<>();
    private final Set<String> containers = new HashSet<>();
    private final boolean single;

    Jar(Path path) throws IOException {
        byte[] data = Files.readAllBytes(path);
        this.single = data.length > 4 && data[0] == (byte) 0xCA && data[1] == (byte) 0xFE;
        if (this.single) this.files.put(ClassStore.nameOf("Class.class", data) + ".class", data);
        else if (isDex(data)) add("", path.getFileName().toString(), data, 0);
        else {
                                                                                          
            try (ZipFile zip = new ZipFile(path.toFile())) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory()) continue;
                    try (var in = zip.getInputStream(entry)) {
                        add("", entry.getName(), in.readAllBytes(), 0);
                    } catch (IOException damaged) {
                        System.err.println("Skipped " + entry.getName() + ": " + Main.message(damaged));
                    }
                }
            }
        }
        this.before.putAll(this.files);
        this.files.forEach((file, bytes) -> {
            if (file.endsWith(".class")) this.store.put(file, bytes);
        });
    }

    private static boolean isDex(byte[] data) { return data.length > 4 && data[0] == 'd' && data[1] == 'e' && data[2] == 'x'; }

    private void add(String prefix, String name, byte[] data, int depth) throws IOException {
        String path = prefix + name;
        this.files.put(path, data);
        if (depth >= 4) return;
        if (data.length > 4 && data[0] == 'P' && data[1] == 'K' && name.toLowerCase(Locale.ENGLISH).matches(".*\\.(jar|war|zip|ear)")) {
            this.containers.add(path);
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
                for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) if (!entry.isDirectory()) add(path + "!/", entry.getName(), zip.readAllBytes(), depth + 1);
            }
        } else if (isDex(data)) {
            this.containers.add(path);
            Dex.read(data).forEach((type, bytes) -> this.files.put(path + "!/" + type, bytes));
        }
    }

    List<byte[]> op(String name, String... args) throws Exception {
        List<byte[]> request = new ArrayList<>(List.of(Main.bytes(name)));
        for (String arg : args) request.add(Main.bytes(arg));
        return Ops.run(this.store, name, request);
    }

    String ask(String name, String... args) throws Exception { return Main.text(op(name, args), 0); }

                                                                    
    String edit(String name, String... args) throws Exception {
        List<String> all = new ArrayList<>(List.of(this.names));
        all.addAll(Arrays.asList(args));
        return take(op(name, all.toArray(new String[0])));
    }

    String take(List<byte[]> answer) {
        Map<String, String> table = new HashMap<>();
        Main.text(answer, 1).lines().map(line -> line.split("\t")).forEach(line -> table.put(line[0], line[1]));
        this.names = Main.text(answer, 2);
        for (int i = 3; i + 1 < answer.size(); i += 2) if (answer.get(i + 1).length == 0) set(Main.text(answer, i), null);
        for (int i = 3; i + 1 < answer.size(); i += 2) if (answer.get(i + 1).length > 0) set(Main.text(answer, i), answer.get(i + 1));
        if (!table.isEmpty()) mentions(table);
        return Main.text(answer, 0);
    }

    private void set(String path, byte[] data) {
        if (data == null) {
            this.files.remove(path);
            this.store.remove(path);
        } else {
            this.files.put(path, data);
            if (path.endsWith(".class")) this.store.put(path, data);
        }
    }

    private static final Pattern NAME = Pattern.compile("[\\w$]+(?:[./][\\w$]+)*");

                                                                                     
    private void mentions(Map<String, String> table) {
        for (String path : new ArrayList<>(this.files.keySet())) {
            String lower = path.toLowerCase(Locale.ENGLISH);
            if (!lower.contains("meta-inf/services/") && !lower.matches(".*\\.(json|yml|yaml|toml|properties|xml|mf|cfg|txt|accesswidener)")) continue;
            String text = new String(this.files.get(path), StandardCharsets.UTF_8);
            if (!Arrays.equals(Main.bytes(text), this.files.get(path))) continue;
            String made = NAME.matcher(text).replaceAll(found -> {
                String word = found.group(), now = table.get(word.replace('.', '/'));
                if (now == null || word.indexOf('.') < 0 && word.indexOf('/') < 0) return Matcher.quoteReplacement(word);
                return Matcher.quoteReplacement(word.indexOf('.') >= 0 ? Main.dotted(now) : now);
            });
            if (!made.equals(text)) this.files.put(path, Main.bytes(made));
        }
    }

    private boolean same(String prefix) {
        for (String path : this.files.keySet()) if (path.startsWith(prefix) && !Arrays.equals(this.files.get(path), this.before.get(path))) return false;
        for (String path : this.before.keySet()) if (path.startsWith(prefix) && !this.files.containsKey(path)) return false;
        return true;
    }

    void save(Path target) throws IOException {
        if (this.single && this.files.size() == 1) Files.write(target, this.files.firstEntry().getValue());
        else Files.write(target, pack("", !same("")));
    }

    private byte[] pack(String prefix, boolean changed) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> e : this.files.entrySet()) {
                String path = e.getKey();
                if (!ClassStore.archiveOf(path).equals(prefix)) continue;
                String name = path.substring(prefix.length());
                                                                     
                if (changed && name.matches("(?i)META-INF/[^/]+\\.(SF|RSA|DSA|EC)")) continue;
                byte[] data = e.getValue();
                boolean nested = this.containers.contains(path);
                if (nested && !same(path + "!/")) data = isDex(data) ? dex(path + "!/", data) : pack(path + "!/", true);
                ZipEntry entry = new ZipEntry(name);
                                                                 
                if (nested || name.equals("resources.arsc")) {
                    CRC32 sum = new CRC32();
                    sum.update(data);
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(data.length);
                    entry.setCrc(sum.getValue());
                }
                zip.putNextEntry(entry);
                zip.write(data);
            }
        }
        return out.toByteArray();
    }

    private byte[] dex(String prefix, byte[] data) throws IOException {
        Map<String, byte[]> changes = new TreeMap<>();
        this.files.forEach((file, bytes) -> {
            if (file.startsWith(prefix) && !Arrays.equals(bytes, this.before.get(file))) changes.put(file.substring(prefix.length()), bytes);
        });
        this.before.keySet().forEach(file -> {
            if (file.startsWith(prefix) && !this.files.containsKey(file)) changes.put(file.substring(prefix.length()), new byte[0]);
        });
        return Dex.write(data, changes);
    }

                                                        
    String path(String name) throws IOException {
        if (this.store.files.containsKey(name)) return name;
        Index.Type type = this.store.index().own.get(name.replace('.', '/'));
        if (type == null) throw new IOException("There is no class " + name + ".");
        return type.path;
    }

                                                                                
    List<String> classes() {
        return this.store.files.keySet().stream().filter(path -> Code.shown(this.store, path).equals(path)).toList();
    }
}
