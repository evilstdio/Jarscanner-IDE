package org.jarscanner.ide;

import com.sun.tools.attach.AttachNotSupportedException;
import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

                                                                           
final class Attach {
    private static Socket socket;
    private static DataInputStream in;
    private static DataOutputStream out;
                                                                          
    private static final Map<String, String> keys = new HashMap<>();

                                            
    static String list() {
        long own = ProcessHandle.current().pid();
        StringBuilder text = new StringBuilder();
        for (VirtualMachineDescriptor vm : VirtualMachine.list()) {
            if (vm.id().equals(Long.toString(own)) || vm.displayName().startsWith("org.jarscanner.ide.")) continue;
            String name = vm.displayName().replaceAll("[\\t\\r\\n]", " ");
            if (name.isBlank()) name = ProcessHandle.of(Long.parseLong(vm.id())).flatMap(p -> p.info().command()).map(c -> Path.of(c).getFileName().toString()).orElse("Java program");
            text.append(vm.id()).append('\t').append(name).append('\n');
        }
        return text.toString();
    }

                                                                                            
    static void open(String pid, List<byte[]> answer) throws Exception {
        close();
        Path agent = Path.of(Attach.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolveSibling("agent.jar");
        if (!Files.exists(agent)) throw new IOException("agent.jar is missing. Install Jarscanner IDE again.");
        String secret = HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(10_000);
            VirtualMachine vm;
            try {
                vm = VirtualMachine.attach(pid);
            } catch (AttachNotSupportedException | IOException refused) {
                throw new IOException("This program can't be connected to. It may have ended, run as administrator, or forbid it.");
            }
            try {
                vm.loadAgent(agent.toString(), server.getLocalPort() + ";" + secret);
            } finally {
                vm.detach();
            }
            socket = server.accept();
        }
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 1 << 16));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 1 << 16));
        socket.setSoTimeout(120_000);
        if (!in.readUTF().equals(secret)) {
            close();
            throw new IOException("Another program answered instead of the one that was chosen.");
        }
        load(answer);
    }

    private static void load(List<byte[]> answer) throws IOException {
        out.writeByte('L');
        out.flush();
        int missing = in.readInt();
        Map<Integer, Map<String, Integer>> names = new TreeMap<>();
        Map<Integer, Map<String, byte[]>> loaders = new TreeMap<>();
        while (in.readBoolean()) {
            int id = in.readInt();
            names.computeIfAbsent(id, k -> new HashMap<>()).merge(in.readUTF(), 1, Integer::sum);
            String name = in.readUTF();
            byte[] data = in.readNBytes(in.readInt());
            loaders.computeIfAbsent(id, k -> new TreeMap<>()).put(name, data);
        }
        if (loaders.isEmpty()) throw new IOException("This program has no classes of its own that can be read.");
        keys.clear();
        Map<String, byte[]> files = new TreeMap<>();
        for (var e : loaders.entrySet()) {
                                                                              
            String label = names.get(e.getKey()).entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey().replaceAll("[^\\w.+ -]", "_");
            String jar = label;
            for (int i = 2; files.containsKey(jar + ".jar"); i++) jar = label + " " + i;
            String prefix = loaders.size() == 1 ? "" : jar + ".jar!/";
            Map<String, byte[]> classes = new TreeMap<>();
            e.getValue().forEach((name, data) -> {
                String path = name.replace('.', '/') + ".class";
                classes.put(path, data);
                keys.put(prefix + path, e.getKey() + ":" + name);
            });
            if (loaders.size() == 1) files = classes;
            else files.put(jar + ".jar", zip(classes));
        }
        answer.add(Main.bytes(Integer.toString(missing)));
        answer.add(zip(files));
    }

    static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (var e : files.entrySet()) {
                ZipEntry entry = new ZipEntry(e.getKey());
                if (e.getKey().endsWith(".jar")) {
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(e.getValue().length);
                    CRC32 sum = new CRC32();
                    sum.update(e.getValue());
                    entry.setCrc(sum.getValue());
                }
                zip.putNextEntry(entry);
                zip.write(e.getValue());
            }
        }
        return bytes.toByteArray();
    }

                                                         
    static void send(Map<String, byte[]> classes) throws IOException {
        if (socket == null) throw new IOException("No running program is connected.");
        for (String path : classes.keySet()) if (!keys.containsKey(path)) throw new IOException(path.substring(path.lastIndexOf('/') + 1) + " is new or was renamed. Java can only change classes that the program already loaded.");
        try {
            out.writeByte('R');
            out.writeInt(classes.size());
            for (var e : classes.entrySet()) {
                out.writeUTF(keys.get(e.getKey()));
                out.writeInt(e.getValue().length);
                out.write(e.getValue());
            }
            out.flush();
            String problem = new String(in.readNBytes(in.readInt()), StandardCharsets.UTF_8);
            if (!problem.isEmpty()) throw new Refused(problem);
        } catch (Refused refused) {
            throw refused;
        } catch (IOException ended) {
            close();
            throw new IOException("The program has ended.");
        }
    }

    private static final class Refused extends IOException {
        Refused(String message) { super(message); }
    }

    static void close() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
                                     
        }
        socket = null;
        keys.clear();
    }
}
