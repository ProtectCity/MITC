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
 * Replaces the @Overwrite in CopycatWing's MixinBlockSubLevelLiftProvider
 * with a HEAD @Inject + cancel gate, so windtunnel can inject into the same
 * sable method (sable$contributeLiftAndDrag).
 *
 * The original @Overwrite method body was verified to be identical to
 * sable 2.0.7 BlockSubLevelLiftProvider.sable$contributeLiftAndDrag except
 * for the prepended guard:
 *     if (!Copycat_wing.copycat_wing$isLiftEnabled(ctx.state())) return;
 */
public class PatchCopycatWing {
    static final String OWNER = "com/mumu17/copycat_wing/mixin/MixinBlockSubLevelLiftProvider";
    static final String TARGET_NAME = "sable$contributeLiftAndDrag";
    static final String TARGET_DESC =
        "(Ldev/ryanhcode/sable/api/block/BlockSubLevelLiftProvider$LiftProviderContext;" +
        "Ldev/ryanhcode/sable/sublevel/ServerSubLevel;" +
        "Ldev/ryanhcode/sable/companion/math/Pose3d;D" +
        "Lorg/joml/Vector3dc;Lorg/joml/Vector3dc;Lorg/joml/Vector3d;Lorg/joml/Vector3d;" +
        "Ldev/ryanhcode/sable/api/block/BlockSubLevelLiftProvider$LiftProviderGroup;)V";
    static final String HANDLER_NAME = "copycatwing$gate";
    static final String HANDLER_DESC = TARGET_DESC.substring(0, TARGET_DESC.length() - 2)
        + "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V";

    public static void main(String[] args) throws Exception {
        byte[] in = Files.readAllBytes(Paths.get(args[0]));
        ClassReader cr = new ClassReader(in);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            boolean removed = false;

            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                if (name.equals(TARGET_NAME) && desc.equals(TARGET_DESC)) {
                    removed = true;
                    return null;
                }
                return super.visitMethod(access, name, desc, sig, ex);
            }

            @Override
            public void visitEnd() {
                if (!removed) throw new IllegalStateException("target @Overwrite method not found");
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PRIVATE, HANDLER_NAME, HANDLER_DESC, null, null);
                AnnotationVisitor av = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
                AnnotationVisitor arr = av.visitArray("method");
                arr.visit(null, TARGET_NAME + TARGET_DESC);
                arr.visitEnd();
                AnnotationVisitor at = av.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/at/At;");
                at.visit("value", "HEAD");
                at.visitEnd();
                av.visit("cancellable", Boolean.TRUE);
                av.visit("require", 1);
                av.visitEnd();

                mv.visitCode();
                mv.visitVarInsn(Opcodes.ALOAD, 1);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL,
                    "dev/ryanhcode/sable/api/block/BlockSubLevelLiftProvider$LiftProviderContext",
                    "state", "()Lnet/minecraft/world/level/block/state/BlockState;", false);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC,
                    "com/mumu17/copycat_wing/Copycat_wing",
                    "copycat_wing$isLiftEnabled", "(Lnet/minecraft/world/level/block/state/BlockState;)Z", false);
                Label skip = new Label();
                mv.visitJumpInsn(Opcodes.IFNE, skip);
                mv.visitVarInsn(Opcodes.ALOAD, 11);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE,
                    "org/spongepowered/asm/mixin/injection/callback/CallbackInfo",
                    "cancel", "()V", true);
                mv.visitLabel(skip);
                mv.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                mv.visitInsn(Opcodes.RETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
                super.visitEnd();
            }
        };
        cr.accept(cv, 0);
        Files.write(Paths.get(args[1]), cw.toByteArray());
        System.out.println("patched ok -> " + args[1]);
    }
}
