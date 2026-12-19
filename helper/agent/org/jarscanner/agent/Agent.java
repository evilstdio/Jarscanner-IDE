package org.jarscanner.agent;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

   
                                                                                                                      
                                                                                           
   
public final class Agent {
    private static final int BATCH = 100;
    private final Instrumentation tools;
    private final Map<ClassLoader, Integer> loaders = new IdentityHashMap<ClassLoader, Integer>();
    private final Map<String, Class<?>> classes = new HashMap<String, Class<?>>();

    private Agent(Instrumentation tools) { this.tools = tools; }

    public static void agentmain(String args, final Instrumentation tools) throws IOException {
        String[] parts = args.split(";");
        final Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), Integer.parseInt(parts[0]));
        final DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 1 << 16));
        out.writeUTF(parts[1]);
        out.flush();
        Thread thread = new Thread("Jarscanner IDE") {
            @Override public void run() {
                try {
                    new Agent(tools).serve(new DataInputStream(new BufferedInputStream(socket.getInputStream(), 1 << 16)), out);
                } catch (IOException closed) {
                                          
                } finally {
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
    }

    private void serve(DataInputStream in, DataOutputStream out) throws IOException {
        while (true) {
            switch (in.readByte()) {
                case 'L': list(out); break;
                case 'R': redefine(in, out); break;
                default: return;
            }
            out.flush();
        }
    }

    private static boolean own(ClassLoader loader) {
        for (ClassLoader l = ClassLoader.getSystemClassLoader(); l != null; l = l.getParent()) if (l == loader && l != ClassLoader.getSystemClassLoader()) return false;
        return loader != null;
    }

    private void list(DataOutputStream out) throws IOException {
        this.loaders.clear();
        this.classes.clear();
        List<Class<?>> wanted = new ArrayList<Class<?>>();
        for (Class<?> type : this.tools.getAllLoadedClasses()) {
                                                                            
            if (type.isArray() || type.isPrimitive() || type.getName().indexOf('/') >= 0 || !own(type.getClassLoader())) continue;
            if (type.getName().startsWith("org.jarscanner.agent.") || !this.tools.isModifiableClass(type)) continue;
            wanted.add(type);
        }
        final Map<Class<?>, byte[]> found = new IdentityHashMap<Class<?>, byte[]>();
        ClassFileTransformer reader = new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> type, ProtectionDomain domain, byte[] data) {
                if (type != null) synchronized (found) { found.put(type, data.clone()); }
                return null;
            }
        };
        this.tools.addTransformer(reader, true);
        try {
            for (int i = 0; i < wanted.size(); i += BATCH) {
                List<Class<?>> part = wanted.subList(i, Math.min(wanted.size(), i + BATCH));
                try {
                    this.tools.retransformClasses(part.toArray(new Class<?>[0]));
                } catch (Throwable refused) {
                    for (Class<?> type : part) {
                        if (found.containsKey(type)) continue;
                        try {
                            this.tools.retransformClasses(type);
                        } catch (Throwable skipped) {
                                                                                                               
                        }
                    }
                }
            }
        } finally {
            this.tools.removeTransformer(reader);
        }
        out.writeInt(wanted.size() - found.size());
        for (Map.Entry<Class<?>, byte[]> e : found.entrySet()) {
            Class<?> type = e.getKey();
            ClassLoader loader = type.getClassLoader();
            Integer id = this.loaders.get(loader);
            if (id == null) this.loaders.put(loader, id = this.loaders.size());
            this.classes.put(id + ":" + type.getName(), type);
            out.writeBoolean(true);
            out.writeInt(id);
            out.writeUTF(name(loader, type));
            out.writeUTF(type.getName());
            out.writeInt(e.getValue().length);
            out.write(e.getValue());
        }
        out.writeBoolean(false);
    }

    private static String name(ClassLoader loader, Class<?> type) {
        try {
            CodeSource source = type.getProtectionDomain().getCodeSource();
            URL url = source == null ? null : source.getLocation();
            if (loader == ClassLoader.getSystemClassLoader()) return "program";
            if (url != null) {
                String path = url.getPath().replaceAll("[!/]+$", "");
                String last = path.substring(path.lastIndexOf('/') + 1);
                if (last.endsWith(".jar")) return last.substring(0, last.length() - 4);
            }
        } catch (RuntimeException hidden) {
                                                                     
        }
        return loader.getClass().getSimpleName();
    }

    private void redefine(DataInputStream in, DataOutputStream out) throws IOException {
        List<ClassDefinition> changes = new ArrayList<ClassDefinition>();
        String missing = null;
        for (int i = in.readInt(); i > 0; i--) {
            String key = in.readUTF();
            byte[] data = new byte[in.readInt()];
            in.readFully(data);
            Class<?> type = this.classes.get(key);
            if (type == null) missing = key.substring(key.indexOf(':') + 1);
            else changes.add(new ClassDefinition(type, data));
        }
        String answer = "";
        if (missing != null) answer = missing + " is new. Java can only change classes that the program already loaded.";
        else {
            try {
                this.tools.redefineClasses(changes.toArray(new ClassDefinition[0]));
            } catch (UnsupportedOperationException limit) {
                answer = "Java only lets a running program change the code inside methods. Methods and fields can't be added, removed or renamed.";
            } catch (Throwable error) {
                answer = error.getClass().getSimpleName() + (error.getMessage() == null ? "" : ": " + error.getMessage());
            }
        }
        byte[] text = answer.getBytes("UTF-8");
        out.writeInt(text.length);
        out.write(text);
    }
}
