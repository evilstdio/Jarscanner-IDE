package org.jarscanner.ide;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

                                                                          
final class Changes {
    final Map<String, byte[]> files = new TreeMap<>();
    Mapping names = new Mapping();
    String note = "";

                                                                                                                             
    void answer(String namesSoFar, List<byte[]> answer) {
        answer.add(Main.bytes(this.note));
        StringBuilder table = new StringBuilder();
        this.names.classes.forEach((a, b) -> table.append(a).append('\t').append(b).append('\n'));
        answer.add(Main.bytes(table.toString()));
        answer.add(Main.bytes(this.names.isEmpty() ? namesSoFar : Mapping.parse(namesSoFar).then(this.names).toString()));
        this.files.forEach((path, data) -> {
            answer.add(Main.bytes(path));
            answer.add(data == null ? new byte[0] : data);
        });
    }

                                                
    ClassStore appliedTo(ClassStore store) {
        ClassStore next = store.copy();
        this.files.forEach((path, data) -> {
            if (data == null) next.remove(path);
        });
        this.files.forEach((path, data) -> {
            if (data != null) next.put(path, data);
        });
        return next;
    }

    void then(Changes next) {
        this.files.putAll(next.files);
        this.names = this.names.then(next.names);
    }

    static String count(int n, String word) {
        return String.format(java.util.Locale.ENGLISH, "%,d %s%s", n, word, n == 1 ? "" : word.endsWith("s") ? "es" : "s");
    }
}
