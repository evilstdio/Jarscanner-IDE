package org.jarscanner.ide;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

   
                                                                                                                     
                                                                                                                               
   
public final class Runner {
    private static final String IMPORTS = "import java.util.*; import java.util.stream.*; import java.nio.file.*; import org.objectweb.asm.*; import org.objectweb.asm.tree.*; import org.jarscanner.ide.*; ";

    public static void main(String[] args) throws Exception {
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in, 1 << 16));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(System.out, 1 << 16));
        int id = in.readInt();
        List<byte[]> request = new ArrayList<>();
        for (int i = in.readInt(); i > 0; i--) request.add(in.readNBytes(in.readInt()));
        List<byte[]> answer = new ArrayList<>();
        boolean ok = true;
        Map<String, byte[]> files = new HashMap<>();
        for (int i = 4; i + 1 < request.size(); i += 2) files.put(Main.text(request, i), request.get(i + 1));
        Workspace workspace = new Workspace(files);
        PrintStream log = new PrintStream(new java.io.OutputStream() {
            private final java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();

            @Override public synchronized void write(int b) {
                if (b == '\n') {
                    workspace.log(this.line.toString(java.nio.charset.StandardCharsets.UTF_8).stripTrailing());
                    this.line.reset();
                } else this.line.write(b);
            }
        }, true, java.nio.charset.StandardCharsets.UTF_8);
        System.setOut(log);
        System.setErr(log);
        try {
            switch (Main.text(request, 0)) {
                case "script" -> script(workspace, Main.text(request, 2));
                case "plugins" -> Ops.text(answer, plugins(Main.text(request, 2)));
                default -> plugin(workspace, Main.text(request, 2), Main.text(request, 3));
            }
            if (answer.isEmpty()) {
                Changes changes = workspace.changes();
                changes.note = (changes.files.isEmpty() ? "Finished without changes" : "Finished, " + Changes.count(changes.files.size(), "file") + " changed") + "\n" + workspace.logged();
                changes.answer(Main.text(request, 1), answer);
            }
        } catch (Throwable error) {
            ok = false;
            answer.clear();
            answer.add(Main.bytes(describe(error) + (workspace.logged().isEmpty() ? "" : "\n\n" + workspace.logged())));
        }
        out.writeInt(id);
        out.writeByte(ok ? 1 : 0);
        out.writeInt(answer.size());
        for (byte[] blob : answer) {
            out.writeInt(blob.length);
            out.write(blob);
        }
        out.flush();
                                                                         
        Runtime.getRuntime().halt(0);
    }

                                                                               
    private static String file = "";
    private static int before;

    private static String describe(Throwable error) {
        if (error instanceof InvocationTargetException wrapped && wrapped.getCause() != null) error = wrapped.getCause();
        if (error instanceof Wrong) return error.getMessage();
        StringBuilder out = new StringBuilder(error.toString());
        for (StackTraceElement at : error.getStackTrace()) if (file.equals(at.getFileName())) return out + "\nLine " + (at.getLineNumber() - before);
        for (int i = 0; i < Math.min(5, error.getStackTrace().length); i++) out.append("\n    at ").append(error.getStackTrace()[i]);
        return out.toString();
    }

                                                                      
    static List<byte[]> run(Jar jar, String code) throws Exception {
        Workspace workspace = new Workspace(jar.files);
        try {
            script(workspace, code);
        } catch (Exception error) {
            throw new IllegalArgumentException(describe(error));
        }
        Changes changes = workspace.changes();
        changes.note = workspace.logged();
        List<byte[]> answer = new ArrayList<>();
        changes.answer(jar.names, answer);
        return answer;
    }

                                         
    private static final class Wrong extends RuntimeException {
        Wrong(String message) { super(message); }
    }

    private static final Pattern TYPE = Pattern.compile("(?m)^\\s*(?:(?:public|final|abstract)\\s+)*(?:class|record|enum|interface)\\s+(\\w+)");

                                                                                               
    private static void script(Workspace workspace, String code) throws Exception {
        Matcher type = TYPE.matcher(code);
        boolean whole = type.find() && Pattern.compile("\\bvoid\\s+run\\s*\\(").matcher(code).find();
        String name = whole ? type.group(1) : "Script";
        String source = code;
        if (!whole) {
                                                              
            StringBuilder imports = new StringBuilder(), body = new StringBuilder();
            for (String line : code.split("\n", -1)) {
                boolean isImport = line.strip().matches("import\\s+[\\w.*\\s]+;");
                if (isImport) imports.append(line.strip()).append(' ');
                body.append(isImport ? "" : line).append('\n');
            }
            source = imports + IMPORTS + "public class Script { static void log(Object text) { System.out.println(text); } public void run(Workspace workspace) throws Throwable {\n" + body + "\n}}";
        }
        Matcher pack = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;").matcher(source);
        String full = (whole && pack.find() ? pack.group(1).replace('.', '/') + "/" : "") + name;
        file = name + ".java";
        before = whole ? 0 : 1;
        ClassStore store = new ClassStore();
        store.helper = Runner.class.getClassLoader();
        List<byte[]> answer = new ArrayList<>();
        SourceCompiler.compile(store, "25", List.of(new String[][] {{full + ".class", source}}), answer);
        StringBuilder problems = new StringBuilder();
        for (String line : Main.text(answer, 0).split("\n")) {
            String[] p = line.split("\t", 6);
            if (p.length == 6 && p[0].equals("error")) problems.append("Line ").append(Integer.parseInt(p[2]) - (whole ? 0 : 1)).append(": ").append(p[5]).append('\n');
        }
        if (!problems.isEmpty()) throw new Wrong(problems.toString().strip());
        Map<String, byte[]> classes = new TreeMap<>();
        for (int i = 3; i + 1 < answer.size(); i += 2) classes.put(Main.text(answer, i).replace(".class", "").replace('/', '.'), answer.get(i + 1));
        ClassLoader loader = new ClassLoader(Runner.class.getClassLoader()) {
            @Override protected Class<?> findClass(String wanted) throws ClassNotFoundException {
                byte[] data = classes.get(wanted);
                if (data == null) throw new ClassNotFoundException(wanted);
                return defineClass(wanted, data, 0, data.length);
            }
        };
        Class<?> made = loader.loadClass(full.replace('/', '.'));
        for (Method method : made.getDeclaredMethods()) {
            if (!method.getName().equals("run") || method.getParameterCount() > 1 || method.getParameterCount() == 1 && method.getParameterTypes()[0] != Workspace.class) continue;
            method.setAccessible(true);
            Object target = null;
            if (!Modifier.isStatic(method.getModifiers())) {
                var constructor = made.getDeclaredConstructor();
                constructor.setAccessible(true);
                target = constructor.newInstance();
            }
            method.invoke(target, method.getParameterCount() == 0 ? new Object[0] : new Object[] {workspace});
            return;
        }
        throw new Wrong("The class " + name + " needs a method run(Workspace workspace).");
    }

    private static ServiceLoader<Plugin> load(String jar) throws Exception {
        return ServiceLoader.load(Plugin.class, new URLClassLoader(new URL[] {Path.of(jar).toUri().toURL()}, Runner.class.getClassLoader()));
    }

                                                 
    private static String plugins(String jar) throws Exception {
        StringBuilder out = new StringBuilder();
        int i = 0;
        for (Plugin p : load(jar)) out.append(i++).append('\t').append(p.name().replaceAll("[\\t\\r\\n]", " ")).append('\t').append(String.valueOf(p.about()).replaceAll("[\\t\\r\\n]", " ")).append('\n');
        if (i == 0) throw new Wrong("This JAR holds no plugin. It needs the file META-INF/services/org.jarscanner.ide.Plugin.");
        return out.toString();
    }

    private static void plugin(Workspace workspace, String jar, String number) throws Exception {
        int i = 0;
        for (Plugin p : load(jar)) {
            if (i++ != Integer.parseInt(number)) continue;
            p.run(workspace);
            return;
        }
        throw new Wrong("This plugin is no longer in its JAR.");
    }
}
