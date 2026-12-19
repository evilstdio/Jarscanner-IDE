package org.jarscanner.ide;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.MethodInsnNode;

                                                                                                     
final class Pure {
    private static final Set<String> OWNERS = Set.of("java/lang/Math", "java/lang/StrictMath", "java/lang/Integer", "java/lang/Long", "java/lang/Short", "java/lang/Byte",
        "java/lang/Character", "java/lang/Float", "java/lang/Double", "java/lang/Boolean", "java/lang/String");
                                                                                
    private static final Set<String> NEVER = Set.of("random", "getInteger", "getLong", "getBoolean", "repeat", "matches", "replaceAll", "replaceFirst", "split", "splitWithDelimiters", "format", "formatted", "identityHashCode", "intern", "getClass", "toLowerCase", "toUpperCase", "getBytes");
    private static final int LONGEST = 1 << 16;

                                                                
    static Object call(MethodInsnNode insn, List<Object> values) {
        if (!OWNERS.contains(insn.owner) || NEVER.contains(insn.name) || insn.name.startsWith("<")) return null;
        try {
            Type[] types = Type.getArgumentTypes(insn.desc);
            Class<?>[] params = new Class<?>[types.length];
            Object[] args = new Object[types.length];
            boolean fixed = insn.getOpcode() == Opcodes.INVOKESTATIC;
            if (values.size() != types.length + (fixed ? 0 : 1)) return null;
            for (int i = 0; i < types.length; i++) {
                params[i] = type(types[i]);
                Object value = values.get(i + (fixed ? 0 : 1));
                args[i] = params[i].isPrimitive() ? box(value, types[i]) : value;
                if (!params[i].isPrimitive() && !params[i].isInstance(args[i])) return null;
            }
            Class<?> owner = Class.forName(insn.owner.replace('/', '.'), false, null);
            Object target = fixed ? null : values.get(0);
            if (!fixed && !owner.isInstance(target)) return null;
            Method method = owner.getMethod(insn.name, params);
            if (Modifier.isStatic(method.getModifiers()) != fixed) return null;
            Class<?> back = method.getReturnType();
            if (!back.isPrimitive() && back != String.class) return null;
            Object result = unbox(method.invoke(target, args));
            return result instanceof String s && s.length() > LONGEST ? null : result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError notKnown) {
            return null;
        }
    }

                                                                                         
    static Object box(Object value, Type type) {
        if (!(value instanceof Number n)) return value;
        return switch (type.getSort()) {
            case Type.BOOLEAN -> (n.intValue() & 1) != 0;
            case Type.CHAR -> (char) n.intValue();
            case Type.BYTE -> (byte) n.intValue();
            case Type.SHORT -> (short) n.intValue();
            default -> value;
        };
    }

    static Object unbox(Object value) {
        return switch (value) {
            case Boolean b -> b ? 1 : 0;
            case Character c -> (int) c;
            case Byte b -> (int) b;
            case Short s -> (int) s;
            case null, default -> value;
        };
    }

    static Class<?> type(Type type) throws ClassNotFoundException {
        return switch (type.getSort()) {
            case Type.VOID -> void.class;
            case Type.BOOLEAN -> boolean.class;
            case Type.CHAR -> char.class;
            case Type.BYTE -> byte.class;
            case Type.SHORT -> short.class;
            case Type.INT -> int.class;
            case Type.LONG -> long.class;
            case Type.FLOAT -> float.class;
            case Type.DOUBLE -> double.class;
            case Type.ARRAY -> type(type.getElementType()).arrayType().getName().length() > 0 ? array(type) : null;
                                                                                                           
            default -> Class.forName(type.getClassName(), false, null);
        };
    }

    private static Class<?> array(Type type) throws ClassNotFoundException {
        Class<?> out = type(type.getElementType());
        for (int i = 0; i < type.getDimensions(); i++) out = out.arrayType();
        return out;
    }
}
