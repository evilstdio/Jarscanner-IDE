package org.jarscanner.ide;

import com.android.dx.cf.direct.DirectClassFile;
import com.android.dx.cf.direct.StdAttributeFactory;
import com.android.dx.command.dexer.DxContext;
import com.android.dx.dex.DexOptions;
import com.android.dx.dex.cf.CfOptions;
import com.android.dx.dex.cf.CfTranslator;
import com.android.dx.dex.file.DexFile;
import com.googlecode.d2j.Method;
import com.googlecode.d2j.dex.ClassVisitorFactory;
import com.googlecode.d2j.dex.DexExceptionHandler;
import com.googlecode.d2j.dex.ExDex2Asm;
import com.googlecode.d2j.dex.writer.DexFileWriter;
import com.googlecode.d2j.node.DexFileNode;
import com.googlecode.d2j.node.DexMethodNode;
import com.googlecode.d2j.reader.DexFileReader;
import com.googlecode.d2j.visitors.DexClassVisitor;
import com.googlecode.d2j.visitors.DexFileVisitor;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

                                                                                                            
final class Dex {
                                                         
    static Map<String, byte[]> read(byte[] dex) throws IOException {
        DexFileNode file = new DexFileNode();
        new DexFileReader(dex).accept(file, DexFileReader.IGNORE_READ_EXCEPTION | DexFileReader.DONT_SANITIZE_NAMES);
        ClassStore store = new ClassStore();
        ClassVisitorFactory factory = name -> {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            return new ClassVisitor(Opcodes.ASM9, writer) {
                @Override public void visitEnd() {
                    super.visitEnd();
                    byte[] data = writer.toByteArray();
                    store.put(ClassStore.nameOf(name, data) + ".class", data);
                }
            };
        };
        ExDex2Asm converter = new ExDex2Asm(new DexExceptionHandler() {
            @Override public void handleFileException(Exception error) {}

            @Override public void handleMethodTranslateException(Method method, DexMethodNode node, MethodVisitor code, Exception error) {
                code.visitTypeInsn(Opcodes.NEW, "java/lang/RuntimeException");
                code.visitInsn(Opcodes.DUP);
                code.visitLdcInsn("This method could not be converted from Android's format.");
                code.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "(Ljava/lang/String;)V", false);
                code.visitInsn(Opcodes.ATHROW);
            }
        });
        converter.convertDex(file, factory);
                                                                      
        Map<String, byte[]> classes = new TreeMap<>(store.files);
        Index index = store.index();
        classes.replaceAll((path, data) -> {
            try {
                ClassWriter writer = new Assembler.Writer(index, ClassWriter.COMPUTE_FRAMES);
                new ClassReader(data).accept(writer, ClassReader.SKIP_FRAMES);
                return writer.toByteArray();
            } catch (RuntimeException strange) {
                return data;
            }
        });
        return classes;
    }

                                                                                                                
    static byte[] write(byte[] dex, Map<String, byte[]> changed) throws IOException {
        DexFileWriter out = new DexFileWriter();
        Set<String> skip = new HashSet<>();
        changed.keySet().forEach(path -> skip.add("L" + path.substring(0, path.length() - 6) + ";"));
        int version = 0x303335;
        if (dex.length > 0) {
            DexFileReader reader = new DexFileReader(dex);
            version = Math.max(version, reader.getDexVersion());
            reader.accept(new DexFileVisitor(out) {
                @Override public DexClassVisitor visit(int access, String name, String parent, String[] interfaces) {
                    return skip.contains(name) ? null : super.visit(access, name, parent, interfaces);
                }

                @Override public void visitEnd() {}
            });
        }
        DxContext context = new DxContext(OutputStream.nullOutputStream(), OutputStream.nullOutputStream());
        DexOptions options = new DexOptions();
                                  
        options.minSdkVersion = 26;
        options.allowAllInterfaceMethodInvokes = true;
        DexFile made = new DexFile(options);
        CfOptions details = new CfOptions();
        details.strictNameCheck = false;
        for (Map.Entry<String, byte[]> e : changed.entrySet()) {
            if (e.getValue().length == 0) continue;
            DirectClassFile type = new DirectClassFile(e.getValue(), e.getKey(), false);
            type.setAttributeFactory(StdAttributeFactory.THE_ONE);
            try {
                type.getMagic();
                made.add(CfTranslator.translate(context, type, e.getValue(), details, options, made));
            } catch (RuntimeException error) {
                throw new IOException(e.getKey() + " can't be turned into Android's format: " + Main.message(error), error);
            }
        }
        if (!made.isEmpty()) {
            DexFileReader reader = new DexFileReader(made.toDex(null, false));
            version = Math.max(version, reader.getDexVersion());
            reader.accept(new DexFileVisitor(out) {
                @Override public void visitEnd() {}
            });
        }
        out.visitDexFileVersion(version);
        out.visitEnd();
        return out.toByteArray();
    }
}
