package org.jarscanner.ide;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

   
                                                                                              
                                                                                                      
  
                                                                                                    
                                                          
   
public final class Main {
    private static final int MAX_BLOB = 512 * 1024 * 1024;

    public static void main(String[] args) throws Exception {
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in, 1 << 16));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(System.out, 1 << 16));
                                                                         
        System.setOut(System.err);
        ClassStore store = new ClassStore();
        while (true) {
            int id;
            try {
                id = in.readInt();
            } catch (EOFException closed) {
                return;
            }
            List<byte[]> request = new ArrayList<>();
            int count = in.readInt();
            for (int i = 0; i < count; i++) {
                int length = in.readInt();
                if (length < 0 || length > MAX_BLOB) throw new IOException("Bad request");
                request.add(in.readNBytes(length));
            }
            List<byte[]> answer = new ArrayList<>();
            boolean[] ok = {true};
                                                                                               
            Thread worker = new Thread(null, () -> {
                try {
                    handle(store, request, answer);
                } catch (Throwable error) {
                    ok[0] = false;
                    if (System.getenv("LOUD") != null) error.printStackTrace();
                    answer.clear();
                    answer.add(bytes(message(error)));
                }
            }, "work", 256L << 20);
            worker.start();
            worker.join();
            out.writeInt(id);
            out.writeByte(ok[0] ? 1 : 0);
            out.writeInt(answer.size());
            for (byte[] blob : answer) {
                out.writeInt(blob.length);
                out.write(blob);
            }
            out.flush();
        }
    }

    private static void handle(ClassStore store, List<byte[]> request, List<byte[]> answer) throws Exception {
        switch (text(request, 0)) {
            case "reset" -> store.clear();
            case "put" -> {
                for (int i = 1; i + 1 < request.size(); i += 2) store.put(text(request, i), request.get(i + 1));
            }
            case "del" -> {
                for (int i = 1; i < request.size(); i++) store.remove(text(request, i));
            }
            case "libs" -> {
                store.setLibraries();
                for (int i = 1; i < request.size(); i++) addLibrary(store, request.get(i));
                answer.add(bytes(Integer.toString(store.libraries.size())));
            }
            case "decompile" -> {
                Decompilers.Result result = Decompilers.run(store, text(request, 1), text(request, 2), request.size() > 3 ? text(request, 3) : "");
                answer.add(bytes(result.source()));
                answer.add(bytes(result.lines()));
            }
            case "bytecode" -> {
                Bytecode.View view = Bytecode.print(store, text(request, 1));
                answer.add(bytes(view.text()));
                answer.add(bytes(view.lines()));
            }
            case "compile" -> {
                List<String[]> sources = new ArrayList<>();
                for (int i = 2; i + 1 < request.size(); i += 2) {
                    sources.add(new String[] {text(request, i), text(request, i + 1)});
                }
                SourceCompiler.compile(store, text(request, 1), sources, answer);
            }
            default -> {
                List<byte[]> result = Ops.run(store, text(request, 0), request);
                if (result == null) throw new IllegalArgumentException("Unknown operation");
                answer.addAll(result);
            }
        }
    }

    private static void addLibrary(ClassStore store, byte[] jar) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                String name = entry.getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) continue;
                store.libraries.putIfAbsent(name.substring(0, name.length() - 6), zip.readNBytes(16 * 1024 * 1024));
            }
        }
    }

    static String text(List<byte[]> request, int index) {
        return new String(request.get(index), StandardCharsets.UTF_8);
    }

    static String dotted(String name) {
        return name.replace('/', '.');
    }

    static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    static String message(Throwable error) {
        if (error instanceof StackOverflowError) return "The code is nested too deeply to process.";
        if (error instanceof OutOfMemoryError) return "Not enough memory for this class.";
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
