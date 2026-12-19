package org.jarscanner.ide;

import com.strobel.assembler.metadata.ITypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilationOptions;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.PlainTextOutput;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Manifest;
import org.benf.cfr.reader.api.CfrDriver;
import org.benf.cfr.reader.api.ClassFileSource;
import org.benf.cfr.reader.api.OutputSinkFactory;
import org.benf.cfr.reader.bytecode.analysis.parse.utils.Pair;
import org.jetbrains.java.decompiler.main.decompiler.BaseDecompiler;
import org.jetbrains.java.decompiler.main.extern.IContextSource;
import org.jetbrains.java.decompiler.main.extern.IFernflowerLogger;
import org.jetbrains.java.decompiler.main.extern.IResultSaver;

final class Decompilers {
                                                                                  
    record Result(String source, String lines) {}

    static Result run(ClassStore store, String engine, String path) throws Exception {
        return run(store, engine, path, "");
    }

                                                                               
    static Result run(ClassStore store, String engine, String path, String options) throws Exception {
        Map<String, String> extra = new HashMap<>();
        for (String line : options.split("\n")) {
            int cut = line.indexOf('=');
            if (cut > 0) extra.put(line.substring(0, cut).strip(), line.substring(cut + 1).strip());
        }
        store.get(path);
        Result result = switch (engine) {
            case "CFR" -> new Result(cfr(store, path, extra), "");
            case "Procyon" -> new Result(procyon(store, path), "");
            default -> vineflower(store, path, extra);
        };
        if (result.source() == null || result.source().isBlank()) {
            throw new IOException(engine + " returned no code for this class.");
        }
        return new Result(result.source().replace("\r\n", "\n"), result.lines());
    }

    private static Result vineflower(ClassStore store, String path, Map<String, String> extra) throws Exception {
        List<String> family = store.family(path);
        Map<String, byte[]> copies = Bytecode.numbered(store, family);
        Map<String, byte[]> named = new HashMap<>();
        for (String member : family) named.put(ClassStore.nameOf(member, store.files.get(member)), copies.get(member));
        String main = ClassStore.nameOf(path, store.files.get(path));

        Map<String, Object> options = new HashMap<>();
        options.put("indent-string", "    ");
        options.put("bytecode-source-mapping", "1");
        options.put("log-level", "ERROR");
        options.put("thread-count", "1");
        options.put("include-runtime", "0");
        options.put("max-time-per-method", "0");
        options.putAll(extra);
        String[] source = {null};
        int[][] mapping = {null};
        String[] failure = {null};
        BaseDecompiler decompiler = new BaseDecompiler(new NoSaver(), options, new IFernflowerLogger() {
            @Override public void writeMessage(String message, Severity severity) {}

            @Override public void writeMessage(String message, Severity severity, Throwable error) {
                if (severity == Severity.ERROR && failure[0] == null) failure[0] = message;
            }
        });
        decompiler.addSource(new IContextSource() {
            @Override public String getName() { return "source"; }

            @Override public Entries getEntries() {
                return new Entries(named.keySet().stream().map(Entry::atBase).toList(), List.of(), List.of());
            }

            @Override public InputStream getInputStream(String resource) {
                byte[] data = named.get(trim(resource));
                return data == null ? null : new ByteArrayInputStream(data);
            }

            @Override public IOutputSink createOutputSink(IResultSaver ignored) {
                return new IOutputSink() {
                    @Override public void begin() {}
                    @Override public void acceptDirectory(String directory) {}
                    @Override public void acceptOther(String other) {}
                    @Override public void close() {}

                    @Override public void acceptClass(String name, String file, String content, int[] lines) {
                        if (source[0] == null || name.equals(main)) {
                            source[0] = content;
                            mapping[0] = lines;
                        }
                    }
                };
            }
        });
        decompiler.addLibrary(new IContextSource() {
            @Override public String getName() { return "other classes"; }
            @Override public Entries getEntries() { return Entries.EMPTY; }
            @Override public boolean isLazy() { return true; }
            @Override public boolean hasClass(String name) { return store.findAnywhere(name, path) != null; }
            @Override public byte[] getClassBytes(String name) { return store.findAnywhere(name, path); }

            @Override public InputStream getInputStream(String resource) {
                byte[] data = store.findAnywhere(trim(resource), path);
                return data == null ? null : new ByteArrayInputStream(data);
            }
        });
        decompiler.decompileContext();
        if (source[0] == null && failure[0] != null) throw new IOException(failure[0]);
        StringBuilder lines = new StringBuilder();
        if (mapping[0] != null) {
            for (int i = 0; i + 1 < mapping[0].length; i += 2) {
                lines.append(mapping[0][i + 1]).append(':').append(mapping[0][i]).append(' ');
            }
        }
        return new Result(source[0], lines.toString());
    }

    private static String trim(String resource) {
        return resource.endsWith(".class") ? resource.substring(0, resource.length() - 6) : resource;
    }

    private static String cfr(ClassStore store, String path, Map<String, String> extra) {
        Map<String, String> options = new HashMap<>(Map.of("showversion", "false", "silent", "true", "comments", "false"));
        options.putAll(extra);
        StringBuilder out = new StringBuilder();
        String main = ClassStore.nameOf(path, store.files.get(path));
        OutputSinkFactory sinks = new OutputSinkFactory() {
            @Override public List<SinkClass> getSupportedSinks(SinkType type, Collection<SinkClass> available) {
                return List.of(SinkClass.STRING);
            }

            @Override public <T> Sink<T> getSink(SinkType type, SinkClass sinkClass) {
                return type == SinkType.JAVA ? value -> out.append(value) : value -> {};
            }
        };
        ClassFileSource source = new ClassFileSource() {
            @Override public void informAnalysisRelativePathDetail(String usePath, String classFilePath) {}
            @Override public Collection<String> addJar(String jarPath) { return List.of(); }
            @Override public String getPossiblyRenamedPath(String value) { return value; }

            @Override public Pair<byte[], String> getClassFileContent(String value) throws IOException {
                String name = trim(value);
                byte[] data = name.equals(main) ? store.files.get(path) : store.findAnywhere(name, path);
                if (data == null) throw new IOException("Missing " + name);
                return Pair.make(data, value);
            }
        };
        new CfrDriver.Builder().withClassFileSource(source).withOutputSink(sinks)
            .withOptions(options).build()
            .analyse(List.of(main + ".class"));
        return out.toString().strip() + "\n";
    }

    private static String procyon(ClassStore store, String path) throws IOException {
        String main = ClassStore.nameOf(path, store.files.get(path));
        ITypeLoader loader = (name, buffer) -> {
            byte[] data = name.equals(main) ? store.files.get(path) : store.findAnywhere(name, path);
            if (data == null) return false;
            buffer.reset(data.length);
            System.arraycopy(data, 0, buffer.array(), 0, data.length);
            return true;
        };
        DecompilerSettings settings = DecompilerSettings.javaDefaults();
        settings.setTypeLoader(loader);
        settings.setForceExplicitImports(true);
        TypeReference type = new MetadataSystem(loader).lookupType(main);
        if (type == null || type.resolve() == null) throw new IOException("Procyon can't read this class.");
        StringWriter writer = new StringWriter();
        settings.getLanguage().decompileType(type.resolve(), new PlainTextOutput(writer), new DecompilationOptions());
        return writer.toString().strip() + "\n";
    }

    private static final class NoSaver implements IResultSaver {
        @Override public void saveFolder(String path) {}
        @Override public void copyFile(String source, String path, String entry) {}
        @Override public void saveClassFile(String path, String name, String entry, String content, int[] mapping) {}
        @Override public void createArchive(String path, String archive, Manifest manifest) {}
        @Override public void saveDirEntry(String path, String archive, String entry) {}
        @Override public void copyEntry(String source, String path, String archive, String entry) {}
        @Override public void saveClassEntry(String path, String archive, String name, String entry, String content) {}
        @Override public void closeArchive(String path, String archive) {}
    }
}
