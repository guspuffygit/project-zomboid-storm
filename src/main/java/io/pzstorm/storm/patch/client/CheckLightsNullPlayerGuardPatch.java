package io.pzstorm.storm.patch.client;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.description.field.FieldDescription;
import net.bytebuddy.description.field.FieldList;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.Label;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Adds {@code if (p == null) continue;} to the player loop in {@code
 * LightingJNI.checkLights()}, which otherwise throws every frame while {@code GameClient.players}
 * holds a null.
 *
 * <p>Fails soft. A changed loop throws here, and the client then loads the class without this
 * patch.
 */
public class CheckLightsNullPlayerGuardPatch extends StormClassTransformer {

    private static final String PLAYER = "zombie/characters/IsoPlayer";

    public CheckLightsNullPlayerGuardPatch() {
        super("zombie.iso.LightingJNI");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                new AsmVisitorWrapper.AbstractBase() {
                    @Override
                    public ClassVisitor wrap(
                            TypeDescription instrumentedType,
                            ClassVisitor classVisitor,
                            Implementation.Context implementationContext,
                            TypePool pool,
                            FieldList<FieldDescription.InDefinedShape> fields,
                            MethodList<?> methods,
                            int writerFlags,
                            int readerFlags) {
                        return new CheckLightsFinder(classVisitor);
                    }
                });
    }

    private static final class CheckLightsFinder extends ClassVisitor {

        private int guards;

        CheckLightsFinder(ClassVisitor delegate) {
            super(Opcodes.ASM9, delegate);
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String desc, String signature, String[] exceptions) {
            MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
            if (!"checkLights".equals(name) || !"()V".equals(desc)) {
                return mv;
            }
            return new NullGuard(mv, this);
        }

        @Override
        public void visitEnd() {
            if (guards != 1) {
                throw new IllegalStateException(
                        "CheckLightsNullPlayerGuardPatch: expected one player loop in"
                                + " LightingJNI.checkLights, found "
                                + guards);
            }
            super.visitEnd();
        }
    }

    private static final class NullGuard extends MethodVisitor {

        private final CheckLightsFinder finder;
        private boolean listRead;
        private boolean playerRead;
        private Label nextPlayer;

        NullGuard(MethodVisitor delegate, CheckLightsFinder finder) {
            super(Opcodes.ASM9, delegate);
            this.finder = finder;
        }

        @Override
        public void visitMethodInsn(
                int opcode, String owner, String name, String desc, boolean isInterface) {
            super.visitMethodInsn(opcode, owner, name, desc, isInterface);
            boolean list = "java/util/ArrayList".equals(owner) || "java/util/List".equals(owner);
            listRead = list && "get".equals(name);
            playerRead = false;
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            super.visitTypeInsn(opcode, type);
            playerRead = listRead && opcode == Opcodes.CHECKCAST && PLAYER.equals(type);
            listRead = false;
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            super.visitVarInsn(opcode, varIndex);
            if (playerRead && opcode == Opcodes.ASTORE) {
                finder.guards++;
                nextPlayer = new Label();
                super.visitVarInsn(Opcodes.ALOAD, varIndex);
                super.visitJumpInsn(Opcodes.IFNULL, nextPlayer);
            }
            playerRead = false;
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            if (nextPlayer != null) {
                super.visitLabel(nextPlayer);
                nextPlayer = null;
            }
            super.visitIincInsn(varIndex, increment);
        }
    }
}
