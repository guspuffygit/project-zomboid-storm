package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/** Checks the stale-link heal in {@link AnimalContainerGrowFix}. */
class AnimalContainerGrowFixTest implements UnitTest {

    @Test
    void heldAnimalStaysDeferred() {
        assertFalse(AnimalContainerGrowFix.isLoose(false, false));
    }

    @Test
    void animalOnASquareOrInTheCellIsLoose() {
        assertTrue(AnimalContainerGrowFix.isLoose(true, false));
        assertTrue(AnimalContainerGrowFix.isLoose(false, true));
        assertTrue(AnimalContainerGrowFix.isLoose(true, true));
    }

    /** {@code setContainer(null)} NPEs in {@code IsoObject}, so the heal must write the field. */
    @Test
    void handleWritesTheContainerFieldAndNeverCallsSetContainer() throws Exception {
        int[] counts = new int[2];
        new ClassReader(classBytes())
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String name,
                                    String descriptor,
                                    String signature,
                                    String[] exceptions) {
                                if (!"handle".equals(name)) {
                                    return null;
                                }
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitFieldInsn(
                                            int opcode, String owner, String fName, String fDesc) {
                                        if (opcode == Opcodes.PUTFIELD
                                                && "container".equals(fName)) {
                                            counts[0]++;
                                        }
                                    }

                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String owner,
                                            String mName,
                                            String mDesc,
                                            boolean isInterface) {
                                        if ("setContainer".equals(mName)) {
                                            counts[1]++;
                                        }
                                    }
                                };
                            }
                        },
                        0);
        assertEquals(2, counts[0], "the swap and the heal each write container");
        assertEquals(0, counts[1]);
    }

    private byte[] classBytes() throws Exception {
        String path = "io/pzstorm/storm/patch/fixes/AnimalContainerGrowFix.class";
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(is, path);
            return is.readAllBytes();
        }
    }
}
