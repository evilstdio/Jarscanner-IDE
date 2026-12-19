package org.jarscanner.ide;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.lang.model.SourceVersion;

import org.eclipse.jdt.internal.compiler.env.ICompilationUnit;
import org.eclipse.jdt.internal.compiler.lookup.LookupEnvironment;
import org.eclipse.jdt.internal.compiler.lookup.ModuleBinding;

                                                                                       
final class PhantomClasspath {
    private static final int CLASS_MAGIC = 0xCAFEBABE;
    private static final int MAX_CLASS_FILES = 4096;
    private static final int MAX_CLASS_BYTES = 8 * 1024 * 1024;
    private static final int MAX_TYPES = 8192;
    private static final int MAX_MEMBERS = 65536;
    private static final int MAX_SOURCE_BYTES = 32 * 1024 * 1024;

    private static final int ACC_PUBLIC = 0x0001;
    private static final int ACC_STATIC = 0x0008;
    private static final int ACC_INTERFACE = 0x0200;

    private static final int CONSTANT_UTF8 = 1;
    private static final int CONSTANT_CLASS = 7;
    private static final int CONSTANT_FIELDREF = 9;
    private static final int CONSTANT_METHODREF = 10;
    private static final int CONSTANT_INTERFACE_METHODREF = 11;
    private static final int CONSTANT_NAME_AND_TYPE = 12;
    private static final int CONSTANT_METHOD_HANDLE = 15;
    private static final int CONSTANT_METHOD_TYPE = 16;
    private static final int CONSTANT_INVOKE_DYNAMIC = 18;

    private PhantomClasspath() {
    }

    interface TypeLookup {
        boolean exists(String binaryName) throws IOException;
    }

    static final class Result {
        private final List<ICompilationUnit> units;
        private final Set<String> sourceBinaryNames;
        private final Set<String> topLevelBinaryNames;

        Result(
                List<ICompilationUnit> units,
                Set<String> sourceBinaryNames,
                Set<String> topLevelBinaryNames) {
            this.units = units;
            this.sourceBinaryNames = sourceBinaryNames;
            this.topLevelBinaryNames = topLevelBinaryNames;
        }

        List<ICompilationUnit> units() {
            return this.units;
        }

        Set<String> sourceBinaryNames() {
            return this.sourceBinaryNames;
        }

        Set<String> topLevelBinaryNames() {
            return this.topLevelBinaryNames;
        }
    }

    static Result infer(List<byte[]> classFiles, TypeLookup lookup) throws IOException {
        if (classFiles.isEmpty()) {
            return new Result(List.of(), Set.of(), Set.of());
        }
        if (classFiles.size() > MAX_CLASS_FILES) {
            throw new IOException("The selected class family is too large for dependency inference.");
        }

        Registry registry = new Registry();
        int totalBytes = 0;
        for (byte[] classFile : classFiles) {
            totalBytes += classFile.length;
            if (classFile.length > MAX_CLASS_BYTES || totalBytes > MAX_CLASS_BYTES * 16) {
                throw new IOException("The selected class family is too large for dependency inference.");
            }
            analyze(classFile, registry);
        }
        registry.finishInference();

        Set<String> missingTopLevels = new LinkedHashSet<>();
        for (TypeModel type : registry.types.values()) {
            String topLevel = topLevelName(type.binaryName);
            if (!validBinaryName(topLevel) || lookup.exists(topLevel)) {
                continue;
            }
            missingTopLevels.add(topLevel);
        }
        if (missingTopLevels.size() > MAX_TYPES) {
            throw new IOException("The source references too many unavailable dependency types.");
        }

        List<ICompilationUnit> units = new ArrayList<>();
        Set<String> sourceNames = new LinkedHashSet<>();
        int sourceBytes = 0;
        for (String topLevel : missingTopLevels) {
            TypeModel root = registry.type(topLevel);
            String source = renderCompilationUnit(root, registry, missingTopLevels);
            sourceBytes += source.length() * 2;
            if (sourceBytes > MAX_SOURCE_BYTES) {
                throw new IOException("The inferred dependency source exceeds the browser compiler limit.");
            }
            String sourcePath = topLevel + ".java";
            units.add(new PhantomUnit(source, sourcePath, topLevel));
            for (String name : registry.types.keySet()) {
                if (name.equals(topLevel) || name.startsWith(topLevel + "$")) {
                    sourceNames.add(name);
                }
            }
            sourceNames.add(topLevel);
        }

        return new Result(
            Collections.unmodifiableList(units),
            Collections.unmodifiableSet(sourceNames),
            Collections.unmodifiableSet(missingTopLevels)
        );
    }

    private static void analyze(byte[] bytes, Registry registry) throws IOException {
        Reader reader = new Reader(bytes);
        if (reader.u4() != CLASS_MAGIC) {
            throw new IOException("A selected dependency input is not a JVM class file.");
        }
        reader.u2();
        reader.u2();
        ConstantPool pool = ConstantPool.read(reader);
        for (String className : pool.classNames()) {
            registry.ensureDescriptorType(className);
        }

        int classAccess = reader.u2();
        String thisClass = pool.className(reader.u2());
        int superIndex = reader.u2();
        if (!validBinaryName(thisClass)) return;                                                           
        TypeModel ownType = registry.type(thisClass);
        ownType.interfaceType |= (classAccess & ACC_INTERFACE) != 0;
        if (superIndex != 0) {
            String superName = pool.className(superIndex);
            registry.ensureDescriptorType(superName);
        }

        List<String> declaredInterfaces = new ArrayList<>();
        int interfaceCount = reader.u2();
        for (int index = 0; index < interfaceCount; index++) {
            String interfaceName = pool.className(reader.u2());
            if (validBinaryName(interfaceName)) {
                registry.markInterface(interfaceName);
                declaredInterfaces.add(interfaceName);
            }
        }

        collectDeclaredFields(reader, pool, registry);

        List<DeclaredMethod> declaredMethods = new ArrayList<>();
        Set<Integer> invokedynamics = new LinkedHashSet<>();
        List<ListenerBinding> listenerBindings = new ArrayList<>();
        int methodCount = reader.u2();
        for (int index = 0; index < methodCount; index++) {
            int access = reader.u2();
            String name = pool.utf8(reader.u2());
            String descriptor = pool.utf8(reader.u2());
            registry.collectDescriptor(descriptor);
            declaredMethods.add(new DeclaredMethod(access, name, descriptor));
            int attributeCount = reader.u2();
            for (int attributeIndex = 0; attributeIndex < attributeCount; attributeIndex++) {
                String attributeName = pool.utf8(reader.u2());
                byte[] data = reader.bytes(reader.length());
                if ("Code".equals(attributeName)) {
                    scanCode(data, pool, registry, invokedynamics, listenerBindings);
                }
            }
        }

        List<BootstrapMethod> bootstraps = List.of();
        int classAttributeCount = reader.u2();
        for (int index = 0; index < classAttributeCount; index++) {
            String attributeName = pool.utf8(reader.u2());
            byte[] data = reader.bytes(reader.length());
            if ("BootstrapMethods".equals(attributeName)) {
                bootstraps = parseBootstraps(data);
            }
        }

        for (int dynamicIndex : invokedynamics) {
            inferLambda(pool, bootstraps, dynamicIndex, registry);
        }
        for (ListenerBinding binding : listenerBindings) {
            String listenerType = lambdaType(pool, bootstraps, binding.dynamicIndex);
            if (listenerType != null) {
                registry.bindFieldGeneric(pool, binding.fieldIndex, listenerType);
            }
        }

        for (String interfaceName : declaredInterfaces) {
            TypeModel interfaceType = registry.markInterface(interfaceName);
            for (DeclaredMethod method : declaredMethods) {
                if ((method.access & ACC_PUBLIC) != 0 && (method.access & ACC_STATIC) == 0
                        && !method.name.startsWith("<")) {
                    interfaceType.addMethod(method.name, method.descriptor, false);
                    registry.collectDescriptor(method.descriptor);
                }
            }
        }
    }

    private static void collectDeclaredFields(
            Reader reader,
            ConstantPool pool,
            Registry registry) throws IOException {
        int memberCount = reader.u2();
        for (int index = 0; index < memberCount; index++) {
            reader.skip(4);
            registry.collectDescriptor(pool.utf8(reader.u2()));
            int attributeCount = reader.u2();
            for (int attributeIndex = 0; attributeIndex < attributeCount; attributeIndex++) {
                reader.skip(2);
                reader.skip(reader.length());
            }
        }
    }

    private static void scanCode(
            byte[] attribute,
            ConstantPool pool,
            Registry registry,
            Set<Integer> invokedynamics,
            List<ListenerBinding> listenerBindings) throws IOException {
        Reader reader = new Reader(attribute);
        reader.skip(4);
        byte[] code = reader.bytes(reader.length());
        int recentField = -1;
        int recentDynamic = -1;

        for (int offset = 0; offset < code.length;) {
            int opcode = code[offset] & 0xff;
            int length = instructionLength(code, offset);
            if (length <= 0 || offset + length > code.length) {
                throw new IOException("The selected class contains malformed bytecode.");
            }

            if (opcode >= 0xb2 && opcode <= 0xb5) {
                int poolIndex = unsignedShort(code, offset + 1);
                registry.addField(pool, poolIndex, opcode == 0xb2 || opcode == 0xb3);
                recentField = poolIndex;
            } else if (opcode >= 0xb6 && opcode <= 0xb9) {
                int poolIndex = unsignedShort(code, offset + 1);
                MemberReference reference = registry.addMethod(pool, poolIndex, opcode == 0xb8);
                if (reference != null && "register".equals(reference.name)
                        && recentField > 0 && recentDynamic > 0) {
                    listenerBindings.add(new ListenerBinding(recentField, recentDynamic));
                }
                recentField = -1;
                recentDynamic = -1;
            } else if (opcode == 0xba) {
                int dynamicIndex = unsignedShort(code, offset + 1);
                invokedynamics.add(dynamicIndex);
                recentDynamic = dynamicIndex;
            } else if (opcode == 0xbb || opcode == 0xbd || opcode == 0xc0 || opcode == 0xc1) {
                String className = pool.className(unsignedShort(code, offset + 1));
                if (opcode == 0xbb) {
                    registry.markClass(className);
                } else {
                    registry.ensureDescriptorType(className);
                }
            } else if (opcode == 0xc5) {
                registry.ensureDescriptorType(pool.className(unsignedShort(code, offset + 1)));
            }
            offset += length;
        }
    }

    private static int instructionLength(byte[] code, int offset) throws IOException {
        int opcode = code[offset] & 0xff;
        if (opcode == 0xaa || opcode == 0xab) {
            int cursor = offset + 1;
            while ((cursor & 3) != 0) cursor++;
            if (cursor + 8 > code.length) return -1;
            if (opcode == 0xaa) {
                if (cursor + 12 > code.length) return -1;
                int low = signedInt(code, cursor + 4);
                int high = signedInt(code, cursor + 8);
                long entries = (long) high - low + 1;
                long end = (long) cursor + 12 + entries * 4;
                return entries < 0 || end > code.length ? -1 : (int) end - offset;
            }
            int pairs = signedInt(code, cursor + 4);
            long end = (long) cursor + 8 + (long) pairs * 8;
            return pairs < 0 || end > code.length ? -1 : (int) end - offset;
        }
        if (opcode == 0xc4) {
            if (offset + 1 >= code.length) return -1;
            return (code[offset + 1] & 0xff) == 0x84 ? 6 : 4;
        }
        return FIXED_LENGTHS[opcode];
    }

    private static final int[] FIXED_LENGTHS = fixedLengths();

    private static int[] fixedLengths() {
        int[] lengths = new int[256];
        Arrays.fill(lengths, 1);
        setLength(lengths, 2,
            0x10, 0x12, 0x15, 0x16, 0x17, 0x18, 0x19,
            0x36, 0x37, 0x38, 0x39, 0x3a, 0xa9, 0xbc);
        setLength(lengths, 3,
            0x11, 0x13, 0x14, 0x84,
            0x99, 0x9a, 0x9b, 0x9c, 0x9d, 0x9e,
            0x9f, 0xa0, 0xa1, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7, 0xa8,
            0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8,
            0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7);
        setLength(lengths, 4, 0xc5);
        setLength(lengths, 5, 0xb9, 0xba, 0xc8, 0xc9);
        return lengths;
    }

    private static void setLength(int[] lengths, int length, int... opcodes) {
        for (int opcode : opcodes) lengths[opcode] = length;
    }

    private static List<BootstrapMethod> parseBootstraps(byte[] data) throws IOException {
        Reader reader = new Reader(data);
        int count = reader.u2();
        List<BootstrapMethod> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int methodHandle = reader.u2();
            int argumentCount = reader.u2();
            int[] arguments = new int[argumentCount];
            for (int argument = 0; argument < argumentCount; argument++) {
                arguments[argument] = reader.u2();
            }
            result.add(new BootstrapMethod(methodHandle, arguments));
        }
        return result;
    }

    private static void inferLambda(
            ConstantPool pool,
            List<BootstrapMethod> bootstraps,
            int dynamicIndex,
            Registry registry) {
        String functionalType = lambdaType(pool, bootstraps, dynamicIndex);
        if (functionalType == null) return;

        Constant entry = pool.at(dynamicIndex);
        NameAndType nameAndType = pool.nameAndType(entry.second);
        BootstrapMethod bootstrap = bootstraps.get(entry.first);
        if (bootstrap.arguments.length == 0) return;
        Constant sam = pool.at(bootstrap.arguments[0]);
        if (sam == null || sam.tag != CONSTANT_METHOD_TYPE) return;
        String descriptor = pool.utf8(sam.first);
        if (!validMethodDescriptor(descriptor)) return;

        TypeModel type = registry.markInterface(functionalType);
        type.addMethod(nameAndType.name, descriptor, false);
        registry.collectDescriptor(descriptor);
    }

    private static String lambdaType(
            ConstantPool pool,
            List<BootstrapMethod> bootstraps,
            int dynamicIndex) {
        Constant entry = pool.at(dynamicIndex);
        if (entry == null || entry.tag != CONSTANT_INVOKE_DYNAMIC
                || entry.first < 0 || entry.first >= bootstraps.size()) {
            return null;
        }
        BootstrapMethod bootstrap = bootstraps.get(entry.first);
        MemberReference factory = pool.methodHandleReference(bootstrap.methodHandle);
        if (factory == null || !"java/lang/invoke/LambdaMetafactory".equals(factory.owner)
                || !("metafactory".equals(factory.name) || "altMetafactory".equals(factory.name))) {
            return null;
        }
        NameAndType dynamicType = pool.nameAndType(entry.second);
        return objectReturnType(dynamicType.descriptor);
    }

    private static String renderCompilationUnit(
            TypeModel root,
            Registry registry,
            Set<String> generatedTopLevels) throws IOException {
        String packageName = packageName(root.binaryName);
        StringBuilder source = new StringBuilder();
        if (!packageName.isEmpty()) {
            source.append("package ").append(packageName.replace('/', '.')).append(";\n\n");
        }
        renderType(source, root, registry, generatedTopLevels, "", true);
        return source.toString();
    }

    private static void renderType(
            StringBuilder source,
            TypeModel type,
            Registry registry,
            Set<String> generatedTopLevels,
            String indent,
            boolean topLevel) throws IOException {
        String simpleName = nestedSimpleName(type.binaryName);
        if (!validIdentifier(simpleName)) {
            throw new IOException("An unavailable dependency has a name that Java source cannot represent.");
        }

        source.append(indent).append("public ");
        if (!topLevel && !type.interfaceType) source.append("static ");
        source.append(type.interfaceType ? "interface " : "class ").append(simpleName);
        if (type.genericListener) source.append("<T>");

        List<String> parents = new ArrayList<>();
        for (String parent : type.interfaces) {
            if (!parent.equals(type.binaryName) && sourceTypeName(parent) != null) {
                parents.add(sourceTypeName(parent));
            }
        }
        if (!parents.isEmpty()) {
            source.append(type.interfaceType ? " extends " : " implements ")
                .append(String.join(", ", parents));
        }
        source.append(" {\n");

        String childIndent = indent + "    ";
        for (FieldModel field : type.fields.values()) {
            if (!validIdentifier(field.name)) continue;
            String fieldType = sourceDescriptorType(field.descriptor);
            if (fieldType == null) continue;
            if (field.genericArgument != null) {
                String argument = sourceTypeName(field.genericArgument);
                if (argument != null) fieldType += "<" + argument + ">";
            }
            source.append(childIndent).append("public ");
            if (field.staticMember || type.interfaceType) source.append("static ");
            source.append(fieldType).append(' ').append(field.name);
            if (type.interfaceType) source.append(" = ").append(defaultValue(fieldType));
            source.append(";\n");
        }

        Map<String, MethodModel> methods = new LinkedHashMap<>(type.methods);
        if (!type.interfaceType) {
            for (String interfaceName : type.interfaces) {
                inheritInterfaceMethods(methods, registry.types.get(interfaceName), registry, new HashSet<>());
            }
        }
        for (MethodModel method : methods.values()) {
            renderMethod(source, type, method, childIndent);
        }

        for (TypeModel child : directChildren(type.binaryName, registry)) {
            if (!validIdentifier(nestedSimpleName(child.binaryName))) continue;
            source.append('\n');
            renderType(source, child, registry, generatedTopLevels, childIndent, false);
        }
        source.append(indent).append("}\n");
    }

    private static void inheritInterfaceMethods(
            Map<String, MethodModel> methods,
            TypeModel interfaceType,
            Registry registry,
            Set<String> seen) {
        if (interfaceType == null || !seen.add(interfaceType.binaryName)) return;
        for (MethodModel method : interfaceType.methods.values()) {
            if (!method.staticMember && !method.name.startsWith("<")) {
                methods.putIfAbsent(method.key(), method.asConcrete());
            }
        }
        for (String parent : interfaceType.interfaces) {
            inheritInterfaceMethods(methods, registry.types.get(parent), registry, seen);
        }
    }

    private static void renderMethod(
            StringBuilder source,
            TypeModel owner,
            MethodModel method,
            String indent) {
        MethodDescriptor descriptor = parseMethodDescriptor(method.descriptor);
        if (descriptor == null) return;
        if ("<clinit>".equals(method.name)) return;

        if ("<init>".equals(method.name)) {
            if (owner.interfaceType) return;
            source.append(indent).append("public ").append(nestedSimpleName(owner.binaryName));
        } else {
            if (!validIdentifier(method.name)) return;
            source.append(indent).append("public ");
            if (method.staticMember) source.append("static ");
            source.append(descriptor.returnType).append(' ').append(method.name);
        }
        source.append('(');
        for (int index = 0; index < descriptor.parameters.size(); index++) {
            if (index > 0) source.append(", ");
            String parameterType = descriptor.parameters.get(index);
            if (owner.genericListener && "register".equals(method.name)
                    && index == 0 && "java.lang.Object".equals(parameterType)) {
                parameterType = "T";
            }
            source.append(parameterType).append(" p").append(index);
        }
        source.append(')');

        boolean abstractInterfaceMethod = owner.interfaceType && !method.staticMember;
        if (abstractInterfaceMethod) {
            source.append(";\n");
            return;
        }
        source.append(" {");
        if (!"void".equals(descriptor.returnType) && !"<init>".equals(method.name)) {
            source.append(" return ").append(defaultValue(descriptor.returnType)).append(';');
        }
        source.append(" }\n");
    }

    private static List<TypeModel> directChildren(String parent, Registry registry) {
        List<TypeModel> result = new ArrayList<>();
        String prefix = parent + "$";
        for (TypeModel candidate : registry.types.values()) {
            if (!candidate.binaryName.startsWith(prefix)) continue;
            String remainder = candidate.binaryName.substring(prefix.length());
            if (!remainder.isEmpty() && remainder.indexOf('$') < 0 && validIdentifier(remainder)) {
                result.add(candidate);
            }
        }
        result.sort((left, right) -> left.binaryName.compareTo(right.binaryName));
        return result;
    }

    private static String defaultValue(String sourceType) {
        int generic = sourceType.indexOf('<');
        String base = generic < 0 ? sourceType : sourceType.substring(0, generic);
        if (base.endsWith("[]") || base.contains(".")) return "null";
        return switch (base) {
            case "boolean" -> "false";
            case "byte", "short", "int" -> "0";
            case "char" -> "'\\0'";
            case "long" -> "0L";
            case "float" -> "0.0F";
            case "double" -> "0.0D";
            default -> "null";
        };
    }

    private static String sourceDescriptorType(String descriptor) {
        TypeCursor cursor = new TypeCursor(descriptor);
        String type = readSourceType(cursor, true);
        return type != null && cursor.index == descriptor.length() ? type : null;
    }

    private static MethodDescriptor parseMethodDescriptor(String descriptor) {
        if (descriptor == null || descriptor.isEmpty() || descriptor.charAt(0) != '(') return null;
        TypeCursor cursor = new TypeCursor(descriptor);
        cursor.index = 1;
        List<String> parameters = new ArrayList<>();
        while (cursor.index < descriptor.length() && descriptor.charAt(cursor.index) != ')') {
            String parameter = readSourceType(cursor, false);
            if (parameter == null) return null;
            parameters.add(parameter);
        }
        if (cursor.index >= descriptor.length() || descriptor.charAt(cursor.index++) != ')') return null;
        String returnType = readSourceType(cursor, true);
        if (returnType == null || cursor.index != descriptor.length()) return null;
        return new MethodDescriptor(parameters, returnType);
    }

    private static String readSourceType(TypeCursor cursor, boolean allowVoid) {
        int dimensions = 0;
        while (cursor.index < cursor.descriptor.length()
                && cursor.descriptor.charAt(cursor.index) == '[') {
            dimensions++;
            cursor.index++;
        }
        if (cursor.index >= cursor.descriptor.length()) return null;
        char kind = cursor.descriptor.charAt(cursor.index++);
        String type = switch (kind) {
            case 'B' -> "byte";
            case 'C' -> "char";
            case 'D' -> "double";
            case 'F' -> "float";
            case 'I' -> "int";
            case 'J' -> "long";
            case 'S' -> "short";
            case 'Z' -> "boolean";
            case 'V' -> allowVoid && dimensions == 0 ? "void" : null;
            case 'L' -> {
                int end = cursor.descriptor.indexOf(';', cursor.index);
                if (end < 0) yield null;
                String binaryName = cursor.descriptor.substring(cursor.index, end);
                cursor.index = end + 1;
                yield sourceTypeName(binaryName);
            }
            default -> null;
        };
        if (type == null || ("void".equals(type) && dimensions > 0)) return null;
        return type + "[]".repeat(dimensions);
    }

    private static String sourceTypeName(String binaryName) {
        if (!validBinaryName(binaryName)) return null;
        StringBuilder result = new StringBuilder(binaryName.length());
        for (int index = 0; index < binaryName.length(); index++) {
            char current = binaryName.charAt(index);
            result.append(current == '/' || current == '$' ? '.' : current);
        }
        return result.toString();
    }

    private static String objectReturnType(String descriptor) {
        if (descriptor == null) return null;
        int close = descriptor.indexOf(')');
        if (close < 0) return null;
        int start = close + 1;
        while (start < descriptor.length() && descriptor.charAt(start) == '[') start++;
        if (start >= descriptor.length() || descriptor.charAt(start) != 'L') return null;
        int end = descriptor.indexOf(';', start + 1);
        if (end < 0 || end != descriptor.length() - 1) return null;
        String binaryName = descriptor.substring(start + 1, end);
        return validBinaryName(binaryName) ? binaryName : null;
    }

    private static boolean validMethodDescriptor(String descriptor) {
        return parseMethodDescriptor(descriptor) != null;
    }

    private static String packageName(String binaryName) {
        int slash = binaryName.lastIndexOf('/');
        return slash < 0 ? "" : binaryName.substring(0, slash);
    }

    private static String topLevelName(String binaryName) {
        int dollar = binaryName.indexOf('$', binaryName.lastIndexOf('/') + 1);
        return dollar < 0 ? binaryName : binaryName.substring(0, dollar);
    }

    private static String nestedSimpleName(String binaryName) {
        int slash = binaryName.lastIndexOf('/');
        int dollar = binaryName.lastIndexOf('$');
        int delimiter = Math.max(slash, dollar);
        return binaryName.substring(delimiter + 1);
    }

    private static boolean validBinaryName(String value) {
        if (value == null || value.isEmpty() || value.startsWith("[") || value.contains("..")) {
            return false;
        }
        String[] packageParts = value.split("/", -1);
        for (int packageIndex = 0; packageIndex < packageParts.length; packageIndex++) {
            String packagePart = packageParts[packageIndex];
            if (packagePart.isEmpty()) return false;
            if (packageIndex == packageParts.length - 1) {
                String[] typeParts = packagePart.split("\\$", -1);
                if (!validIdentifier(typeParts[0])) return false;
                                                                                    
                for (int part = 1; part < typeParts.length; part++) {
                    if (!SourceVersion.isIdentifier("_" + typeParts[part])) return false;
                    if (SourceVersion.isKeyword(typeParts[part]) || typeParts[part].isEmpty()) return false;
                }
            } else if (!validIdentifier(packagePart)) {
                return false;
            }
        }
        return true;
    }

    private static boolean validIdentifier(String value) {
        return value != null && SourceVersion.isIdentifier(value) && !SourceVersion.isKeyword(value);
    }

    private static int unsignedShort(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xff) << 8) | (bytes[offset + 1] & 0xff);
    }

    private static int signedInt(byte[] bytes, int offset) {
        return (bytes[offset] << 24)
            | ((bytes[offset + 1] & 0xff) << 16)
            | ((bytes[offset + 2] & 0xff) << 8)
            | (bytes[offset + 3] & 0xff);
    }

    private static final class Registry {
        private final Map<String, TypeModel> types = new LinkedHashMap<>();
        private int members;

        TypeModel type(String binaryName) {
            if (!validBinaryName(binaryName)) {
                throw new IllegalArgumentException("Invalid dependency class name.");
            }
            TypeModel existing = this.types.get(binaryName);
            if (existing != null) return existing;
            if (this.types.size() >= MAX_TYPES * 4) {
                throw new IllegalStateException("The source references too many dependency types.");
            }
            TypeModel created = new TypeModel(binaryName);
            this.types.put(binaryName, created);
            String topLevel = topLevelName(binaryName);
            if (!topLevel.equals(binaryName) && !this.types.containsKey(topLevel)) {
                this.types.put(topLevel, new TypeModel(topLevel));
            }
            return created;
        }

        TypeModel markInterface(String binaryName) {
            TypeModel type = type(binaryName);
            type.interfaceType = true;
            return type;
        }

        TypeModel markClass(String binaryName) {
            return type(binaryName);
        }

        void ensureDescriptorType(String binaryNameOrDescriptor) {
            if (binaryNameOrDescriptor == null || binaryNameOrDescriptor.isEmpty()) return;
            if (binaryNameOrDescriptor.charAt(0) == '[') {
                collectDescriptor(binaryNameOrDescriptor);
            } else if (validBinaryName(binaryNameOrDescriptor)) {
                type(binaryNameOrDescriptor);
            }
        }

        void collectDescriptor(String descriptor) {
            if (descriptor == null) return;
            for (int index = 0; index < descriptor.length(); index++) {
                if (descriptor.charAt(index) != 'L') continue;
                int end = descriptor.indexOf(';', index + 1);
                if (end < 0) return;
                String binaryName = descriptor.substring(index + 1, end);
                if (validBinaryName(binaryName)) type(binaryName);
                index = end;
            }
        }

        void addField(ConstantPool pool, int poolIndex, boolean staticMember) {
            Constant reference = pool.at(poolIndex);
            if (reference == null || reference.tag != CONSTANT_FIELDREF) return;
            String owner = pool.className(reference.first);
            NameAndType nameAndType = pool.nameAndType(reference.second);
            if (!validBinaryName(owner) || !validIdentifier(nameAndType.name)) return;
            TypeModel type = type(owner);
            String key = nameAndType.name + ':' + nameAndType.descriptor;
            FieldModel field = type.fields.get(key);
            if (field == null) {
                checkMemberLimit();
                field = new FieldModel(nameAndType.name, nameAndType.descriptor, staticMember);
                type.fields.put(key, field);
            } else {
                field.staticMember |= staticMember;
            }
            collectDescriptor(nameAndType.descriptor);
        }

        MemberReference addMethod(ConstantPool pool, int poolIndex, boolean staticMember) {
            MemberReference reference = pool.memberReference(poolIndex);
            if (reference == null || !validBinaryName(reference.owner)) return null;
            TypeModel type = reference.interfaceOwner
                ? markInterface(reference.owner)
                : markClass(reference.owner);
            if ("<init>".equals(reference.name)) type.interfaceType = false;
            if (validIdentifier(reference.name) || "<init>".equals(reference.name)) {
                checkMemberLimit();
                type.addMethod(reference.name, reference.descriptor, staticMember);
            }
            collectDescriptor(reference.descriptor);
            return reference;
        }

        void bindFieldGeneric(ConstantPool pool, int fieldIndex, String listenerType) {
            Constant reference = pool.at(fieldIndex);
            if (reference == null || reference.tag != CONSTANT_FIELDREF) return;
            String owner = pool.className(reference.first);
            NameAndType nameAndType = pool.nameAndType(reference.second);
            TypeModel ownerType = this.types.get(owner);
            if (ownerType == null) return;
            FieldModel field = ownerType.fields.get(nameAndType.name + ':' + nameAndType.descriptor);
            if (field == null || !validBinaryName(listenerType)) return;
            String eventType = objectFieldType(nameAndType.descriptor);
            TypeModel event = this.types.get(eventType);
            if (event == null) return;
            markInterface(listenerType);
            field.genericArgument = listenerType;
            event.genericListener = true;
        }

        void finishInference() {
            for (TypeModel owner : this.types.values()) {
                if (!owner.interfaceType) continue;
                for (MethodModel method : owner.methods.values()) {
                    if (!method.staticMember) continue;
                    String returned = objectReturnType(method.descriptor);
                    TypeModel returnedType = this.types.get(returned);
                    if (returnedType != null && !returnedType.interfaceType
                            && !returnedType.binaryName.equals(owner.binaryName)) {
                        returnedType.interfaces.add(owner.binaryName);
                    }
                }
            }
        }

        private void checkMemberLimit() {
            this.members++;
            if (this.members > MAX_MEMBERS) {
                throw new IllegalStateException("The source references too many dependency members.");
            }
        }
    }

    private static String objectFieldType(String descriptor) {
        if (descriptor != null && descriptor.startsWith("L") && descriptor.endsWith(";")) {
            String binaryName = descriptor.substring(1, descriptor.length() - 1);
            return validBinaryName(binaryName) ? binaryName : null;
        }
        return null;
    }

    private static final class TypeModel {
        final String binaryName;
        final Map<String, FieldModel> fields = new LinkedHashMap<>();
        final Map<String, MethodModel> methods = new LinkedHashMap<>();
        final Set<String> interfaces = new LinkedHashSet<>();
        boolean interfaceType;
        boolean genericListener;

        TypeModel(String binaryName) {
            this.binaryName = binaryName;
        }

        void addMethod(String name, String descriptor, boolean staticMember) {
            MethodModel method = new MethodModel(name, descriptor, staticMember);
            MethodModel existing = this.methods.get(method.key());
            if (existing == null) {
                this.methods.put(method.key(), method);
            } else {
                existing.staticMember |= staticMember;
            }
        }
    }

    private static final class FieldModel {
        final String name;
        final String descriptor;
        boolean staticMember;
        String genericArgument;

        FieldModel(String name, String descriptor, boolean staticMember) {
            this.name = name;
            this.descriptor = descriptor;
            this.staticMember = staticMember;
        }
    }

    private static final class MethodModel {
        final String name;
        final String descriptor;
        boolean staticMember;

        MethodModel(String name, String descriptor, boolean staticMember) {
            this.name = name;
            this.descriptor = descriptor;
            this.staticMember = staticMember;
        }

        String key() {
            return this.name + ':' + this.descriptor;
        }

        MethodModel asConcrete() {
            return new MethodModel(this.name, this.descriptor, this.staticMember);
        }
    }

    private static final class ConstantPool {
        private final Constant[] constants;

        ConstantPool(Constant[] constants) {
            this.constants = constants;
        }

        static ConstantPool read(Reader reader) throws IOException {
            int count = reader.u2();
            Constant[] constants = new Constant[count];
            for (int index = 1; index < count; index++) {
                int tag = reader.u1();
                switch (tag) {
                    case CONSTANT_UTF8 -> constants[index] = Constant.text(reader.modifiedUtf8());
                    case 3, 4 -> {
                        constants[index] = new Constant(tag, 0, 0, null);
                        reader.skip(4);
                    }
                    case 5, 6 -> {
                        constants[index] = new Constant(tag, 0, 0, null);
                        reader.skip(8);
                        index++;
                    }
                    case CONSTANT_CLASS, 8, CONSTANT_METHOD_TYPE, 19, 20 ->
                        constants[index] = new Constant(tag, reader.u2(), 0, null);
                    case CONSTANT_FIELDREF, CONSTANT_METHODREF, CONSTANT_INTERFACE_METHODREF,
                            CONSTANT_NAME_AND_TYPE, 17, CONSTANT_INVOKE_DYNAMIC ->
                        constants[index] = new Constant(tag, reader.u2(), reader.u2(), null);
                    case CONSTANT_METHOD_HANDLE ->
                        constants[index] = new Constant(tag, reader.u1(), reader.u2(), null);
                    default -> throw new IOException("The selected class has an unknown constant-pool entry.");
                }
            }
            return new ConstantPool(constants);
        }

        Constant at(int index) {
            return index > 0 && index < this.constants.length ? this.constants[index] : null;
        }

        String utf8(int index) {
            Constant constant = at(index);
            return constant != null && constant.tag == CONSTANT_UTF8 ? constant.text : "";
        }

        String className(int index) {
            Constant constant = at(index);
            return constant != null && constant.tag == CONSTANT_CLASS ? utf8(constant.first) : "";
        }

        List<String> classNames() {
            List<String> names = new ArrayList<>();
            for (int index = 1; index < this.constants.length; index++) {
                Constant constant = this.constants[index];
                if (constant != null && constant.tag == CONSTANT_CLASS) {
                    names.add(utf8(constant.first));
                }
            }
            return names;
        }

        NameAndType nameAndType(int index) {
            Constant constant = at(index);
            if (constant == null || constant.tag != CONSTANT_NAME_AND_TYPE) {
                return new NameAndType("", "");
            }
            return new NameAndType(utf8(constant.first), utf8(constant.second));
        }

        MemberReference memberReference(int index) {
            Constant constant = at(index);
            if (constant == null || (constant.tag != CONSTANT_METHODREF
                    && constant.tag != CONSTANT_INTERFACE_METHODREF)) {
                return null;
            }
            NameAndType nameAndType = nameAndType(constant.second);
            return new MemberReference(
                className(constant.first),
                nameAndType.name,
                nameAndType.descriptor,
                constant.tag == CONSTANT_INTERFACE_METHODREF
            );
        }

        MemberReference methodHandleReference(int index) {
            Constant handle = at(index);
            return handle != null && handle.tag == CONSTANT_METHOD_HANDLE
                ? memberReference(handle.second)
                : null;
        }
    }

    private static final class Reader {
        private final byte[] bytes;
        private int offset;

        Reader(byte[] bytes) {
            this.bytes = bytes;
        }

        int u1() throws IOException {
            need(1);
            return this.bytes[this.offset++] & 0xff;
        }

        int u2() throws IOException {
            need(2);
            int value = unsignedShort(this.bytes, this.offset);
            this.offset += 2;
            return value;
        }

        int u4() throws IOException {
            need(4);
            int value = signedInt(this.bytes, this.offset);
            this.offset += 4;
            return value;
        }

        int length() throws IOException {
            int value = u4();
            if (value < 0) throw new IOException("A JVM attribute exceeds the browser compiler limit.");
            return value;
        }

        byte[] bytes(int length) throws IOException {
            need(length);
            byte[] result = Arrays.copyOfRange(this.bytes, this.offset, this.offset + length);
            this.offset += length;
            return result;
        }

        void skip(int length) throws IOException {
            need(length);
            this.offset += length;
        }

        String modifiedUtf8() throws IOException {
            int length = u2();
            need(length);
            char[] output = new char[length];
            int outputLength = 0;
            int end = this.offset + length;
            while (this.offset < end) {
                int first = this.bytes[this.offset++] & 0xff;
                if ((first & 0x80) == 0) {
                    output[outputLength++] = (char) first;
                } else if ((first & 0xe0) == 0xc0) {
                    if (this.offset >= end) throw new IOException("Malformed JVM UTF-8 text.");
                    int second = this.bytes[this.offset++] & 0x3f;
                    output[outputLength++] = (char) (((first & 0x1f) << 6) | second);
                } else if ((first & 0xf0) == 0xe0) {
                    if (this.offset + 1 >= end) throw new IOException("Malformed JVM UTF-8 text.");
                    int second = this.bytes[this.offset++] & 0x3f;
                    int third = this.bytes[this.offset++] & 0x3f;
                    output[outputLength++] = (char) (((first & 0x0f) << 12) | (second << 6) | third);
                } else {
                    throw new IOException("Malformed JVM UTF-8 text.");
                }
            }
            return new String(output, 0, outputLength);
        }

        private void need(int length) throws IOException {
            if (length < 0 || this.offset > this.bytes.length - length) {
                throw new IOException("A selected JVM class file is truncated.");
            }
        }
    }

    private static final class PhantomUnit implements ICompilationUnit {
        private final char[] contents;
        private final char[] fileName;
        private final char[] mainTypeName;
        private final char[][] packageName;

        PhantomUnit(String source, String fileName, String binaryName) {
            this.contents = source.toCharArray();
            this.fileName = fileName.toCharArray();
            String[] parts = binaryName.split("/");
            this.mainTypeName = parts[parts.length - 1].toCharArray();
            this.packageName = new char[Math.max(0, parts.length - 1)][];
            for (int index = 0; index < this.packageName.length; index++) {
                this.packageName[index] = parts[index].toCharArray();
            }
        }

        @Override
        public char[] getContents() {
            return this.contents;
        }

        @Override
        public char[] getFileName() {
            return this.fileName;
        }

        @Override
        public char[] getMainTypeName() {
            return this.mainTypeName;
        }

        @Override
        public char[][] getPackageName() {
            return this.packageName;
        }

        @Override
        public ModuleBinding module(LookupEnvironment environment) {
            return environment.UnNamedModule;
        }
    }

    private record Constant(int tag, int first, int second, String text) {
        static Constant text(String value) {
            return new Constant(CONSTANT_UTF8, 0, 0, value);
        }
    }

    private record NameAndType(String name, String descriptor) {
    }

    private record MemberReference(
            String owner,
            String name,
            String descriptor,
            boolean interfaceOwner) {
    }

    private record DeclaredMethod(int access, String name, String descriptor) {
    }

    private record BootstrapMethod(int methodHandle, int[] arguments) {
    }

    private record ListenerBinding(int fieldIndex, int dynamicIndex) {
    }

    private record MethodDescriptor(List<String> parameters, String returnType) {
    }

    private static final class TypeCursor {
        final String descriptor;
        int index;

        TypeCursor(String descriptor) {
            this.descriptor = descriptor;
        }
    }
}
