package io.pzstorm.storm.patch.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.client.ballisticsboneclamp.BallisticsBoneClamp;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;
import zombie.core.skinnedmodel.model.SkeletonBone;

/**
 * Verifies that {@link BallisticsTargetBoneCountClampPatch} weaves the clamp into {@code
 * BallisticsTarget.initialize()} and that the clamp caps at the ragdoll bone count.
 *
 * <p>Detection signal: the inlined advice calls {@code BallisticsBoneClamp.clamp} via INVOKESTATIC
 * and stores the result with PUTFIELD {@code numberOfBones}. Vanilla has one such PUTFIELD and no
 * helper call.
 */
class BallisticsTargetBoneCountClampPatchTest implements UnitTest {

    private static final String TARGET_CLASS = "zombie/core/physics/BallisticsTarget";
    private static final String HELPER_OWNER =
            "io/pzstorm/storm/advice/client/ballisticsboneclamp/BallisticsBoneClamp";
    private static final String HELPER_METHOD = "clamp";
    private static final String METHOD = "initialize";
    private static final String FIELD = "numberOfBones";

    @Test
    void patchWeavesClampIntoInitialize() throws Exception {
        byte[] rawClass = readClassBytes(TARGET_CLASS + ".class");
        byte[] transformed = new BallisticsTargetBoneCountClampPatch().transform(rawClass);
        assertNotNull(transformed);

        int[] vanilla = countInInitialize(rawClass);
        int[] patched = countInInitialize(transformed);
        assertEquals(0, vanilla[0], "Vanilla initialize() should not call the clamp helper");
        assertEquals(1, patched[0], "Patched initialize() must call the clamp helper once");
        assertEquals(
                vanilla[1] + 1,
                patched[1],
                "Patched initialize() must store the clamped count back into " + FIELD);
    }

    @Test
    void clampCapsAtSkeletonBoneCount() {
        int max = SkeletonBone.count();
        assertEquals(max, BallisticsBoneClamp.clamp(45));
        assertEquals(max, BallisticsBoneClamp.clamp(max));
        assertEquals(max - 1, BallisticsBoneClamp.clamp(max - 1));
        assertEquals(-1, BallisticsBoneClamp.clamp(-1));
    }

    private byte[] readClassBytes(String resourcePath) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(is, resourcePath + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    /** Returns {helper calls, numberOfBones stores} found in {@code initialize()}. */
    private static int[] countInInitialize(byte[] classBytes) {
        int[] hits = new int[2];
        new ClassReader(classBytes)
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String name,
                                    String descriptor,
                                    String signature,
                                    String[] exceptions) {
                                if (!METHOD.equals(name) || !"()Z".equals(descriptor)) {
                                    return null;
                                }
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String owner,
                                            String mName,
                                            String mDesc,
                                            boolean isInterface) {
                                        if (opcode == Opcodes.INVOKESTATIC
                                                && HELPER_OWNER.equals(owner)
                                                && HELPER_METHOD.equals(mName)) {
                                            hits[0]++;
                                        }
                                    }

                                    @Override
                                    public void visitFieldInsn(
                                            int opcode, String owner, String fName, String fDesc) {
                                        if (opcode == Opcodes.PUTFIELD && FIELD.equals(fName)) {
                                            hits[1]++;
                                        }
                                    }
                                };
                            }
                        },
                        ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        return hits;
    }
}
