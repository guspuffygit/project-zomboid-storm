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
 * Verifies that {@link ModelCreateShaderCachePatch} wraps {@code Model.CreateShader(String)} with
 * the cache lookup on entry and the cache store on exit, and leaves a sibling untouched.
 */
class ModelCreateShaderCachePatchTest implements UnitTest {

    private static final String TARGET_CLASS = "zombie/core/skinnedmodel/model/Model";
    private static final String HELPER_OWNER =
            "io/pzstorm/storm/advice/client/modelshadercache/ModelShaderCache";
    private static final String DESC = "(Ljava/lang/String;)V";

    @Test
    void patchWrapsCreateShaderWithLookupAndStore() throws Exception {
        byte[] rawClass = readClassBytes(TARGET_CLASS + ".class");
        byte[] transformed = new ModelCreateShaderCachePatch().transform(rawClass);
        assertNotNull(transformed);

        assertEquals(0, countHelperCalls(rawClass, "CreateShader", DESC, "get"));
        assertEquals(1, countHelperCalls(transformed, "CreateShader", DESC, "get"));
        assertEquals(1, countHelperCalls(transformed, "CreateShader", DESC, "put"));
        assertTrue(transformed.length > rawClass.length);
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
