package org.jarscanner.ide;

import java.util.List;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.Interpreter;
import org.objectweb.asm.tree.analysis.Value;

                                                                                                                 
final class Values extends Interpreter<Values.V> implements Opcodes {
    static final Object NULL = new Object() {
        @Override public String toString() { return "null"; }
    };

                                                                                                                          
    record V(Type type, Object constant) implements Value {
        @Override public int getSize() { return this.type != null && (this.type.getSort() == Type.LONG || this.type.getSort() == Type.DOUBLE) ? 2 : 1; }

        char kind() {
            if (this.type == null) return '-';
            return switch (this.type.getSort()) {
                case Type.BOOLEAN, Type.CHAR, Type.BYTE, Type.SHORT, Type.INT -> 'I';
                case Type.LONG -> 'J';
                case Type.FLOAT -> 'F';
                case Type.DOUBLE -> 'D';
                case Type.VOID -> 'R';
                default -> 'A';
            };
        }

        @Override public String toString() {
            if (this.type == null) return "-";
            if (this.type == UNKNOWN) return "Object";
            String name = this.type.getSort() == Type.VOID ? "return address" : this.type.getClassName().replaceAll("^java\\.lang\\.", "");
            return this.constant == null ? name : this.constant == NULL ? "null" : name + " " + Asm.constant(this.constant);
        }
    }

    private static final Type OBJECT = Type.getObjectType("java/lang/Object");
    private static final Type STRING = Type.getObjectType("java/lang/String");
                                                                             
    private static final Type UNKNOWN = Type.getObjectType("?");
    private static final V NONE = new V(null, null);
    private final Index index;
    private final boolean check;

    Values(Index index, boolean check) {
        super(ASM9);
        this.index = index;
        this.check = check;
    }

    private static V of(Type type) { return new V(type, null); }

    static V constant(Object value) {
        return new V(switch (value) {
            case Integer i -> Type.INT_TYPE;
            case Long l -> Type.LONG_TYPE;
            case Float f -> Type.FLOAT_TYPE;
            case Double d -> Type.DOUBLE_TYPE;
            case String s -> STRING;
            case Type t -> Type.getObjectType(t.getSort() == Type.METHOD ? "java/lang/invoke/MethodType" : "java/lang/Class");
            case Handle h -> Type.getObjectType("java/lang/invoke/MethodHandle");
            default -> OBJECT;
        }, value);
    }

    @Override public V newValue(Type type) {
        return type == null ? NONE : type == Type.VOID_TYPE ? null : of(type);
    }

                       

    private static String name(char kind) {
        return switch (kind) {
            case 'I' -> "an int";
            case 'J' -> "a long";
            case 'F' -> "a float";
            case 'D' -> "a double";
            case 'A' -> "an object";
            default -> "nothing";
        };
    }

    private void need(AbstractInsnNode insn, V value, char kind) throws AnalyzerException {
        if (this.check && value.kind() != kind) throw new AnalyzerException(insn, "Expected " + name(kind) + " here, but found " + (value.type == null ? "nothing usable" : value) + ".");
    }

    private void fits(AbstractInsnNode insn, V value, Type wanted, String place) throws AnalyzerException {
        if (!this.check) return;
        char kind = of(wanted).kind();
        if (value.kind() != kind) throw new AnalyzerException(insn, place + " needs " + wanted.getClassName() + ", but found " + (value.type == null ? "nothing usable" : value) + ".");
        if (kind != 'A' || value.constant == NULL) return;
        boolean wrong = wanted.getSort() == Type.ARRAY && value.type.getSort() == Type.ARRAY && wanted.getDimensions() == value.type.getDimensions() && of(wanted.getElementType()).kind() != of(value.type.getElementType()).kind();
        if (wanted.getSort() == Type.OBJECT && value.type.getSort() == Type.OBJECT) {
            Index.Type to = this.index.get(wanted.getInternalName());
            Index.Type from = this.index.get(value.type.getInternalName());
                                                                           
            if (to != null && from != null && (to.access & ACC_INTERFACE) == 0 && (from.access & ACC_INTERFACE) == 0 && !this.index.extendsType(from.name, to.name)) {
                this.index.ancestors(from);
                wrong = from.missing == null;
            }
        }
        if (wrong) throw new AnalyzerException(insn, place + " needs " + wanted.getClassName() + ", but found " + value.type.getClassName() + ".");
    }

                             

    @Override public V newOperation(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == ACONST_NULL) return new V(OBJECT, NULL);
        Object constant = number(insn);
        if (constant != null) return constant(constant);
        return switch (insn) {
            case LdcInsnNode l -> l.cst instanceof ConstantDynamic c ? of(Type.getType(c.getDescriptor())) : constant(l.cst);
            case FieldInsnNode f -> of(Type.getType(f.desc));
            case TypeInsnNode t -> of(Type.getObjectType(t.desc));
            default -> of(Type.VOID_TYPE);
        };
    }

                                                     
    static Object number(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op >= ICONST_M1 && op <= ICONST_5) return op - ICONST_0;
        if (op == LCONST_0 || op == LCONST_1) return (long) (op - LCONST_0);
        if (op >= FCONST_0 && op <= FCONST_2) return (float) (op - FCONST_0);
        if (op == DCONST_0 || op == DCONST_1) return (double) (op - DCONST_0);
        if (op == BIPUSH || op == SIPUSH) return ((IntInsnNode) insn).operand;
        return insn instanceof LdcInsnNode l && l.cst instanceof Number ? l.cst : null;
    }

    @Override public V copyOperation(AbstractInsnNode insn, V value) throws AnalyzerException {
        int op = insn.getOpcode();
        if (op == ILOAD || op == ISTORE) need(insn, value, 'I');
        else if (op == LLOAD || op == LSTORE) need(insn, value, 'J');
        else if (op == FLOAD || op == FSTORE) need(insn, value, 'F');
        else if (op == DLOAD || op == DSTORE) need(insn, value, 'D');
        else if (op == ALOAD || (op == ASTORE && value.kind() != 'R')) need(insn, value, 'A');
        return value;
    }

    @Override public V unaryOperation(AbstractInsnNode insn, V value) throws AnalyzerException {
        int op = insn.getOpcode();
        char in = "IJFD".charAt(0);
        if (op >= INEG && op <= DNEG) in = "IJFD".charAt(op - INEG);
        else if (op >= L2I && op <= L2D) in = 'J';
        else if (op >= F2I && op <= F2D) in = 'F';
        else if (op >= D2I && op <= D2F) in = 'D';
        else if (op >= GETFIELD && op <= INSTANCEOF && op != NEWARRAY && op != ANEWARRAY || op == IFNULL || op == IFNONNULL || op == ARETURN || op == MONITORENTER || op == MONITOREXIT) in = 'A';
        else if (op == LRETURN) in = 'J';
        else if (op == FRETURN) in = 'F';
        else if (op == DRETURN) in = 'D';
        else if (op == PUTSTATIC) in = 0;
        if (in != 0) need(insn, value, in);
        switch (op) {
            case PUTSTATIC:
                fits(insn, value, Type.getType(((FieldInsnNode) insn).desc), "This field");
                return null;
            case GETFIELD:
                fits(insn, value, Type.getObjectType(((FieldInsnNode) insn).owner), "This field");
                return of(Type.getType(((FieldInsnNode) insn).desc));
            case NEWARRAY: return of(Type.getType("[" + "ZCFDBSIJ".charAt(Math.floorMod(((IntInsnNode) insn).operand - 4, 8))));
            case ANEWARRAY: return of(Type.getType("[" + Type.getObjectType(((TypeInsnNode) insn).desc).getDescriptor()));
            case ARRAYLENGTH:
                if (this.check && value.constant != NULL && value.type != null && value.type.getSort() != Type.ARRAY && !value.type.equals(OBJECT)) throw new AnalyzerException(insn, "Expected an array here, but found " + value + ".");
                return of(Type.INT_TYPE);
            case INSTANCEOF: return of(Type.BOOLEAN_TYPE);
            case CHECKCAST: return value.constant != null ? value : of(Type.getObjectType(((TypeInsnNode) insn).desc));
            default:
        }
        Type out = op == IINC ? Type.INT_TYPE : op >= INEG && op <= DNEG ? value.type : switch (op) {
            case I2L, F2L, D2L -> Type.LONG_TYPE;
            case I2F, L2F, D2F -> Type.FLOAT_TYPE;
            case I2D, L2D, F2D -> Type.DOUBLE_TYPE;
            case L2I, F2I, D2I -> Type.INT_TYPE;
            case I2B -> Type.BYTE_TYPE;
            case I2C -> Type.CHAR_TYPE;
            case I2S -> Type.SHORT_TYPE;
            default -> null;
        };
        if (out == null) return null;
        Object folded = value.constant instanceof Number n ? unary(insn, n) : null;
        return folded != null ? constant(folded) : of(out);
    }

    static Object unary(AbstractInsnNode insn, Number n) {
        return switch (insn.getOpcode()) {
            case IINC -> n.intValue() + ((IincInsnNode) insn).incr;
            case INEG -> -n.intValue();
            case LNEG -> -n.longValue();
            case FNEG -> -n.floatValue();
            case DNEG -> -n.doubleValue();
            case I2L, F2L, D2L -> n.longValue();
            case I2F, L2F, D2F -> n.floatValue();
            case I2D, L2D, F2D -> n.doubleValue();
            case L2I, F2I, D2I -> n.intValue();
            case I2B -> (int) (byte) n.intValue();
            case I2C -> (int) (char) n.intValue();
            case I2S -> (int) (short) n.intValue();
            default -> null;
        };
    }

    @Override public V binaryOperation(AbstractInsnNode insn, V a, V b) throws AnalyzerException {
        int op = insn.getOpcode();
        if (op >= IALOAD && op <= SALOAD) {
            need(insn, a, 'A');
            need(insn, b, 'I');
            if (op == AALOAD) return a.constant != NULL && a.type != null && a.type.getSort() == Type.ARRAY ? of(Type.getType(a.type.getDescriptor().substring(1))) : of(OBJECT);
            return of(switch (op) {
                case LALOAD -> Type.LONG_TYPE;
                case FALOAD -> Type.FLOAT_TYPE;
                case DALOAD -> Type.DOUBLE_TYPE;
                default -> Type.INT_TYPE;
            });
        }
        if (op == PUTFIELD) {
            FieldInsnNode f = (FieldInsnNode) insn;
            fits(insn, a, Type.getObjectType(f.owner), "This field");
            fits(insn, b, Type.getType(f.desc), "This field");
            return null;
        }
        if (op >= IF_ICMPEQ && op <= IF_ICMPLE) {
            need(insn, a, 'I');
            need(insn, b, 'I');
            return null;
        }
        if (op == IF_ACMPEQ || op == IF_ACMPNE) {
            need(insn, a, 'A');
            need(insn, b, 'A');
            return null;
        }
        boolean compare = op >= LCMP && op <= DCMPG;
        boolean shift = op >= ISHL && op <= LUSHR;
        char kind = compare ? op == LCMP ? 'J' : op <= FCMPG ? 'F' : 'D' : op >= ISHL ? (op - ISHL) % 2 == 0 ? 'I' : 'J' : "IJFD".charAt((op - IADD) % 4);
        need(insn, a, kind);
        need(insn, b, shift ? 'I' : kind);
        Object folded = a.constant instanceof Number x && b.constant instanceof Number y ? binary(op, x, y) : null;
        return folded != null ? constant(folded) : of(compare ? Type.INT_TYPE : Type.getType(String.valueOf(kind)));
    }

                                                                                
    static Object binary(int op, Number x, Number y) {
        int a = x.intValue(), b = y.intValue();
        long l = x.longValue(), m = y.longValue();
        float f = x.floatValue(), g = y.floatValue();
        double d = x.doubleValue(), e = y.doubleValue();
        return switch (op) {
            case IADD -> a + b;
            case LADD -> l + m;
            case FADD -> f + g;
            case DADD -> d + e;
            case ISUB -> a - b;
            case LSUB -> l - m;
            case FSUB -> f - g;
            case DSUB -> d - e;
            case IMUL -> a * b;
            case LMUL -> l * m;
            case FMUL -> f * g;
            case DMUL -> d * e;
            case IDIV -> b == 0 ? null : (Object) (a / b);
            case LDIV -> m == 0 ? null : (Object) (l / m);
            case FDIV -> f / g;
            case DDIV -> d / e;
            case IREM -> b == 0 ? null : (Object) (a % b);
            case LREM -> m == 0 ? null : (Object) (l % m);
            case FREM -> f % g;
            case DREM -> d % e;
            case ISHL -> a << b;
            case LSHL -> l << b;
            case ISHR -> a >> b;
            case LSHR -> l >> b;
            case IUSHR -> a >>> b;
            case LUSHR -> l >>> b;
            case IAND -> a & b;
            case LAND -> l & m;
            case IOR -> a | b;
            case LOR -> l | m;
            case IXOR -> a ^ b;
            case LXOR -> l ^ m;
            case LCMP -> Long.compare(l, m);
            case FCMPL, FCMPG -> Float.isNaN(f) || Float.isNaN(g) ? op == FCMPL ? -1 : 1 : f < g ? -1 : f > g ? 1 : 0;
            case DCMPL, DCMPG -> Double.isNaN(d) || Double.isNaN(e) ? op == DCMPL ? -1 : 1 : d < e ? -1 : d > e ? 1 : 0;
            default -> null;
        };
    }

                                                             
    static Boolean jump(int op, Object a, Object b) {
        if (op == GOTO) return true;
        if (op == IFNULL || op == IFNONNULL) return a == null ? null : (Boolean) ((a == NULL) == (op == IFNULL));
        if (!(a instanceof Integer x)) return null;
        int y = 0;
        int base = op;
        if (op >= IF_ICMPEQ && op <= IF_ICMPLE) {
            if (!(b instanceof Integer other)) return null;
            y = other;
            base = op - IF_ICMPEQ + IFEQ;
        }
        return switch (base) {
            case IFEQ -> x == y;
            case IFNE -> x != y;
            case IFLT -> x < y;
            case IFGE -> x >= y;
            case IFGT -> x > y;
            case IFLE -> x <= y;
            default -> null;
        };
    }

    @Override public V ternaryOperation(AbstractInsnNode insn, V array, V position, V value) throws AnalyzerException {
        need(insn, array, 'A');
        need(insn, position, 'I');
        need(insn, value, switch (insn.getOpcode()) {
            case LASTORE -> 'J';
            case FASTORE -> 'F';
            case DASTORE -> 'D';
            case AASTORE -> 'A';
            default -> 'I';
        });
        return null;
    }

    @Override public V naryOperation(AbstractInsnNode insn, List<? extends V> values) throws AnalyzerException {
        if (insn instanceof MultiANewArrayInsnNode a) {
            for (V v : values) need(insn, v, 'I');
            return of(Type.getType(a.desc));
        }
        String desc = insn instanceof MethodInsnNode m ? m.desc : ((InvokeDynamicInsnNode) insn).desc;
        Type[] args = Type.getArgumentTypes(desc);
        int first = values.size() - args.length;
        if (first > 0) fits(insn, values.get(0), Type.getObjectType(((MethodInsnNode) insn).owner), "This call");
        for (int i = 0; i < args.length; i++) fits(insn, values.get(first + i), args[i], "Argument " + (i + 1));
        Type back = Type.getReturnType(desc);
        if (back == Type.VOID_TYPE) return null;
        if (insn instanceof MethodInsnNode m && known(values)) {
            Object result = Pure.call(m, values.stream().map(v -> v.constant()).toList());
            if (result != null) return constant(result);
        }
        return of(back);
    }

    @Override public void returnOperation(AbstractInsnNode insn, V value, V expected) throws AnalyzerException {
        if (expected == null) {
            if (this.check) throw new AnalyzerException(insn, "This method returns nothing. Use RETURN.");
            return;
        }
        fits(insn, value, expected.type, "This method's result");
    }

    @Override public V merge(V a, V b) {
        if (a.equals(b)) return a;
        char kind = a.kind();
        if (kind != b.kind() || kind == '-' || kind == 'R') return kind == 'R' && b.kind() == 'R' ? a : NONE;
        if (kind != 'A') {
            Type type = a.type.equals(b.type) ? a.type : Type.INT_TYPE;
            return a.constant == null && type.equals(a.type) ? a : of(type);
        }
        if (b.constant == NULL) return a.constant == null ? a : of(a.constant == NULL ? OBJECT : a.type);
        if (a.constant == NULL) return of(b.type);
        Type type = common(this.index, a.type, b.type);
        return a.constant == null && type.equals(a.type) ? a : of(type);
    }

    static Type common(Index index, Type a, Type b) {
        if (a.equals(b)) return a;
        if (a.getSort() != Type.OBJECT || b.getSort() != Type.OBJECT) return OBJECT;
        if (!known(index, a.getInternalName()) || !known(index, b.getInternalName())) return UNKNOWN;
        return Type.getObjectType(common(index, a.getInternalName(), b.getInternalName()));
    }

    static boolean known(Index index, String name) {
        Index.Type type = index.get(name);
        if (type == null) return false;
        index.ancestors(type);
        return type.missing == null;
    }

    static String common(Index index, String a, String b) {
        if (index.extendsType(a, b)) return b;
        if (index.extendsType(b, a)) return a;
        Index.Type type = index.get(a);
        if (type != null && (type.access & ACC_INTERFACE) != 0) return "java/lang/Object";
        List<String> other = parents(index, b);
        for (String name : parents(index, a)) if (other.contains(name)) return name;
        return "java/lang/Object";
    }

                                                                                             
    private static List<String> parents(Index index, String name) {
        List<String> out = new java.util.ArrayList<>();
        for (String at = name; at != null && !out.contains(at); ) {
            out.add(at);
            Index.Type type = index.get(at);
            at = type == null ? null : type.parent;
        }
        return out;
    }

    private static boolean known(List<? extends V> values) {
        for (V v : values) if (v.constant() == null || v.constant() == NULL) return false;
        return true;
    }
}
