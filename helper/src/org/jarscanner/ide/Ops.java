package org.jarscanner.ide;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

                                                                                                            
final class Ops {
                                           
    static List<byte[]> run(ClassStore store, String name, List<byte[]> request) throws Exception {
        List<byte[]> answer = new ArrayList<>();
        Args a = new Args(request);
        switch (name) {
                                                      
            case "symbol" -> text(answer, lines(Xref.at(store.index(), a.text(1), a.text(2), a.number(3), a.text(4)).stream().map(Xref.Symbol::line).toList()));
            case "uses" -> text(answer, Xref.uses(store.index(), Xref.Symbol.of(a.text(1))).text.toString());
            case "declared" -> text(answer, Xref.declared(store.index(), Xref.Symbol.of(a.text(1))));
            case "outline" -> text(answer, Xref.outline(store.index(), a.text(1)));
            case "hierarchy" -> text(answer, Xref.hierarchy(store.index(), a.text(1)));
            case "classes" -> text(answer, Xref.classes(store.index(), a.text(1)));
            case "complete" -> text(answer, Xref.complete(store.index(), a.text(1)));
            case "members" -> text(answer, Xref.members(store.index(), a.text(1)));

                     
            case "rename" -> Renamer.apply(store.index(), Mapping.parse(a.text(2))).answer(a.text(1), answer);
            case "mapping.read" -> text(answer, Mapping.read(a.text(1)).toString());
            case "mapping.export" -> text(answer, Mapping.parse(a.text(2)).export(a.text(1)));

                        
            case "asm.check" -> text(answer, Assembler.assemble(store.index(), a.text(1), a.text(2)).problems());
            case "asm.state" -> text(answer, Assembler.state(store.index(), a.text(2), a.number(3)));
            case "java2asm" -> Snippet.compile(store, a.text(1), a.text(2), a.text(3)).forEach(part -> text(answer, part));
            case "asm.build" -> {
                Assembler.Result result = Assembler.assemble(store.index(), a.text(2), a.text(3));
                if (result.problems().contains("error\t")) throw new IllegalArgumentException("Fix the mistakes in this bytecode first.");
                Changes changes = new Changes();
                for (Map.Entry<String, byte[]> e : result.classes().entrySet()) {
                    if (!java.util.Arrays.equals(store.files.get(e.getKey()), e.getValue())) changes.files.put(e.getKey(), e.getValue());
                }
                changes.note = "Assembled " + a.text(2).substring(a.text(2).lastIndexOf('/') + 1);
                changes.answer(a.text(1), answer);
            }

                           
            case "tools" -> text(answer, Transforms.list());
            case "clean" -> Transforms.run(store, words(a.text(2)), a.number(3), a.lines(4), 600).answer(a.text(1), answer);
            case "clean.preview" -> {
                                                                             
                String path = a.text(2), view = a.text(1);
                Changes changes = Transforms.run(store, words(a.text(3)), a.number(4), store.family(path), 30);
                ClassStore after = changes.appliedTo(store);
                String now = changes.names.name(ClassStore.nameOf(path, store.get(path)));
                Index.Type type = after.index().own.get(now);
                text(answer, view(store, view, path));
                text(answer, type == null ? "" : view(after, view, type.path));
                text(answer, changes.note);
            }
            case "repair" -> {
                store.index();
                Changes changes = new Changes();
                store.repaired.keySet().forEach(path -> changes.files.put(path, store.files.get(path)));
                changes.note = changes.files.isEmpty() ? "No class needs a repair" : Changes.count(changes.files.size(), "class") + " repaired";
                changes.answer(a.text(1), answer);
            }
            case "names" -> text(answer, Names.generate(store.index(), Names.Rules.parse(a.text(1))).toString());

                              
            case "find.numbers" -> text(answer, Find.numbers(store, a.text(1)).text.toString());
            case "find.code" -> text(answer, Find.instructions(store, a.text(1), a.text(2).equals("true")).text.toString());
            case "summary" -> text(answer, Find.summary(store));
            case "structure" -> text(answer, Structure.text(store.original(a.text(1))));
            case "similar" -> {
                ClassStore second = new ClassStore();
                for (int i = 2; i + 1 < request.size(); i += 2) second.put(Main.text(request, i), request.get(i + 1));
                second.index();
                store.index();
                text(answer, Similar.compare(store, second, a.number(1)));
            }

                       
            case "dex.read" -> Dex.read(request.get(1)).forEach((path, data) -> {
                answer.add(Main.bytes(path));
                answer.add(data);
            });
            case "dex.write" -> {
                Map<String, byte[]> changed = new java.util.TreeMap<>();
                for (int i = 2; i + 1 < request.size(); i += 2) changed.put(a.text(i), request.get(i + 1));
                answer.add(Dex.write(request.get(1), changed));
            }
                                
            case "attach.list" -> text(answer, Attach.list());
            case "attach.open" -> Attach.open(a.text(1), answer);
            case "attach.send" -> {
                Map<String, byte[]> changed = new java.util.TreeMap<>();
                for (int i = 1; i + 1 < request.size(); i += 2) changed.put(a.text(i), request.get(i + 1));
                Attach.send(changed);
            }
            case "attach.close" -> Attach.close();
            case "axml" -> text(answer, Axml.text(request.get(1)));
            default -> {
                return null;
            }
        }
        return answer;
    }

    private static List<String> words(String text) {
        return text.isBlank() ? Transforms.all() : List.of(text.strip().split("\\s+"));
    }

    private static String view(ClassStore store, String view, String path) throws Exception {
        return view.equals("Bytecode") ? Bytecode.print(store, path).text() : Decompilers.run(store, view, path).source();
    }

    record Args(List<byte[]> request) {
        String text(int at) { return at < this.request.size() ? Main.text(this.request, at) : ""; }
        List<String> lines(int at) { return text(at).lines().filter(l -> !l.isBlank()).toList(); }
        int number(int at) { return Integer.parseInt(text(at).strip()); }
    }

    static void text(List<byte[]> answer, String text) { answer.add(Main.bytes(text)); }

    static String lines(List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (String line : lines) out.append(line).append('\n');
        return out.toString();
    }
}
