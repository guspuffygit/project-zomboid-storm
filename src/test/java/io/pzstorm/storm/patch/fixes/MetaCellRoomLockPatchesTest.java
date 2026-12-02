package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.metacellroomlock.MetaCellRoomLock;
import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.patch.performance.RegionBuildingListPatch;
import io.pzstorm.storm.patch.performance.WeaveCheck;
import io.pzstorm.storm.patch.performance.WorldRegionToMetaGridFastContainsPatch;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

class MetaCellRoomLockPatchesTest implements UnitTest {

    private static final String LOCK_OWNER = MetaCellRoomLock.class.getName().replace('.', '/');

    @Test
    void rebuildHoldsTheLock() throws Exception {
        byte[] raw = readClass(RegionRebuildRoomLockPatch.TARGET_INTERNAL);
        byte[] woven = new RegionRebuildRoomLockPatch().transform(raw);

        assertNotSame(raw, woven, "the patch should weave the vanilla class, not refuse it");
        assertEquals(
                Set.of(RegionRebuildRoomLockPatch.REBUILD),
                methodsReadingField(woven, LOCK_OWNER, "LOCK"));
    }

    @Test
    void rebuildLockStacksOnTheClientRegionPatches() throws Exception {
        byte[] woven = readClass(RegionRebuildRoomLockPatch.TARGET_INTERNAL);
        for (StormClassTransformer transformer :
                List.of(
                        new RegionBuildingListPatch(),
                        new WorldRegionToMetaGridFastContainsPatch(),
                        new RegionRebuildRoomLockPatch())) {
            woven = transformer.transform(woven);
        }

        String spread = "io/pzstorm/storm/advice/client/regionbuildings/StormRebuildSpread";
        String rebuild = RegionRebuildRoomLockPatch.REBUILD;
        assertEquals(1, WeaveCheck.count(woven, rebuild, null, spread, "enterRebuild"));
        assertEquals(1, WeaveCheck.count(woven, rebuild, null, spread, "exitRebuild"));
        MetaGridRoomLockPatch.requireLocked(
                woven, rebuild, RegionRebuildRoomLockPatch.REBUILD_DESC);
    }

    @Test
    void roomLookupsHoldTheLock() throws Exception {
        byte[] raw = readClass(MetaGridRoomLockPatch.TARGET_INTERNAL);
        byte[] woven = new MetaGridRoomLockPatch().transform(raw);

        assertNotSame(raw, woven, "the patch should weave the vanilla class, not refuse it");
        assertEquals(
                Set.of(
                        MetaGridRoomLockPatch.BY_ID,
                        MetaGridRoomLockPatch.ROOM_AT,
                        MetaGridRoomLockPatch.EMPTY_OUTSIDE_AT),
                methodsReadingField(woven, LOCK_OWNER, "LOCK"));
    }

    @Test
    void onlyTheReadOnlyLookupsSkipTheLockOnTheMainThread() throws Exception {
        byte[] woven =
                new MetaGridRoomLockPatch()
                        .transform(readClass(MetaGridRoomLockPatch.TARGET_INTERNAL));

        assertEquals(
                Set.of(MetaGridRoomLockPatch.ROOM_AT, MetaGridRoomLockPatch.EMPTY_OUTSIDE_AT),
                methodsReadingField(woven, "zombie/GameWindow", "gameThread"));
    }

    @Test
    void weaveCheckRejectsAnUnlockedMethod() throws Exception {
        byte[] raw = readClass(MetaGridRoomLockPatch.TARGET_INTERNAL);

        assertThrows(
                IllegalStateException.class,
                () ->
                        MetaGridRoomLockPatch.requireLocked(
                                raw,
                                MetaGridRoomLockPatch.BY_ID,
                                MetaGridRoomLockPatch.BY_ID_DESC));
    }

    private static byte[] readClass(String internalName) throws Exception {
        try (InputStream is =
                MetaCellRoomLockPatchesTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + ".class must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static Set<String> methodsReadingField(byte[] classBytes, String owner, String field) {
        Set<String> methods = new HashSet<>();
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
                                    @Override
                                    public void visitFieldInsn(
                                            int opcode,
                                            String fieldOwner,
                                            String fieldName,
                                            String fieldDescriptor) {
                                        if (opcode == Opcodes.GETSTATIC
                                                && owner.equals(fieldOwner)
                                                && field.equals(fieldName)) {
                                            methods.add(name);
                                        }
                                    }
                                };
                            }
                        },
                        0);
        return methods;
    }
}
