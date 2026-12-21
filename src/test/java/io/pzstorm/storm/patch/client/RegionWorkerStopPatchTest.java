package io.pzstorm.storm.patch.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/**
 * Verifies that each {@link RegionWorkerStopPatch} transformer puts its hook in the named vanilla
 * method and in no other. The signal is any reference to {@code RegionWorkerShutdown}, which
 * vanilla never makes.
 */
class RegionWorkerStopPatchTest implements UnitTest {

    private static final String HELPER =
            "io/pzstorm/storm/advice/client/regionworkerstop/RegionWorkerShutdown";

    private static final String REGION = "zombie/iso/areas/isoregion/";

    @Test
    void workerPatchHooksCreateAndStop() throws Exception {
        assertHooked(RegionWorkerStopPatch.worker(), REGION + "IsoRegionWorker", "create", "stop");
    }

    @Test
    void applyJobPatchHooksIsSaveToDisk() throws Exception {
        assertHooked(
                RegionWorkerStopPatch.applyJob(), REGION + "jobs/JobApplyChanges", "isSaveToDisk");
    }

    @Test
    void chunkJobPatchHooksReadChunksPacket() throws Exception {
        assertHooked(
                RegionWorkerStopPatch.chunkJob(),
                REGION + "jobs/JobChunkUpdate",
                "readChunksPacket");
    }

    @Test
    void dataRootPatchHooksProcessDirtyChunks() throws Exception {
        assertHooked(
                RegionWorkerStopPatch.dataRoot(), REGION + "data/DataRoot", "processDirtyChunks");
    }

    private void assertHooked(RegionWorkerStopPatch patch, String target, String... methods)
            throws Exception {
        byte[] raw = readClassBytes(target + ".class");
        assertEquals(List.of(), hookedMethods(raw), "vanilla " + target + " must carry no hook");
        byte[] transformed = patch.transform(raw);
        assertNotNull(transformed);
        assertEquals(List.of(methods), hookedMethods(transformed));
    }

    private byte[] readClassBytes(String resourcePath) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(is, resourcePath + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    /** Names, in class order, of the methods that reference the helper. */
    private static List<String> hookedMethods(byte[] classBytes) {
        List<String> hooked = new ArrayList<>();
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
                                return new MethodVisitor(Opcodes.ASM9) {
                                    private void seen(String owner) {
                                        if (HELPER.equals(owner) && !hooked.contains(name)) {
                                            hooked.add(name);
                                        }
                                    }

                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String owner,
                                            String mName,
                                            String mDesc,
                                            boolean isInterface) {
                                        seen(owner);
                                    }

                                    @Override
                                    public void visitFieldInsn(
                                            int opcode, String owner, String fName, String fDesc) {
                                        seen(owner);
                                    }
                                };
                            }
                        },
                        0);
        return hooked;
    }
}
