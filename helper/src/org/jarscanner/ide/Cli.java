package org.jarscanner.ide;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.tree.*;

                                                                               
public final class Cli {
    private static final String HELP = """
        Jarscanner IDE command line. The opened file is only read, never run.

          summary      <file>                         what is inside
          classes      <file> [text]                  list classes
          decompile    <file> [class] [-o path]       Java source of one class, or of all into a folder
          bytecode     <file> [class] [-o path]       bytecode of one class, or of all into a folder
          assemble     <file> <class> <text file>     put edited bytecode back
          strings      <file> [text]                  text constants and where they are
          numbers      <file> <number>                1337, 0x1F, 10..20 or ">= 5"
          code         <file> <instruction> [...]     find instructions that follow each other (--regex for patterns)
          usages       <file> <name>                  where a class, method or field is used
          deobfuscate  <file>                         clean up the code (--tools, --passes)
          rename       <file> <mapping file>          use the names from a mapping file
          autorename   <file>                         give readable names to obfuscated things (--rules)
          repair       <file>                         repair classes that were damaged on purpose
          compare      <file> <other file>            find classes that are alike
          script       <file> <script.java>           run your own script on the file
          tools                                       list the cleaning tools
          mcp                                         let an AI assistant use these tools over MCP

          -o <path>            where to write the result, needed by commands that edit
          --engine <name>      Vineflower, CFR or Procyon
          --tools <names>      cleaning tools to use, separated by commas
          --passes <number>    how often to repeat them at most
          --rules <rules>      such as "only=com/example/*;classes=false"
          --names <file>       also write the new names as a mapping file
          --format <name>      Tiny v2, Tiny v1, SRG, TSRG, ProGuard or Enigma
          --overwrite          allow replacing a file that exists
        """;
    private static final Set<String> VALUES = Set.of("-o", "--engine", "--names", "--format", "--tools", "--passes", "--rules");

    private final List<String> args = new ArrayList<>();
    private final Map<String, String> options = new HashMap<>();

    public static void main(String[] args) throws InterruptedException {
        PrintStream out = System.out;
                                                                  
        System.setOut(System.err);
        int[] code = {0};
        Thread worker = new Thread(null, () -> {
            try {
                new Cli().run(args, out);
            } catch (java.nio.file.NoSuchFileException error) {
                System.err.println("There is no file " + error.getMessage() + ".");
                code[0] = 1;
            } catch (Throwable error) {
                System.err.println(Main.message(error));
                code[0] = 1;
            }
        }, "work", 256L << 20);
        worker.start();
        worker.join();
        out.flush();
        System.exit(code[0]);
    }

    private void run(String[] given, PrintStream out) throws Exception {
        for (int i = 0; i < given.length; i++) {
            String arg = given[i];
            if (arg.equals("--overwrite") || arg.equals("--regex")) this.options.put(arg, "true");
            else if (VALUES.contains(arg)) {
                if (++i == given.length) throw new IllegalArgumentException(arg + " needs a value.");
                this.options.put(arg, given[i]);
            } else if (arg.startsWith("--") && !arg.equals("--help")) throw new IllegalArgumentException("Unknown option " + arg + ". Try: help");
            else this.args.add(arg);
        }
        String command = this.args.isEmpty() ? "help" : this.args.remove(0);
        switch (command) {
            case "help", "--help", "-h" -> out.print(HELP);
            case "mcp" -> Mcp.serve(out);
            case "tools" -> Transforms.list().lines().map(line -> line.split("\t")).forEach(p -> out.printf("%-24s %s%n", p[0], p[2]));
            default -> {
                if (!HELP.contains("\n  " + command + " ")) throw new IllegalArgumentException("Unknown command " + command + ". Try: help");
                work(command, new Jar(Path.of(need(0, "a JAR file"))), out);
            }
        }
    }

    private void work(String command, Jar jar, PrintStream out) throws Exception {
        switch (command) {
            case "summary" -> out.print(jar.ask("summary"));
            case "classes" -> jar.classes().stream().filter(c -> this.args.size() < 2 || c.contains(this.args.get(1))).forEach(out::println);
            case "decompile", "bytecode" -> {
                String view = command.equals("bytecode") ? "Bytecode" : this.options.getOrDefault("--engine", "Vineflower");
                if (this.args.size() < 2) all(jar, view, out);
                else if (this.options.containsKey("-o")) Files.writeString(target(), view(jar, view, this.args.get(1)));
                else out.println(view(jar, view, this.args.get(1)));
            }
            case "strings" -> strings(jar, this.args.size() > 1 ? this.args.get(1) : "").forEach(out::println);
            case "numbers" -> hits(jar.ask("find.numbers", need(1, "a number"))).forEach(out::println);
            case "code" -> {
                need(1, "an instruction");
                hits(jar.ask("find.code", String.join("\n", this.args.subList(1, this.args.size())), Boolean.toString(this.options.containsKey("--regex")))).forEach(out::println);
            }
            case "usages" -> usages(jar, need(1, "a name")).forEach(out::println);
            case "compare" -> {
                List<byte[]> request = new ArrayList<>(List.of(Main.bytes("similar"), Main.bytes("50")));
                new Jar(Path.of(need(1, "a second JAR file"))).store.files.forEach((path, data) -> {
                    request.add(Main.bytes(path));
                    request.add(data);
                });
                out.print(Main.text(Ops.run(jar.store, "similar", request), 0));
            }
            default -> {
                Path target = target();
                String note = switch (command) {
                    case "assemble" -> assemble(jar, need(1, "a class"), Files.readString(Path.of(need(2, "a text file"))));
                    case "deobfuscate" -> jar.edit("clean", this.options.getOrDefault("--tools", "").replace(',', ' '), this.options.getOrDefault("--passes", "5"), "");
                    case "rename" -> jar.edit("rename", jar.ask("mapping.read", Files.readString(Path.of(need(1, "a mapping file")))));
                    case "autorename" -> jar.edit("rename", jar.ask("names", this.options.getOrDefault("--rules", "").replace(';', '\n')));
                    case "repair" -> jar.edit("repair");
                    default -> jar.take(Runner.run(jar, Files.readString(Path.of(need(1, "a script")))));
                };
                jar.save(target);
                if (this.options.containsKey("--names")) Files.writeString(fresh(this.options.get("--names")), jar.ask("mapping.export", this.options.getOrDefault("--format", "Tiny v2"), jar.names));
                if (!note.isBlank()) out.println(note.strip());
                out.println("Saved " + target);
            }
        }
    }

    static String assemble(Jar jar, String type, String text) throws Exception {
        String path = jar.path(type);
        StringBuilder wrong = new StringBuilder();
        jar.ask("asm.check", path, text).lines().map(line -> line.split("\t", 5)).filter(p -> p[0].equals("error"))
            .forEach(p -> wrong.append("Line ").append(p[1]).append(": ").append(p[4]).append('\n'));
        if (!wrong.isEmpty()) throw new IllegalArgumentException(wrong.toString().strip());
        return jar.edit("asm.build", path, text);
    }

    static String view(Jar jar, String view, String type) throws Exception {
        String path = jar.path(type);
        return view.equals("Bytecode") ? Bytecode.print(jar.store, path).text() : Decompilers.run(jar.store, view, path).source();
    }

    private void all(Jar jar, String view, PrintStream out) throws Exception {
        if (!this.options.containsKey("-o")) throw new IllegalArgumentException("Name a class, or a folder for all of them with -o.");
        Path folder = Path.of(this.options.get("-o")).toAbsolutePath().normalize();
        int failed = 0, done = 0;
        for (String path : jar.classes()) {
                                                                                                     
            String name = path.substring(0, path.length() - 6).replace("!/", "/").replaceAll("[\\\\:*?\"<>|\\x00-\\x1f]", "_").replaceAll("(^|/)\\.+(?=/|$)", "$1_").replaceAll("^/+", "");
            Path file = folder.resolve(name + (view.equals("Bytecode") ? ".jasm" : ".java")).normalize();
            if (!file.startsWith(folder)) continue;
            if (Files.exists(file) && !this.options.containsKey("--overwrite")) throw new IOException(file + " exists. Add --overwrite to replace it.");
            try {
                String text = view(jar, view, path);
                Files.createDirectories(file.getParent());
                Files.writeString(file, text);
                done++;
            } catch (Exception | StackOverflowError error) {
                failed++;
                System.err.println(path + ": " + Main.message(error));
            }
        }
        out.println(Changes.count(done, "file") + " written to " + folder + (failed == 0 ? "" : ", " + failed + " failed"));
    }

    static List<String> strings(Jar jar, String wanted) {
        String low = wanted.toLowerCase();
        Map<String, Set<String>> found = new TreeMap<>();
        Code.walk(jar.store, new Code.Visitor() {
            private void add(Object value, String shown) {
                if (value instanceof String s && s.toLowerCase().contains(low)) found.computeIfAbsent(s, k -> new TreeSet<>()).add(shown);
            }

            @Override public void type(String shown, String path, ClassNode node) { for (FieldNode f : node.fields) add(f.value, shown); }

            @Override public void insn(String shown, ClassNode node, MethodNode method, AbstractInsnNode insn, int number) {
                if (insn instanceof LdcInsnNode l) add(l.cst, shown);
                if (insn instanceof InvokeDynamicInsnNode d) for (Object arg : d.bsmArgs) add(arg, shown);
            }
        });
        return found.entrySet().stream().map(e -> Asm.quote(e.getKey()) + "  " + String.join(", ", e.getValue())).toList();
    }

                                                     
    static List<String> hits(String text) {
        return text.lines().map(line -> line.split("\t", 4)).map(p -> p.length < 4 ? String.join("  ", p) : p[0] + "  " + p[3]).toList();
    }

    static List<String> usages(Jar jar, String name) throws Exception {
        Set<String> out = new LinkedHashSet<>();
        List<String> symbols = new ArrayList<>();
        for (String type : jar.store.index().own.keySet()) {
            if (type.substring(Math.max(type.lastIndexOf('/'), type.lastIndexOf('$')) + 1).equals(name) || Main.dotted(type).equals(name)) symbols.add(new Xref.Symbol("class", type, "", "").line());
        }
        for (String line : jar.ask("members", name).lines().toList()) {
            String symbol = line.substring(0, line.lastIndexOf('\t'));
            if (Xref.Symbol.of(symbol).name().equals(name)) symbols.add(symbol);
        }
        for (String symbol : symbols) {
            out.add("# " + symbol.replace('\t', ' ').strip());
            out.addAll(hits(jar.ask("uses", symbol)));
        }
        if (out.isEmpty()) throw new IllegalArgumentException("Nothing in this file is called " + name + ".");
        return List.copyOf(out);
    }

    private String need(int at, String what) {
        if (at >= this.args.size()) throw new IllegalArgumentException("This command needs " + what + ". Try: help");
        return this.args.get(at);
    }

    private Path target() throws IOException {
        if (!this.options.containsKey("-o")) throw new IllegalArgumentException("Say where to write the result with -o.");
        return fresh(this.options.get("-o"));
    }

    private Path fresh(String name) throws IOException {
        Path path = Path.of(name);
        if (Files.exists(path) && !this.options.containsKey("--overwrite")) throw new IOException(name + " exists. Add --overwrite to replace it.");
        return path;
    }
}
