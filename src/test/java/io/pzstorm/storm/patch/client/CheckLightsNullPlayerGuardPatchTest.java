package io.pzstorm.storm.patch.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.Label;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

class CheckLightsNullPlayerGuardPatchTest implements UnitTest {

    private static final String TARGET = "zombie.iso.LightingJNI";

    @Test
    void addsOneNullBranch() throws Exception {
        byte[] raw = rawClass();
        byte[] patched = new CheckLightsNullPlayerGuardPatch().transform(raw);

        assertEquals(nullBranches(raw) + 1, nullBranches(patched));
    }

    /** {@code getDeclaredMethods} links the class, which runs the bytecode verifier. */
    @Test
    void passesTheVerifier() throws Exception {
        byte[] patched = new CheckLightsNullPlayerGuardPatch().transform(rawClass());
        ClassLoader loader =
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve)
                            throws ClassNotFoundException {
                        if (!TARGET.equals(name)) {
                            return super.loadClass(name, resolve);
                        }
                        Class<?> loaded = findLoadedClass(name);
                        return loaded != null
                                ? loaded
                                : defineClass(name, patched, 0, patched.length);
                    }
                };

        Class<?> type = Class.forName(TARGET, false, loader);

        assertEquals(loader, type.getClassLoader());
        assertNotNull(type.getDeclaredMethods());
    }

    private byte[] rawClass() throws Exception {
        String path = TARGET.replace('.', '/') + ".class";
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(is, path);
            return is.readAllBytes();
        }
    }

    private static int nullBranches(byte[] classBytes) {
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
                                if (!"checkLights".equals(name)) {
                                    return null;
                                }
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitJumpInsn(int opcode, Label label) {
                                        if (opcode == Opcodes.IFNULL) {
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
