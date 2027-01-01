import java.nio.file.Files;
import java.nio.file.Paths;
import jdk.internal.org.objectweb.asm.AnnotationVisitor;
import jdk.internal.org.objectweb.asm.ClassReader;
import jdk.internal.org.objectweb.asm.ClassVisitor;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.Label;
import jdk.internal.org.objectweb.asm.MethodVisitor;
import jdk.internal.org.objectweb.asm.Opcodes;

/**
 * Bytecode patches for the stripped MCEF jar (used together with McefShim.class):
 *  1) CefDownloadMixin.sinit(...)  -> just MCEFDownloadListener.INSTANCE.setDone(true); (no setupLibraryPath,
 *     no download thread -> no more network checksum fetch / stuck "MCEF is downloading" screen)
 *  2) CefUtil.init()Z             -> delegate to com.cinemamod.mcef.McefShim.init()
 */
public class PatchMcef {
    public static void main(String[] args) throws Exception {
        String cls = args[0];        // com/cinemamod/mcef/CefUtil or CefDownloadMixin (dot form)
        byte[] in = Files.readAllBytes(Paths.get(args[1]));
        String which = args[2];      // "cefutil" | "downloadmixin"
        ClassReader cr = new ClassReader(in);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                if (which.equals("cefutil") && name.equals("init") && desc.equals("()Z")) {
                    return null; // replaced in visitEnd
                }
                if (which.equals("downloadmixin") && name.equals("sinit")
                        && desc.equals("(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V")) {
                    return null;
                }
                return super.visitMethod(access, name, desc, sig, ex);
            }

            @Override
            public void visitEnd() {
                if (which.equals("cefutil")) {
                    MethodVisitor mv = super.visitMethod(Opcodes.ACC_STATIC, "init", "()Z", null, null);
                    mv.visitCode();
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "com/cinemamod/mcef/McefShim", "init", "()Z", false);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                } else {
                    MethodVisitor mv = super.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "sinit",
                            "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
                    AnnotationVisitor av = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
                    AnnotationVisitor arr = av.visitArray("method");
                    arr.visit(null, "<clinit>");
                    arr.visitEnd();
                    AnnotationVisitor at = av.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/at/At;");
                    at.visit("value", "HEAD");
                    at.visitEnd();
                    av.visitEnd();
                    mv.visitCode();
                    mv.visitFieldInsn(Opcodes.GETSTATIC, "com/cinemamod/mcef/internal/MCEFDownloadListener",
                            "INSTANCE", "Lcom/cinemamod/mcef/internal/MCEFDownloadListener;");
                    mv.visitInsn(Opcodes.ICONST_1);
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "com/cinemamod/mcef/internal/MCEFDownloadListener",
                            "setDone", "(Z)V", false);
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                }
                super.visitEnd();
            }
        };
        cr.accept(cv, 0);
        Files.write(Paths.get(args[1]), cw.toByteArray());
        System.out.println("patched " + cls + " (" + which + ")");
    }
}
