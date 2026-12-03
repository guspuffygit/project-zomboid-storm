package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.prometheus.metrics.core.metrics.Counter;
import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.chunkstream.PacketLimitAdvice;
import io.pzstorm.storm.client.ClientChunkStreamMetrics;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;
import zombie.network.GameClient;
import zombie.network.PacketTypes;
import zombie.network.anticheats.Result;

/**
 * Verifies that {@link PacketLimitMetricsPatch} weaves its counter into {@code
 * PacketsCache.validateRate}, alone and after {@link PacketRateBypassPatch}, and that the advice
 * counts only the client's rejected packets.
 */
class PacketLimitMetricsPatchTest implements UnitTest {

    private static final String TARGET_CLASS = "zombie/network/PacketsCache";
    private static final String METRICS_CLASS = "io/pzstorm/storm/client/ClientChunkStreamMetrics";
    private static final String RECORD = "recordSuppressedPacket";

    private static final String TARGET_METHOD = "validateRate";
    private static final String TARGET_DESC =
            "(Lzombie/network/PacketTypes$PacketType;J)Lzombie/network/anticheats/Result;";

    @Test
    void patchCountsInsideValidateRate() throws Exception {
        byte[] rawClass = readClassBytes();
        assertFalse(
                metricsCalls(rawClass).contains(RECORD),
                "Vanilla validateRate must not reference the metrics class");

        byte[] transformed = new PacketLimitMetricsPatch().transform(rawClass);

        assertTrue(
                metricsCalls(transformed).contains(RECORD),
                "Patched validateRate must record suppressed packets");
    }

    @Test
    void patchSurvivesTheServerBypassOnTheSameMethod() throws Exception {
        byte[] bypassed = new PacketRateBypassPatch().transform(readClassBytes());
        byte[] transformed = new PacketLimitMetricsPatch().transform(bypassed);

        assertTrue(metricsCalls(transformed).contains(RECORD));
    }

    @Test
    void adviceCountsOnlyTheClientsRejectedPackets() throws Exception {
        PacketTypes.PacketType type = PacketTypes.PacketType.RequestZipList;
        boolean wasClient = GameClient.client;
        try {
            double before = suppressed(type);

            GameClient.client = true;
            PacketLimitAdvice.onExit(type, Result.ACCEPT);
            assertEquals(before, suppressed(type), "an accepted packet is not a drop");
            PacketLimitAdvice.onExit(type, Result.REJECT);
            assertEquals(before + 1, suppressed(type));

            GameClient.client = false;
            PacketLimitAdvice.onExit(type, Result.REJECT);
            assertEquals(before + 1, suppressed(type), "server-side rejections are not counted");
        } finally {
            GameClient.client = wasClient;
        }
    }

    private static double suppressed(PacketTypes.PacketType type) throws Exception {
        Field field = ClientChunkStreamMetrics.class.getDeclaredField("SUPPRESSED_PACKETS");
        field.setAccessible(true);
        return ((Counter) field.get(null)).labelValues(type.name()).get();
    }

    private byte[] readClassBytes() throws Exception {
        String path = TARGET_CLASS + ".class";
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(is, path + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static Set<String> metricsCalls(byte[] classBytes) {
        Set<String> hits = new HashSet<>();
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
                                if (!TARGET_METHOD.equals(name)
                                        || !TARGET_DESC.equals(descriptor)) {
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
                                        if (METRICS_CLASS.equals(owner)) {
                                            hits.add(mName);
                                        }
                                    }
                                };
                            }
                        },
                        0);
        return hits;
    }
}
