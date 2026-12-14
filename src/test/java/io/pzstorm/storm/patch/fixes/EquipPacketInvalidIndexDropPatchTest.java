package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.equipinvalidindex.EquipInvalidIndexDrop;
import java.io.InputStream;
import java.nio.ByteBuffer;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;
import zombie.core.network.ByteBufferReader;
import zombie.network.PacketTypes;

/**
 * Verifies that {@link EquipPacketInvalidIndexDropPatch} weaves the drop test into {@code
 * PacketType.onServerPacket} and that the test only matches an {@code Equip} packet with a player
 * index outside 0..3.
 */
class EquipPacketInvalidIndexDropPatchTest implements UnitTest {

    private static final String TARGET_CLASS = "zombie/network/PacketTypes$PacketType";
    private static final String HELPER_OWNER =
            "io/pzstorm/storm/advice/equipinvalidindex/EquipInvalidIndexDrop";

    @Test
    void patchWeavesDropTestIntoOnServerPacket() throws Exception {
        byte[] rawClass;
        try (InputStream is =
                getClass().getClassLoader().getResourceAsStream(TARGET_CLASS + ".class")) {
            assertNotNull(is);
            rawClass = is.readAllBytes();
        }
        byte[] transformed = new EquipPacketInvalidIndexDropPatch().transform(rawClass);
        assertNotNull(transformed);
        assertEquals(0, countHelperCalls(rawClass));
        assertEquals(1, countHelperCalls(transformed));
    }

    @Test
    void dropsOnlyEquipWithInvalidIndex() {
        assertTrue(
                EquipInvalidIndexDrop.shouldDrop(
                        PacketTypes.PacketType.Equip, payload((short) -1)));
        assertTrue(
                EquipInvalidIndexDrop.shouldDrop(PacketTypes.PacketType.Equip, payload((short) 4)));
        assertTrue(
                EquipInvalidIndexDrop.shouldDrop(
                        PacketTypes.PacketType.Equip, payload((short) 20)));
        assertFalse(
                EquipInvalidIndexDrop.shouldDrop(PacketTypes.PacketType.Equip, payload((short) 0)));
        assertFalse(
                EquipInvalidIndexDrop.shouldDrop(PacketTypes.PacketType.Equip, payload((short) 3)));
        assertFalse(
                EquipInvalidIndexDrop.shouldDrop(
                        PacketTypes.PacketType.Thump, payload((short) -1)));
        assertFalse(
                EquipInvalidIndexDrop.shouldDrop(
                        PacketTypes.PacketType.Equip,
                        new ByteBufferReader(ByteBuffer.allocate(0))));
    }

    @Test
    void peekLeavesTheReadPositionAlone() {
        ByteBufferReader reader = payload((short) -1);
        EquipInvalidIndexDrop.shouldDrop(PacketTypes.PacketType.Equip, reader);
        assertEquals(0, reader.position());
    }

    private static ByteBufferReader payload(short playerIndex) {
        ByteBuffer bb = ByteBuffer.allocate(10);
        bb.putShort(playerIndex).putInt(-1).putInt(-1).flip();
        return new ByteBufferReader(bb);
    }

    private static int countHelperCalls(byte[] classBytes) {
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
                                if (!"onServerPacket".equals(name)) {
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
                                        if (HELPER_OWNER.equals(owner)) {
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
