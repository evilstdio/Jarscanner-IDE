package org.jarscanner.ide;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

                                                                                         
final class Kotlin {
                                                                                                                          
    record Member(boolean method, String name, String jvmName, String desc, int params) {}

                                                                              
    String name;
    final List<Member> members = new ArrayList<>();
    private List<String> strings;

    static Kotlin read(ClassNode node) {
        if (node.visibleAnnotations == null) return null;
        for (AnnotationNode note : node.visibleAnnotations) {
            if (!note.desc.equals("Lkotlin/Metadata;") || note.values == null) continue;
            int kind = 1;
            List<?> data = List.of(), strings = List.of();
            for (int i = 0; i + 1 < note.values.size(); i += 2) {
                Object value = note.values.get(i + 1);
                if (note.values.get(i).equals("k") && value instanceof Integer k) kind = k;
                if (note.values.get(i).equals("d1") && value instanceof List<?> l) data = l;
                if (note.values.get(i).equals("d2") && value instanceof List<?> l) strings = l;
            }
            if (data.isEmpty() || kind == 3 || kind == 4) return null;
            try {
                Kotlin out = new Kotlin();
                out.parse(kind, data, strings);
                return out;
            } catch (RuntimeException damaged) {
                return null;
            }
        }
        return null;
    }

    private void parse(int kind, List<?> data, List<?> texts) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean first = true;
        for (Object part : data) {
            String text = (String) part;
                                                                                      
            if (first && (text.isEmpty() || text.charAt(0) != 0)) throw new IllegalArgumentException();
            for (int i = first ? 1 : 0; i < text.length(); i++) bytes.write(text.charAt(i));
            first = false;
        }
        Proto in = new Proto(bytes.toByteArray(), 0, bytes.size());
        this.strings = strings(in.message(), texts);
        int functions = kind == 1 ? 9 : 3, properties = kind == 1 ? 10 : 4;
        while (in.next()) {
            if (kind == 1 && in.field == 3) this.name = string((int) in.value).replace('.', '$');
            else if (in.field == functions && in.type == 2) function(in.sub());
            else if (in.field == properties && in.type == 2) property(in.sub());
        }
    }

    private String string(int at) { return this.strings.get(at); }

    private void function(Proto in) {
        String name = null;
        String[] jvm = null;
        int params = 0;
        while (in.next()) {
            if (in.field == 2) name = string((int) in.value);
                                                                                                                               
            if (in.field == 5 || in.field == 6 || in.field == 8) params++;
            if (in.field == 9 && (in.value >> 13 & 1) != 0) params++;
            if (in.field == 100 && in.type == 2) jvm = signature(in.sub());
        }
        if (name != null) this.members.add(new Member(true, name, jvm == null || jvm[0] == null ? name : jvm[0], jvm == null ? null : jvm[1], params));
    }

    private void property(Proto in) {
        String name = null;
        List<Object[]> found = new ArrayList<>();
        while (in.next()) {
            if (in.field == 2) name = string((int) in.value);
            if (in.field != 100 || in.type != 2) continue;
            Proto parts = in.sub();
            while (parts.next()) if (parts.type == 2) found.add(new Object[] {parts.field, signature(parts.sub())});
        }
        if (name == null || name.isEmpty()) return;
        String upper = name.startsWith("is") && name.length() > 2 && !Character.isLowerCase(name.charAt(2)) ? null : Character.toUpperCase(name.charAt(0)) + name.substring(1);
        for (Object[] part : found) {
            String[] jvm = (String[]) part[1];
            String wanted = switch ((int) part[0]) {
                case 1 -> name;
                case 3 -> upper == null ? name : "get" + upper;
                case 4 -> "set" + (upper == null ? name.substring(2) : upper);
                default -> null;
            };
            if (wanted != null) this.members.add(new Member((int) part[0] != 1, wanted, jvm[0] == null ? wanted : jvm[0], jvm[1], (int) part[0] == 3 ? 0 : 1));
        }
    }

    private String[] signature(Proto in) {
        String[] out = new String[2];
        while (in.next()) {
            if (in.field == 1) out[0] = string((int) in.value);
            if (in.field == 2) out[1] = string((int) in.value);
        }
        return out;
    }

                                 

    private static final String[] KNOWN = ("kotlin/Any kotlin/Nothing kotlin/Unit kotlin/Throwable kotlin/Number kotlin/Byte kotlin/Double kotlin/Float kotlin/Int kotlin/Long kotlin/Short kotlin/Boolean kotlin/Char "
        + "kotlin/CharSequence kotlin/String kotlin/Comparable kotlin/Enum kotlin/Array kotlin/ByteArray kotlin/DoubleArray kotlin/FloatArray kotlin/IntArray kotlin/LongArray kotlin/ShortArray kotlin/BooleanArray kotlin/CharArray "
        + "kotlin/Cloneable kotlin/Annotation kotlin/collections/Iterable kotlin/collections/MutableIterable kotlin/collections/Collection kotlin/collections/MutableCollection kotlin/collections/List kotlin/collections/MutableList "
        + "kotlin/collections/Set kotlin/collections/MutableSet kotlin/collections/Map kotlin/collections/MutableMap kotlin/collections/Map.Entry kotlin/collections/MutableMap.MutableEntry kotlin/collections/Iterator "
        + "kotlin/collections/MutableIterator kotlin/collections/ListIterator kotlin/collections/MutableListIterator").split(" ");

    private static List<String> strings(Proto table, List<?> texts) {
        List<String> out = new ArrayList<>();
        while (table.next()) {
            if (table.field != 1 || table.type != 2) continue;
            Proto record = table.sub();
            int range = 1, known = -1, operation = 0;
            String own = null;
            List<Integer> cut = new ArrayList<>(), swap = new ArrayList<>();
            while (record.next()) {
                switch (record.field) {
                    case 1 -> range = (int) record.value;
                    case 2 -> known = (int) record.value;
                    case 3 -> operation = (int) record.value;
                    case 4 -> record.ints(cut);
                    case 5 -> record.ints(swap);
                    case 6 -> own = new String(record.data, record.start, record.end - record.start, java.nio.charset.StandardCharsets.UTF_8);
                    default -> {}
                }
            }
            for (int i = 0; i < range && out.size() < 200_000; i++) {
                String text = own != null ? own : known >= 0 && known < KNOWN.length ? KNOWN[known] : out.size() < texts.size() ? (String) texts.get(out.size()) : "";
                if (cut.size() == 2 && cut.get(0) >= 0 && cut.get(0) <= cut.get(1) && cut.get(1) <= text.length()) text = text.substring(cut.get(0), cut.get(1));
                if (swap.size() == 2) text = text.replace((char) (int) swap.get(0), (char) (int) swap.get(1));
                if (operation == 2 && text.length() >= 2) text = text.substring(1, text.length() - 1);
                if (operation != 0) text = text.replace('$', '.');
                out.add(text);
            }
        }
                                                            
        for (int i = out.size(); i < texts.size(); i++) out.add((String) texts.get(i));
        return out;
    }

                                              
    private static final class Proto {
        final byte[] data;
        private int at;
        private final int limit;
        int field, type, start, end;
        long value;

        Proto(byte[] data, int from, int to) {
            this.data = data;
            this.at = from;
            this.limit = to;
        }

        private long number() {
            long out = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (this.at >= this.limit) throw new IllegalArgumentException();
                byte b = this.data[this.at++];
                out |= (long) (b & 127) << shift;
                if (b >= 0) return out;
            }
            throw new IllegalArgumentException();
        }

        private void skip(long length) {
            this.start = this.at;
            if (length < 0 || length > this.limit - this.at) throw new IllegalArgumentException();
            this.at += (int) length;
            this.end = this.at;
        }

        boolean next() {
            if (this.at >= this.limit) return false;
            long key = number();
            this.field = (int) (key >>> 3);
            this.type = (int) (key & 7);
            switch (this.type) {
                case 0 -> this.value = number();
                case 1 -> skip(8);
                case 2 -> skip(number());
                case 5 -> skip(4);
                default -> throw new IllegalArgumentException();
            }
            return true;
        }

        Proto sub() { return new Proto(this.data, this.start, this.end); }

                                                  
        Proto message() {
            skip(number());
            return sub();
        }

        void ints(List<Integer> out) {
            if (this.type == 0) {
                out.add((int) this.value);
                return;
            }
            Proto list = sub();
            while (list.at < list.limit) out.add((int) list.number());
        }
    }
}
