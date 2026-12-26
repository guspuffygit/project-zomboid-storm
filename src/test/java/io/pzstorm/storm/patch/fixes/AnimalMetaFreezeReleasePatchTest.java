package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

class AnimalMetaFreezeReleasePatchTest implements UnitTest {

    private static final String TARGET_CLASS = "zombie/iso/areas/DesignationZone";
    private static final String HELPER_CLASS =
            "io/pzstorm/storm/patch/fixes/AnimalMetaFreezeRelease";
    private static final long HOUR = AnimalMetaFreezeRelease.MILLIS_PER_HOUR;

    @Test
    void patchInjectsHelperIntoCheckStreamedOnly() throws Exception {
        byte[] rawClass = readClassBytes(TARGET_CLASS + ".class");
        byte[] transformed = new AnimalMetaFreezeReleasePatch().transform(rawClass);
        assertNotNull(transformed);

        assertEquals(0, countHelperCalls(rawClass, "checkStreamed"));
        assertEquals(1, countHelperCalls(transformed, "checkStreamed"));
        assertEquals(0, countHelperCalls(transformed, "update"));
        assertEquals(0, countHelperCalls(transformed, "loading"));
        assertEquals(0, countHelperCalls(transformed, "unloading"));
        assertEquals(0, countHelperCalls(transformed, "check"));
    }

    @Test
    void hoursAwayCountsWholeHoursSinceTheStamp() {
        long now = 1_000 * HOUR;
        assertEquals(0, AnimalMetaFreezeRelease.hoursAway(now, now));
        assertEquals(0, AnimalMetaFreezeRelease.hoursAway(now, now - HOUR + 1));
        assertEquals(1, AnimalMetaFreezeRelease.hoursAway(now, now - HOUR));
        assertEquals(59, AnimalMetaFreezeRelease.hoursAway(now, now - 59 * HOUR - 5));
    }

    @Test
    void hoursAwayIsZeroForAMissingOrFutureStamp() {
        long now = 1_000 * HOUR;
        assertEquals(0, AnimalMetaFreezeRelease.hoursAway(now, -1L));
        assertEquals(0, AnimalMetaFreezeRelease.hoursAway(now, 0L));
        assertEquals(0, AnimalMetaFreezeRelease.hoursAway(now, now + 5 * HOUR));
    }

    @Test
    void hoursAwayIsCapped() {
        assertEquals(
                AnimalMetaFreezeRelease.MAX_CATCH_UP_HOURS,
                AnimalMetaFreezeRelease.hoursAway(Long.MAX_VALUE, 1L));
    }

    @Test
    void nonZoneIsIgnoredWithoutLatching() {
        AnimalMetaFreezeRelease.afterStreamCheck(new Object());
        AnimalMetaFreezeRelease.afterStreamCheck(null);
        assertFalse(AnimalMetaFreezeRelease.isBroken());
    }

    private byte[] readClassBytes(String resourcePath) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(is, resourcePath + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static int countHelperCalls(byte[] classBytes, String method) {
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
                                if (!method.equals(name)) {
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
                                        if (HELPER_CLASS.equals(owner)) {
                                            hits[0]++;
                                        }
                                    }
                                };
                            }
                        },
                        0);
        return hits[0];
    }
}
