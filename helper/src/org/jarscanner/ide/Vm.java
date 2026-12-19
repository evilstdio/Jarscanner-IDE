package org.jarscanner.ide;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

   
                                                                                                                      
                                                                                                                        
                                                                                                            
   
final class Vm implements Opcodes {
                                                                                 
    static final class Stop extends RuntimeException {
        Stop(String why) { super(why, null, false, false); }
    }

    private static final class Thrown extends RuntimeException {
        final Object value;

        Thrown(Object value) {
            super(null, null, false, false);
            this.value = value;
        }
    }

    private static final class Obj {
        final String type;
        final Map<String, Object> fields = new HashMap<>();
        Obj(String type) { this.type = type; }
    }

    private record New(String type, Object id) {}
    private record ClassRef(String name) {}
                                                          
    private record Box(Object value) {}
    private record At(String type, String method) {}
    private static final Object THREAD = new Object();

    private static final Set<String> JAVA = new HashSet<>();

    static {
        for (String n : "String StringBuilder StringBuffer CharSequence Integer Long Short Byte Character Float Double Boolean Number Math StrictMath Object Throwable Exception RuntimeException IllegalStateException IllegalArgumentException Error Comparable Iterable StackTraceElement".split(" ")) JAVA.add("java/lang/" + n);
        for (String n : "Arrays Base64 Base64$Decoder Base64$Encoder HashMap Map Map$Entry LinkedHashMap TreeMap ArrayList List Set HashSet Collection Collections Iterator LinkedList ArrayDeque Deque Queue Stack Vector Random BitSet Objects concurrent/ConcurrentHashMap concurrent/ConcurrentMap zip/CRC32 zip/Adler32 zip/Checksum".split(" ")) JAVA.add("java/util/" + n);
        JAVA.addAll(List.of("java/math/BigInteger", "java/math/BigDecimal", "java/nio/ByteBuffer", "java/nio/CharBuffer", "java/nio/IntBuffer", "java/nio/LongBuffer", "java/nio/Buffer", "java/nio/ByteOrder",
            "java/nio/charset/Charset", "java/nio/charset/StandardCharsets", "javax/crypto/Cipher", "javax/crypto/SecretKeyFactory", "javax/crypto/SecretKey", "javax/crypto/Mac",
            "javax/crypto/spec/SecretKeySpec", "javax/crypto/spec/IvParameterSpec", "javax/crypto/spec/GCMParameterSpec", "javax/crypto/spec/PBEKeySpec", "javax/crypto/spec/PBEParameterSpec", "javax/crypto/spec/DESKeySpec", "javax/crypto/spec/DESedeKeySpec",
            "java/security/MessageDigest", "java/security/Key", "java/security/spec/KeySpec", "java/security/spec/AlgorithmParameterSpec",
            "java/io/ByteArrayInputStream", "java/io/ByteArrayOutputStream"));
    }

    private static final Set<String> NEVER = Set.of("random", "repeat", "wait", "notify", "notifyAll", "getInteger", "getLong", "getBoolean", "allocateDirect", "format", "formatted", "printStackTrace",
        "parallelSort", "parallelPrefix", "parallelSetAll", "parallelStream", "stream", "getProvider", "identityHashCode", "initCause", "copy", "writeTo", "forEach", "pow");
    private static final long STEPS = 4_000_000;
    private static final long CELLS = 64L << 20;

    private final Index index;
    private final long until;
    private final Map<String, ClassNode> code = new HashMap<>();
    private final Map<String, Map<String, Object>> fixed = new HashMap<>();
    private final Set<String> failed = new HashSet<>();
    private final Map<Object, StackTraceElement[]> traces = new IdentityHashMap<>();
    private final List<At> calls = new ArrayList<>();
    private long steps;
    private long cells;

    Vm(Index index, long seconds) {
        this.index = index;
        this.until = System.nanoTime() + seconds * 1_000_000_000L;
    }

    boolean outOfTime() { return System.nanoTime() > this.until; }

                                                                                                                             
    Object call(String owner, String name, String desc, List<Object> args, String callerType, String callerMethod) {
        this.steps = 0;
        this.cells = 0;
        this.calls.clear();
        this.calls.add(new At(callerType, callerMethod));
        try {
            return run(owner, name, desc, args);
        } catch (Thrown error) {
            throw new Stop("It ends with an exception.");
        } catch (StackOverflowError | OutOfMemoryError error) {
            throw new Stop("It needs too much memory.");
        }
    }

                                                              
    Object field(String owner, String name, String desc) {
        this.steps = 0;
        this.cells = 0;
        this.calls.clear();
        try {
            return staticField(owner, name, desc);
        } catch (Thrown error) {
            throw new Stop("It ends with an exception.");
        } catch (StackOverflowError | OutOfMemoryError error) {
            throw new Stop("It needs too much memory.");
        }
    }

                                   

    private ClassNode node(String name) {
        return this.code.computeIfAbsent(name, k -> {
            Index.Type type = this.index.own.get(name);
            return type == null ? null : Code.read(this.index.store.files.get(type.path), ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        });
    }

    private Map<String, Object> ready(String owner) {
        Map<String, Object> fields = this.fixed.get(owner);
        if (fields != null) return fields;
        ClassNode node = node(owner);
        if (node == null) throw new Stop("It uses " + owner + ".");
        this.fixed.put(owner, fields = new HashMap<>());
        for (FieldNode f : node.fields) if ((f.access & ACC_STATIC) != 0 && f.value != null) fields.put(f.name + " " + f.desc, f.value);
        for (MethodNode m : node.methods) {
            if (!m.name.equals("<clinit>")) continue;
            int depth = this.calls.size();
            try {
                execute(node, m, List.of());
            } catch (Stop | Thrown unknown) {
                                                                                              
                this.failed.add(owner);
                while (this.calls.size() > depth) this.calls.remove(this.calls.size() - 1);
                if (this.steps > STEPS) this.steps = STEPS / 2;
            }
        }
        return fields;
    }

    private Object staticField(String owner, String name, String desc) {
        Index.Type type = this.index.fieldOwner(owner, name, desc);
        if (type == null) throw new Stop("It uses " + owner + "." + name + ".");
        if (!type.own()) return javaField(type.name, name);
        Map<String, Object> fields = ready(type.name);
        String key = name + " " + desc;
        if (fields.containsKey(key)) return fields.get(key);
        if (this.failed.contains(type.name)) throw new Stop("The value of " + name + " isn't known.");
        return zero(Type.getType(desc));
    }

    private static Object zero(Type type) {
        return switch (type.getSort()) {
            case Type.LONG -> 0L;
            case Type.FLOAT -> 0F;
            case Type.DOUBLE -> 0D;
            case Type.OBJECT, Type.ARRAY -> null;
            default -> 0;
        };
    }

    private Object run(String owner, String name, String desc, List<Object> args) {
        for (String at = owner; at != null; ) {
            ClassNode node = node(at);
            if (node == null) break;
            for (MethodNode m : node.methods) {
                if (!m.name.equals(name) || !m.desc.equals(desc)) continue;
                if (!Asm.hasBody(m)) throw new Stop("It uses a native method.");
                if ((m.access & ACC_STATIC) != 0) ready(at);
                return execute(node, m, args);
            }
            at = node.superName;
        }
        Index.Type type = this.index.methodOwner(owner, name, desc);
        if (type != null && type.own() && !type.name.equals(owner)) return run(type.name, name, desc, args);
        throw new Stop("It uses " + owner + "." + name + ".");
    }

    private void grow(long size) {
        if (size < 0) throw new Thrown(new NegativeArraySizeException());
        if ((this.cells += size) > CELLS) throw new Stop("It needs too much memory.");
    }

    private Object execute(ClassNode owner, MethodNode method, List<Object> args) {
        if (this.calls.size() > 200) throw new Stop("It calls itself too often.");
        this.calls.add(new At(owner.name, method.name));
        Object[] vars = new Object[Math.max(method.maxLocals, 1) + args.size() * 2 + 2];
        int slot = 0;
        for (Object arg : args) {
            vars[slot] = arg;
            slot += arg instanceof Long || arg instanceof Double ? 2 : 1;
        }
        ArrayList<Object> stack = new ArrayList<>();
        AbstractInsnNode at = method.instructions.getFirst();
        while (true) {
            if (at == null) throw new Stop("It runs past its end.");
            try {
                if (at.getOpcode() >= 0) {
                    if (++this.steps > STEPS) throw new Stop("It takes too long.");
                    if ((this.steps & 0xFFF) == 0 && outOfTime()) throw new Stop("It takes too long.");
                    int op = at.getOpcode();
                    if (op >= IRETURN && op <= RETURN) {
                        this.calls.remove(this.calls.size() - 1);
                        if (op == RETURN) return null;
                        Object value = pop(stack);
                        return value instanceof Integer i ? narrow(i, Type.getReturnType(method.desc)) : value;
                    }
                    AbstractInsnNode next = step(at, op, vars, stack);
                    if (next != null) {
                        at = next;
                        continue;
                    }
                }
                at = at.getNext();
            } catch (Thrown error) {
                int depth = this.calls.size();
                AbstractInsnNode handler = handler(method, at, error.value);
                if (handler == null) {
                    while (this.calls.size() >= depth && !this.calls.isEmpty()) this.calls.remove(this.calls.size() - 1);
                    throw error;
                }
                stack.clear();
                stack.add(error.value);
                at = handler;
            }
        }
    }

    private static Object narrow(int value, Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN -> value & 1;
            case Type.BYTE -> (int) (byte) value;
            case Type.CHAR -> (int) (char) value;
            case Type.SHORT -> (int) (short) value;
            default -> value;
        };
    }

    private AbstractInsnNode handler(MethodNode method, AbstractInsnNode at, Object error) {
        int position = method.instructions.indexOf(at);
        for (TryCatchBlockNode t : method.tryCatchBlocks) {
            if (position < method.instructions.indexOf(t.start) || position >= method.instructions.indexOf(t.end)) continue;
            if (t.type == null || is(error, t.type)) return t.handler;
        }
        return null;
    }

    private static Object pop(ArrayList<Object> stack) {
        if (stack.isEmpty()) throw new Stop("Its code is damaged.");
        return stack.remove(stack.size() - 1);
    }

    private static int num(Object value) {
        if (value instanceof Integer i) return i;
        throw new Stop("Its code is damaged.");
    }

    private static boolean wide(Object value) { return value instanceof Long || value instanceof Double; }

    private static <T> T some(T value) {
        if (value == null) throw new Thrown(new NullPointerException());
        return value;
    }

                                                                                  
    private AbstractInsnNode step(AbstractInsnNode insn, int op, Object[] vars, ArrayList<Object> stack) {
        Object number = Values.number(insn);
        if (number != null) {
            stack.add(number);
            return null;
        }
        if (op >= ILOAD && op <= ALOAD) {
            stack.add(vars[((VarInsnNode) insn).var]);
            return null;
        }
        if (op >= ISTORE && op <= ASTORE) {
            vars[((VarInsnNode) insn).var] = pop(stack);
            return null;
        }
        if (op >= IALOAD && op <= SALOAD) {
            int i = num(pop(stack));
            Object array = some(pop(stack));
            if (!array.getClass().isArray()) throw new Stop("Its code is damaged.");
            if (i < 0 || i >= Array.getLength(array)) throw new Thrown(new ArrayIndexOutOfBoundsException(i));
            Object value = Array.get(array, i);
            stack.add(op == AALOAD ? wrap(value) : Pure.unbox(value));
            return null;
        }
        if (op >= IASTORE && op <= SASTORE) {
            Object value = pop(stack);
            int i = num(pop(stack));
            Object array = some(pop(stack));
            if (!array.getClass().isArray()) throw new Stop("Its code is damaged.");
            if (i < 0 || i >= Array.getLength(array)) throw new Thrown(new ArrayIndexOutOfBoundsException(i));
            store(array, i, op == AASTORE ? unwrap(value) : value);
            return null;
        }
        if (op >= INEG && op <= DNEG || op >= I2L && op <= I2S) {
            stack.add(Values.unary(insn, (Number) pop(stack)));
            return null;
        }
        if (op >= IADD && op <= LXOR || op >= LCMP && op <= DCMPG) {
            Object b = pop(stack), a = pop(stack);
            if (!(a instanceof Number x) || !(b instanceof Number y)) throw new Stop("Its code is damaged.");
            Object result = Values.binary(op, x, y);
            if (result == null) throw new Thrown(new ArithmeticException("/ by zero"));
            stack.add(result);
            return null;
        }
        switch (op) {
            case NOP: return null;
            case ACONST_NULL:
                stack.add(null);
                return null;
            case LDC:
                Object value = ((LdcInsnNode) insn).cst;
                if (value instanceof Type t && t.getSort() != Type.METHOD) value = new ClassRef(t.getSort() == Type.OBJECT ? t.getInternalName() : t.getDescriptor());
                else if (!(value instanceof String)) throw new Stop("It uses a method handle.");
                stack.add(value);
                return null;
            case POP:
                pop(stack);
                return null;
            case POP2:
                if (!wide(pop(stack))) pop(stack);
                return null;
            case DUP:
                stack.add(stack.get(stack.size() - 1));
                return null;
            case DUP_X1, DUP_X2, DUP2, DUP2_X1, DUP2_X2:
                duplicate(op, stack);
                return null;
            case SWAP:
                Object top = pop(stack), below = pop(stack);
                stack.add(top);
                stack.add(below);
                return null;
            case IINC:
                int slot = ((IincInsnNode) insn).var;
                vars[slot] = num(vars[slot]) + ((IincInsnNode) insn).incr;
                return null;
            case GOTO: return ((JumpInsnNode) insn).label;
            case TABLESWITCH: {
                TableSwitchInsnNode t = (TableSwitchInsnNode) insn;
                int key = num(pop(stack));
                return key >= t.min && key <= t.max ? t.labels.get(key - t.min) : t.dflt;
            }
            case LOOKUPSWITCH: {
                LookupSwitchInsnNode t = (LookupSwitchInsnNode) insn;
                int i = t.keys.indexOf(num(pop(stack)));
                return i < 0 ? t.dflt : t.labels.get(i);
            }
            case IF_ACMPEQ, IF_ACMPNE: {
                Object b = pop(stack), a = pop(stack);
                boolean same = a == b || (a instanceof ClassRef && a.equals(b));
                return same == (op == IF_ACMPEQ) ? ((JumpInsnNode) insn).label : null;
            }
            case IFNULL, IFNONNULL: return (pop(stack) == null) == (op == IFNULL) ? ((JumpInsnNode) insn).label : null;
            case GETSTATIC: {
                FieldInsnNode f = (FieldInsnNode) insn;
                stack.add(staticField(f.owner, f.name, f.desc));
                return null;
            }
            case PUTSTATIC: {
                FieldInsnNode f = (FieldInsnNode) insn;
                Index.Type type = this.index.fieldOwner(f.owner, f.name, f.desc);
                if (type == null || !type.own()) throw new Stop("It changes " + f.owner + "." + f.name + ".");
                ready(type.name).put(f.name + " " + f.desc, pop(stack));
                return null;
            }
            case GETFIELD: {
                FieldInsnNode f = (FieldInsnNode) insn;
                if (!(some(pop(stack)) instanceof Obj o)) throw new Stop("It reads a field of Java itself.");
                String key = f.name + " " + f.desc;
                stack.add(o.fields.containsKey(key) ? o.fields.get(key) : zero(Type.getType(f.desc)));
                return null;
            }
            case PUTFIELD: {
                FieldInsnNode f = (FieldInsnNode) insn;
                Object put = pop(stack);
                if (!(some(pop(stack)) instanceof Obj o)) throw new Stop("It changes a field of Java itself.");
                o.fields.put(f.name + " " + f.desc, put);
                return null;
            }
            case NEW: {
                String type = ((TypeInsnNode) insn).desc;
                if (this.index.own.containsKey(type)) {
                    ready(type);
                    stack.add(new Obj(type));
                } else {
                    stack.add(new New(type, new Object()));
                }
                return null;
            }
            case NEWARRAY: {
                int size = num(pop(stack));
                grow(size);
                stack.add(switch (((IntInsnNode) insn).operand) {
                    case T_BOOLEAN -> new boolean[size];
                    case T_CHAR -> new char[size];
                    case T_FLOAT -> new float[size];
                    case T_DOUBLE -> new double[size];
                    case T_BYTE -> new byte[size];
                    case T_SHORT -> new short[size];
                    case T_LONG -> new long[size];
                    default -> new int[size];
                });
                return null;
            }
            case ANEWARRAY: {
                int size = num(pop(stack));
                grow(size);
                stack.add(((TypeInsnNode) insn).desc.equals("java/lang/String") ? new String[size] : new Object[size]);
                return null;
            }
            case MULTIANEWARRAY: {
                MultiANewArrayInsnNode a = (MultiANewArrayInsnNode) insn;
                int[] sizes = new int[a.dims];
                for (int i = a.dims - 1; i >= 0; i--) sizes[i] = num(pop(stack));
                stack.add(nested(Type.getType(a.desc), sizes, 0));
                return null;
            }
            case ARRAYLENGTH: {
                Object array = some(pop(stack));
                if (!array.getClass().isArray()) throw new Stop("Its code is damaged.");
                stack.add(Array.getLength(array));
                return null;
            }
            case ATHROW: throw new Thrown(some(pop(stack)));
            case CHECKCAST: {
                Object o = stack.get(stack.size() - 1);
                if (o != null && !is(o, ((TypeInsnNode) insn).desc)) throw new Thrown(new ClassCastException());
                return null;
            }
            case INSTANCEOF: {
                Object o = pop(stack);
                stack.add(o != null && is(o, ((TypeInsnNode) insn).desc) ? 1 : 0);
                return null;
            }
            case MONITORENTER, MONITOREXIT:
                some(pop(stack));
                return null;
            case INVOKEDYNAMIC:
                stack.add(concat((InvokeDynamicInsnNode) insn, stack));
                return null;
            case INVOKEVIRTUAL, INVOKESPECIAL, INVOKESTATIC, INVOKEINTERFACE:
                invoke((MethodInsnNode) insn, vars, stack);
                return null;
            default:
        }
        if (insn instanceof JumpInsnNode j && op != JSR) {
            Object b = op >= IF_ICMPEQ ? pop(stack) : null;
            return Values.jump(op, num(pop(stack)), b) ? j.label : null;
        }
        throw new Stop("It uses an old kind of jump.");
    }

    private Object nested(Type type, int[] sizes, int at) {
        Type inner = Type.getType(type.getDescriptor().substring(1));
        grow(sizes[at]);
        if (inner.getSort() != Type.ARRAY && inner.getSort() != Type.OBJECT) {
            try {
                return Array.newInstance(Pure.type(inner), sizes[at]);
            } catch (ClassNotFoundException never) {
                throw new Stop("Its code is damaged.");
            }
        }
        Object[] out = new Object[sizes[at]];
        if (at + 1 < sizes.length) for (int i = 0; i < out.length; i++) out[i] = nested(inner, sizes, at + 1);
        return out;
    }

    private static void store(Object array, int i, Object value) {
        try {
            switch (array) {
                case byte[] a -> a[i] = (byte) num(value);
                case boolean[] a -> a[i] = (num(value) & 1) != 0;
                case char[] a -> a[i] = (char) num(value);
                case short[] a -> a[i] = (short) num(value);
                default -> Array.set(array, i, value);
            }
        } catch (IllegalArgumentException | ArrayStoreException wrong) {
            throw new Thrown(new ArrayStoreException());
        }
    }

    private static void duplicate(int op, ArrayList<Object> stack) {
        int size = stack.size();
        boolean two = op >= DUP2 && !wide(stack.get(size - 1));
        int count = two ? 2 : 1;
        List<Object> copy = new ArrayList<>(stack.subList(size - count, size));
        int skip = 0;
        if (op == DUP_X1 || op == DUP2_X1) skip = 1;
        if (op == DUP_X2 || op == DUP2_X2) skip = wide(stack.get(size - count - 1)) ? 1 : 2;
        stack.addAll(size - count - skip, copy);
    }

                      

    private boolean is(Object value, String type) {
        if (type.equals("java/lang/Object")) return true;
        if (value instanceof Obj o) return this.index.extendsType(o.type, type);
        if (value instanceof ClassRef) return type.equals("java/lang/Class");
        if (value == THREAD) return type.equals("java/lang/Thread");
        Object real = unwrap(value);
        if (type.startsWith("[")) return real.getClass().isArray();
        if (real.getClass().isArray()) return false;
        for (Class<?> c = real.getClass(); c != null; c = c.getSuperclass()) {
            if (c.getName().replace('.', '/').equals(type)) return true;
        }
        if (this.index.own.containsKey(type)) return false;
        try {
            return Class.forName(type.replace('/', '.'), false, null).isInstance(real);
        } catch (ClassNotFoundException unknown) {
            return false;
        }
    }

    private static Object wrap(Object value) {
        return value instanceof Number && !(value instanceof java.math.BigInteger || value instanceof java.math.BigDecimal) || value instanceof Character || value instanceof Boolean ? new Box(value) : value;
    }

    private static Object unwrap(Object value) { return value instanceof Box b ? b.value : value; }

                      

    private Object concat(InvokeDynamicInsnNode insn, ArrayList<Object> stack) {
        if (!insn.bsm.getOwner().equals("java/lang/invoke/StringConcatFactory")) throw new Stop("It uses a call site made while running.");
        Type[] types = Type.getArgumentTypes(insn.desc);
        Object[] args = new Object[types.length];
        for (int i = types.length - 1; i >= 0; i--) args[i] = Pure.box(pop(stack), types[i]);
        StringBuilder recipe = new StringBuilder();
        if (insn.name.equals("makeConcatWithConstants")) recipe.append(insn.bsmArgs[0]);
        else recipe.repeat('\1', args.length);
        StringBuilder out = new StringBuilder();
        int arg = 0, constant = 1;
        for (char c : recipe.toString().toCharArray()) {
            if (c == '\1') out.append(text(args[arg++]));
            else if (c == '\2') out.append(text(insn.bsmArgs[constant++]));
            else out.append(c);
        }
        return out.toString();
    }

    private static String text(Object value) {
        Object real = unwrap(value);
        if (real == null || real instanceof String || real instanceof Number || real instanceof Character || real instanceof Boolean || real instanceof StringBuilder || real instanceof StringBuffer) return String.valueOf(real);
        throw new Stop("It turns an object into text.");
    }

    private StackTraceElement[] trace(String first) {
        List<StackTraceElement> out = new ArrayList<>();
        if (first != null) out.add(new StackTraceElement("java.lang.Thread", first, "Thread.java", 1));
        for (int i = this.calls.size() - 1; i >= 0; i--) {
            At at = this.calls.get(i);
            out.add(new StackTraceElement(at.type.replace('/', '.'), at.method, null, -1));
        }
        return out.toArray(StackTraceElement[]::new);
    }

    private void invoke(MethodInsnNode insn, Object[] vars, ArrayList<Object> stack) {
        Type[] types = Type.getArgumentTypes(insn.desc);
        List<Object> args = new ArrayList<>();
        for (int i = types.length - 1; i >= 0; i--) args.add(0, pop(stack));
        boolean fixed = insn.getOpcode() == INVOKESTATIC;
        Object target = fixed ? null : some(pop(stack));
        boolean back = !insn.desc.endsWith(")V");
        Object result;
        if (target instanceof New fresh) {
            Object made = make(fresh.type, types, args);
            for (int i = 0; i < vars.length; i++) if (fresh.equals(vars[i])) vars[i] = made;
            stack.replaceAll(v -> fresh.equals(v) ? made : v);
            return;
        }
        if (target instanceof Obj object) {
            String owner = insn.getOpcode() == INVOKESPECIAL ? insn.owner : object.type;
            if (insn.name.equals("<init>") && !this.index.own.containsKey(insn.owner)) {
                if (this.index.extendsType(insn.owner, "java/lang/Throwable")) this.traces.put(object, trace(null));
                else if (!insn.owner.equals("java/lang/Object")) throw new Stop("It extends " + insn.owner + ".");
                return;
            }
            if (insn.name.equals("getStackTrace") && this.traces.containsKey(object)) {
                stack.add(this.traces.get(object));
                return;
            }
            args.add(0, object);
            result = run(owner, insn.name, insn.desc, args);
        } else if (fixed && this.index.own.containsKey(insn.owner)) {
            result = run(insn.owner, insn.name, insn.desc, args);
        } else if (target instanceof ClassRef type) {
            result = switch (insn.name) {
                case "getName" -> type.name.replace('/', '.');
                case "getSimpleName" -> type.name.substring(Math.max(type.name.lastIndexOf('/'), type.name.lastIndexOf('$')) + 1);
                case "toString" -> "class " + type.name.replace('/', '.');
                default -> throw new Stop("It uses reflection.");
            };
        } else if (insn.owner.equals("java/lang/Thread")) {
            if (fixed && insn.name.equals("currentThread")) result = THREAD;
            else if (target == THREAD && insn.name.equals("getStackTrace")) result = trace("getStackTrace");
            else throw new Stop("It uses threads.");
        } else if (insn.name.equals("getStackTrace") && this.traces.containsKey(target)) {
            result = this.traces.get(target);
        } else if (insn.owner.equals("java/lang/System") && insn.name.equals("arraycopy")) {
            try {
                System.arraycopy(some(args.get(0)), num(args.get(1)), some(args.get(2)), num(args.get(3)), num(args.get(4)));
            } catch (IndexOutOfBoundsException | ArrayStoreException error) {
                throw new Thrown(error);
            }
            return;
        } else {
            result = java(insn, target, types, args);
        }
        if (back) stack.add(result);
    }

    private static Object javaField(String owner, String name) {
        if (!JAVA.contains(owner)) throw new Stop("It uses " + owner + "." + name + ".");
        try {
            java.lang.reflect.Field f = Class.forName(owner.replace('/', '.'), false, null).getField(name);
            Object value = f.get(null);
            return f.getType().isPrimitive() ? Pure.unbox(value) : wrap(value);
        } catch (ReflectiveOperationException | RuntimeException unknown) {
            throw new Stop("It uses " + owner + "." + name + ".");
        }
    }

                                                                    
    private Object[] ready(Type[] types, List<Object> args, Class<?>[] params) throws ClassNotFoundException {
        Object[] out = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            params[i] = Pure.type(types[i]);
            Object value = params[i].isPrimitive() ? Pure.box(args.get(i), types[i]) : unwrap(args.get(i));
            if (value instanceof New) throw new Stop("Its code is damaged.");
            if (value instanceof Object[] a && params[i].isArray() && !params[i].isInstance(value)) {
                Object copy = Array.newInstance(params[i].getComponentType(), a.length);
                for (int k = 0; k < a.length; k++) store(copy, k, a[k]);
                value = copy;
            }
            if (value instanceof Integer n && n > 1 << 24 && params[i] == int.class) grow(0);
            out[i] = value;
        }
        return out;
    }

    private Object make(String type, Type[] types, List<Object> args) {
        if (!JAVA.contains(type) && !this.index.extendsType(type, "java/lang/Throwable")) throw new Stop("It uses " + type + ".");
        if (type.equals("java/util/Random") && args.isEmpty()) throw new Stop("It uses random numbers.");
        if (type.equals("java/util/Base64") || type.equals("java/lang/StackTraceElement")) throw new Stop("It uses " + type + ".");
        for (Object arg : args) if (arg instanceof Integer n && n > 1 << 22 && !type.equals("java/util/Random") && !type.startsWith("java/lang/Integer")) throw new Stop("It needs too much memory.");
        try {
            Class<?>[] params = new Class<?>[types.length];
            Object[] ready = ready(types, args, params);
            if (type.equals("javax/crypto/spec/PBEKeySpec") || type.equals("javax/crypto/spec/PBEParameterSpec")) for (Object a : ready) if (a instanceof Integer n && n > 200_000) throw new Stop("It takes too long.");
            Constructor<?> made = Class.forName(type.replace('/', '.'), false, null).getConstructor(params);
            Object value = made.newInstance(ready);
            if (value instanceof Throwable) this.traces.put(value, trace(null));
            return wrap(value);
        } catch (InvocationTargetException error) {
            throw new Thrown(error.getCause());
        } catch (ReflectiveOperationException | IllegalArgumentException unknown) {
            throw new Stop("It uses " + type + ".");
        }
    }

    private Object java(MethodInsnNode insn, Object target, Type[] types, List<Object> args) {
        String what = insn.owner.replace('/', '.') + "." + insn.name;
        if (target == THREAD || !JAVA.contains(insn.owner) && !(target instanceof Throwable) || NEVER.contains(insn.name)) throw new Stop("It uses " + what + ".");
        Object real = unwrap(target);
        if (insn.name.equals("getClass")) return new ClassRef(real.getClass().getName().replace('.', '/'));
        if (insn.owner.equals("java/lang/Object") && !(real instanceof String || real instanceof Number || real instanceof Character || real instanceof Boolean || real instanceof StringBuilder || real instanceof StringBuffer)) throw new Stop("It uses " + what + ".");
                                                                                          
        if (Set.of("matches", "replaceAll", "replaceFirst", "split").contains(insn.name) && insn.owner.equals("java/lang/String")
            && !(args.get(0) instanceof String p && !p.matches(".*[*+?{(|].*") && p.length() < 64)) throw new Stop("It uses a pattern.");
        try {
            Class<?>[] params = new Class<?>[types.length];
            Object[] ready = ready(types, args, params);
            if (insn.name.matches("allocate|setLength|ensureCapacity|copyOf|copyOfRange|nCopies|shiftLeft|setBit")) for (Object a : ready) if (a instanceof Integer n) grow(Math.max(0, n));
            Class<?> owner = Class.forName(insn.owner.replace('/', '.'), false, null);
            Method method = owner.getMethod(insn.name, params);
            if (Modifier.isStatic(method.getModifiers()) != (target == null) || target != null && !owner.isInstance(real)) throw new Stop("It uses " + what + ".");
            for (Class<?> p : params) if (p.isInterface() && !Set.of("java.lang.CharSequence", "java.util.Map", "java.util.Collection", "java.util.List", "java.security.Key", "java.security.spec.AlgorithmParameterSpec", "java.security.spec.KeySpec").contains(p.getName())) throw new Stop("It uses " + what + ".");
            Object result = method.invoke(real, ready);
            if (result instanceof String s) grow(s.length() / 8);
            if (real instanceof StringBuilder b && b.length() > 1 << 24) throw new Stop("It needs too much memory.");
            return method.getReturnType().isPrimitive() ? Pure.unbox(result) : wrap(result);
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof Error) throw new Stop("It needs too much memory.");
            throw new Thrown(error.getCause());
        } catch (ReflectiveOperationException | IllegalArgumentException unknown) {
            throw new Stop("It uses " + what + ".");
        }
    }

                                                               
    static Object constant(Object value) {
        return value instanceof String || value instanceof Integer || value instanceof Long || value instanceof Float || value instanceof Double ? value : null;
    }

                                                                                         
    static Object copy(Object value) {
        return switch (value) {
            case byte[] a -> a.clone();
            case char[] a -> a.clone();
            case int[] a -> a.clone();
            case long[] a -> a.clone();
            case short[] a -> a.clone();
            case Object[] a -> Arrays.stream(a).map(Vm::copy).toArray();
            case null, default -> value;
        };
    }
}
