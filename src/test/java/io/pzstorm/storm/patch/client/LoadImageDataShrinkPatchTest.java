package io.pzstorm.storm.patch.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/**
 * Verifies that the two halves of the worker-side texture downscale land on {@code
 * TextureIDAssetManager.startLoading} and {@code FileTask_LoadImageData.call}.
 */
class LoadImageDataShrinkPatchTest implements UnitTest {

    private static final String HELPER_OWNER =
            "io/pzstorm/storm/advice/client/texturedownscale/WorkerTextureDownscale";

    @Test
    void shrinkLandsOnTheWorkerCall() throws Exception {
        byte[] rawClass = readClassBytes("zombie/asset/FileTask_LoadImageData.class");
        byte[] transformed = new LoadImageDataShrinkPatch().transform(rawClass);
        assertNotNull(transformed);

        String desc = "()Ljava/lang/Object;";
        assertEquals(0, countHelperCalls(rawClass, "call", desc, "shrink"));
        assertTrue(countHelperCalls(transformed, "call", desc, "shrink") >= 1);
    }

    @Test
    void flagsAreRememberedWhenALoadStarts() throws Exception {
        byte[] rawClass = readClassBytes("zombie/core/textures/TextureIDAssetManager.class");
        byte[] transformed = new TextureLoadRememberFlagsPatch().transform(rawClass);
        assertNotNull(transformed);

        String desc = "(Lzombie/asset/Asset;)V";
        assertEquals(0, countHelperCalls(rawClass, "startLoading", desc, "remember"));
        assertEquals(1, countHelperCalls(transformed, "startLoading", desc, "remember"));
    }

    private byte[] readClassBytes(String resourcePath) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(is, resourcePath + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static int countHelperCalls(
            byte[] classBytes, String method, String desc, String helperMethod) {
        int[] hits = new int[1];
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
                                if (!method.equals(name) || !desc.equals(descriptor)) {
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
                                                && helperMethod.equals(mName)) {
                                            hits[0]++;
                                        }
                                    }
                                };
                            }
                        },
                        ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        return hits[0];
    }
}
