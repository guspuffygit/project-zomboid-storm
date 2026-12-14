package io.pzstorm.storm.patch.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.client.dropequipguard.DropHeldItemEquipGuard;
import java.io.InputStream;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/**
 * Verifies that {@link DropHeldItemEquipSendGuardPatch} swaps the {@code isLocal()} call in {@code
 * IsoGameCharacter.tryPerformDropHeldItem} for the guard and leaves the {@code Equip} send in
 * place.
 */
class DropHeldItemEquipSendGuardPatchTest implements UnitTest {

    private static final String TARGET_CLASS = "zombie/characters/IsoGameCharacter";
    private static final String GUARD_OWNER =
            "io/pzstorm/storm/advice/client/dropequipguard/DropHeldItemEquipGuard";

    @Test
    void patchReplacesIsLocalWithGuard() throws Exception {
        byte[] rawClass = readClassBytes(TARGET_CLASS + ".class");
        byte[] transformed = new DropHeldItemEquipSendGuardPatch().transform(rawClass);
        assertNotNull(transformed);

        int[] vanilla = countInDropMethod(rawClass);
        int[] patched = countInDropMethod(transformed);
        assertEquals(1, vanilla[0], "Vanilla must gate the Equip send on one isLocal() call");
        assertEquals(0, vanilla[1]);
        assertEquals(1, vanilla[2], "Vanilla must send one packet");
        assertEquals(0, patched[0], "Patched method must not call isLocal()");
        assertEquals(1, patched[1], "Patched method must call the guard once");
        assertEquals(1, patched[2], "Patched method must keep the Equip send");
    }

    @Test
    void guardRejectsNonPlayers() {
        assertFalse(DropHeldItemEquipGuard.shouldSendEquip(new Object()));
        assertFalse(DropHeldItemEquipGuard.shouldSendEquip(null));
    }

    private byte[] readClassBytes(String resourcePath) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(is, resourcePath + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    /** Returns {isLocal calls, guard calls, INetworkPacket.send calls}. */
    private static int[] countInDropMethod(byte[] classBytes) {
        int[] hits = new int[3];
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
                                if (!"tryPerformDropHeldItem".equals(name)) {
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
                                        if ("isLocal".equals(mName)) {
                                            hits[0]++;
                                        } else if (GUARD_OWNER.equals(owner)) {
                                            hits[1]++;
                                        } else if ("send".equals(mName)
                                                && owner.endsWith("INetworkPacket")) {
                                            hits[2]++;
                                        }
                                    }
                                };
                            }
                        },
                        ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        return hits;
    }
}
