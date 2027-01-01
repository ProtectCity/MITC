import java.nio.file.*;
import jdk.internal.org.objectweb.asm.*;
public class RenameGate {
    public static void main(String[] a) throws Exception {
        byte[] in = Files.readAllBytes(Paths.get(a[0]));
        ClassReader cr = new ClassReader(in);
        ClassWriter cw = new ClassWriter(0);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override public void visit(int v, int acc, String name, String sig, String sup, String[] itf) {
                super.visit(v, acc, "com/mitc/compat/mixin/SableLiftGateMixin", sig, sup, itf);
            }
        };
        cr.accept(cv, 0);
        Files.write(Paths.get(a[1]), cw.toByteArray());
        System.out.println("renamed -> " + a[1]);
    }
}
