package org.jarscanner.ide;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import software.coley.cafedude.classfile.ClassFile;
import software.coley.cafedude.io.ClassFileReader;
import software.coley.cafedude.io.ClassFileWriter;
import software.coley.cafedude.transform.IllegalStrippingTransformer;

                                                                                                           
final class Repair {
    static boolean readable(byte[] data) {
        try {
            new ClassReader(data).accept(new ClassNode(), 0);
            return true;
        } catch (RuntimeException | Error damaged) {
            return false;
        }
    }

                                    
    static byte[] repair(byte[] data) {
        try {
            ClassFile type = new ClassFileReader().read(data);
            new IllegalStrippingTransformer(type).transform();
            byte[] out = new ClassFileWriter().write(type);
            if (readable(out)) return out;
            data = out;
        } catch (Exception | Error hopeless) {
                                                      
        }
        for (int skip : new int[] {ClassReader.SKIP_DEBUG, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG}) {
            try {
                ClassWriter writer = new ClassWriter(0);
                new ClassReader(data).accept(new ClassVisitor(Opcodes.ASM9, writer) {}, skip);
                byte[] out = writer.toByteArray();
                if (readable(out)) return out;
            } catch (RuntimeException | Error hopeless) {
                                                   
            }
        }
        return new byte[0];
    }
}
