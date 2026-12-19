package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.eclipse.jdt.core.compiler.CategorizedProblem;
import org.eclipse.jdt.internal.compiler.ClassFile;
import org.eclipse.jdt.internal.compiler.CompilationResult;
import org.eclipse.jdt.internal.compiler.Compiler;
import org.eclipse.jdt.internal.compiler.DefaultErrorHandlingPolicies;
import org.eclipse.jdt.internal.compiler.ICompilerRequestor;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFileReader;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFormatException;
import org.eclipse.jdt.internal.compiler.env.ICompilationUnit;
import org.eclipse.jdt.internal.compiler.env.INameEnvironment;
import org.eclipse.jdt.internal.compiler.env.NameEnvironmentAnswer;
import org.eclipse.jdt.internal.compiler.impl.CompilerOptions;
import org.eclipse.jdt.internal.compiler.lookup.LookupEnvironment;
import org.eclipse.jdt.internal.compiler.lookup.ModuleBinding;
import org.eclipse.jdt.internal.compiler.problem.DefaultProblemFactory;

   
                                                                                                                 
                                                                                                              
                                                    
   
final class SourceCompiler {
                                                                                                                                     
    static void compile(ClassStore store, String release, List<String[]> sources, List<byte[]> answer) throws Exception {
        List<ICompilationUnit> units = new ArrayList<>();
        List<byte[]> originals = new ArrayList<>();
        Map<String, String> paths = new HashMap<>();
        int newest = 0;
        for (String[] source : sources) {
            String path = source[0];
            String name = path.substring(ClassStore.archiveOf(path).length(), path.length() - 6);
            for (String member : store.family(path)) {
                byte[] data = store.files.get(member);
                originals.add(data);
                if (data.length > 8) newest = Math.max(newest, ((data[6] & 255) << 8 | data[7] & 255) - 44);
            }
                                                                                                   
            byte[] main = store.files.get(path);
            if (main != null) name = ClassStore.nameOf(path, main);
            paths.put(name, path);
            units.add(new Unit(source[1], name));
        }
        if (newest == 0) {
            for (byte[] data : store.files.values()) {
                if (data.length > 8) newest = Math.max(newest, ((data[6] & 255) << 8 | data[7] & 255) - 44);
            }
        }
        int level = release.equals("auto") ? Math.max(8, Math.min(newest, 25)) : Integer.parseInt(release);

        Names names = new Names(store, sources.get(0)[0], paths.keySet());
        PhantomClasspath.Result phantoms =
            PhantomClasspath.infer(originals, name -> paths.containsKey(name) || names.find(name) != null);
        names.sources.addAll(phantoms.sourceBinaryNames());
        units.addAll(phantoms.units());

        StringBuilder problems = new StringBuilder();
        Map<String, byte[]> classes = new LinkedHashMap<>();
        ICompilerRequestor requestor = result -> collect(result, paths, problems, classes);
        new Compiler(names, DefaultErrorHandlingPolicies.proceedWithAllProblems(), new CompilerOptions(options(level)),
            requestor, new DefaultProblemFactory(Locale.ENGLISH)).compile(units.toArray(ICompilationUnit[]::new));

        answer.add(Main.bytes(problems.toString()));
        answer.add(Main.bytes(Integer.toString(phantoms.topLevelBinaryNames().size())));
        answer.add(Main.bytes(Integer.toString(level)));
        classes.forEach((path, data) -> {
            answer.add(Main.bytes(path));
            answer.add(data);
        });
    }

    private static void collect(CompilationResult result, Map<String, String> paths, StringBuilder problems,
            Map<String, byte[]> classes) {
        String file = new String(result.getFileName());
        String path = paths.get(file.substring(0, file.length() - 5));
        if (path == null) return;                                                     
        if (result.getProblems() != null) {
            for (CategorizedProblem problem : result.getProblems()) {
                if (problem == null) continue;
                if (!problem.isError() && problem.getCategoryID() != CategorizedProblem.CAT_POTENTIAL_PROGRAMMING_PROBLEM) continue;
                int line = Math.max(1, problem.getSourceLineNumber());
                int[] ends = result.getLineSeparatorPositions();
                int start = line > 1 && ends != null && line - 2 < ends.length ? ends[line - 2] + 1 : 0;
                int from = Math.max(1, problem.getSourceStart() - start + 1);
                int to = Math.max(from + 1, problem.getSourceEnd() - start + 2);
                problems.append(problem.isError() ? "error" : "warning").append('\t').append(path).append('\t').append(line)
                    .append('\t').append(from).append('\t').append(to).append('\t')
                    .append(problem.getMessage().replaceAll("[\\t\\r\\n]+", " ")).append('\n');
            }
        }
        if (result.hasErrors()) return;
        String folder = path.substring(0, path.lastIndexOf('/') + 1);
        for (ClassFile output : result.getClassFiles()) {
            char[][] name = output.getCompoundName();
            classes.put(folder + new String(name[name.length - 1]) + ".class", output.getBytes());
        }
    }

    private static Map<String, String> options(int level) {
        String version = level == 8 ? CompilerOptions.VERSION_1_8 : Integer.toString(level);
        Map<String, String> options = new HashMap<>();
        options.put(CompilerOptions.OPTION_Source, version);
        options.put(CompilerOptions.OPTION_Compliance, version);
        options.put(CompilerOptions.OPTION_TargetPlatform, version);
        options.put(CompilerOptions.OPTION_Process_Annotations, CompilerOptions.DISABLED);
        options.put(CompilerOptions.OPTION_LineNumberAttribute, CompilerOptions.GENERATE);
        options.put(CompilerOptions.OPTION_LocalVariableAttribute, CompilerOptions.GENERATE);
        options.put(CompilerOptions.OPTION_SourceFileAttribute, CompilerOptions.GENERATE);
        options.put(CompilerOptions.OPTION_MethodParametersAttribute, CompilerOptions.GENERATE);
        options.put(CompilerOptions.OPTION_PreserveUnusedLocal, CompilerOptions.PRESERVE);
        options.put(CompilerOptions.OPTION_MaxProblemPerUnit, "200");
        return options;
    }

    private record Unit(String code, String name) implements ICompilationUnit {
        @Override public char[] getContents() { return this.code.toCharArray(); }
        @Override public char[] getFileName() { return (this.name + ".java").toCharArray(); }
        @Override public char[] getMainTypeName() { return this.name.substring(this.name.lastIndexOf('/') + 1).toCharArray(); }
        @Override public ModuleBinding module(LookupEnvironment environment) { return environment.UnNamedModule; }

        @Override public char[][] getPackageName() {
            String[] parts = this.name.split("/");
            char[][] result = new char[parts.length - 1][];
            for (int i = 0; i < result.length; i++) result[i] = parts[i].toCharArray();
            return result;
        }
    }

    private static final class Names implements INameEnvironment {
        final Set<String> sources = new HashSet<>();
        private final ClassStore store;
        private final String near;
        private final Map<String, NameEnvironmentAnswer> cache = new HashMap<>();

        Names(ClassStore store, String near, Set<String> edited) {
            this.store = store;
            this.near = near;
            this.sources.addAll(edited);
        }

        NameEnvironmentAnswer find(String name) {
            if (name.isEmpty()) return null;
            if (this.cache.containsKey(name)) return this.cache.get(name);
            NameEnvironmentAnswer answer = null;
            byte[] data = this.store.findAnywhere(name, this.near);
            if (data != null) {
                try {
                    answer = new NameEnvironmentAnswer(new ClassFileReader(data, (name + ".class").toCharArray(), true), null);
                } catch (ClassFormatException damaged) {
                    answer = null;
                }
            }
            this.cache.put(name, answer);
            return answer;
        }

        @Override public NameEnvironmentAnswer findType(char[][] name) { return find(join(name)); }

        @Override public NameEnvironmentAnswer findType(char[] type, char[][] pack) {
            String folder = join(pack);
            return find(folder.isEmpty() ? new String(type) : folder + "/" + new String(type));
        }

        @Override public boolean isPackage(char[][] parent, char[] name) {
            String folder = join(parent);
            String candidate = folder.isEmpty() ? new String(name) : folder + "/" + new String(name);
            return !this.sources.contains(candidate) && find(candidate) == null;
        }

        @Override public void cleanup() {}

        private static String join(char[][] parts) {
            if (parts == null) return "";
            StringBuilder out = new StringBuilder();
            for (char[] part : parts) out.append(out.isEmpty() ? "" : "/").append(part);
            return out.toString();
        }
    }
}
