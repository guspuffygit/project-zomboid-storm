package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

class RegionBuildingRebuildPatchTest implements UnitTest {

    private static byte[] classBytes(String internalName) throws Exception {
        try (InputStream is =
                RegionBuildingRebuildPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void cellScanServesAndStoresThroughTheHelper() throws Exception {
        byte[] raw = classBytes("zombie/iso/areas/isoregion/data/DataRoot");
        assertThrows(IllegalStateException.class, () -> RegionCellScanPatch.requireShape(raw));
        byte[] woven = new RegionCellScanPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        RegionCellScanPatch.requireShape(woven);
    }

    @Test
    void constructorReplacesTheRegionList() throws Exception {
        byte[] raw = classBytes(RegionBuildingListPatch.TARGET_INTERNAL);
        assertEquals(
                1,
                WeaveCheck.countFieldWrites(
                        raw,
                        "<init>",
                        null,
                        RegionBuildingListPatch.TARGET_INTERNAL,
                        RegionBuildingListPatch.FIELD));
        byte[] woven = new RegionBuildingListPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        assertEquals(
                1,
                WeaveCheck.count(
                        woven,
                        "<init>",
                        null,
                        "io/pzstorm/storm/advice/client/regionbuildings/IndexedRegionList",
                        "<init>"));
        assertEquals(
                1,
                WeaveCheck.count(
                        woven,
                        "<init>",
                        null,
                        "io/pzstorm/storm/advice/client/regionbuildings/FreeSquareList",
                        "<init>"));
        assertEquals(
                1,
                WeaveCheck.count(
                        woven,
                        RegionBuildingListPatch.REBUILD,
                        null,
                        RegionBuildingListPatch.SPREAD_INTERNAL,
                        "enterRebuild"));
        assertEquals(
                1,
                WeaveCheck.count(
                        woven,
                        RegionBuildingListPatch.CREATE,
                        null,
                        RegionBuildingListPatch.SPREAD_INTERNAL,
                        "skipCreate"));
    }

    @Test
    void swapAsksTheSpreadWhileTheRebuildHasTheAuditedShape() throws Exception {
        RegionSwapSpreadPatch.requireAuditedRebuild(
                classBytes(RegionBuildingListPatch.TARGET_INTERNAL));
        byte[] raw = classBytes(RegionSwapSpreadPatch.TARGET_INTERNAL);
        assertThrows(IllegalStateException.class, () -> RegionSwapSpreadPatch.requireShape(raw));
        byte[] woven = new RegionSwapSpreadPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        RegionSwapSpreadPatch.requireShape(woven);
    }

    @Test
    void unscriptedSoundProbeGoesToTheHelper() throws Exception {
        byte[] raw = classBytes("zombie/GameSounds");
        assertThrows(IllegalStateException.class, () -> GameSoundsProbePatch.requireShape(raw));
        byte[] woven = new GameSoundsProbePatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        GameSoundsProbePatch.requireShape(woven);
    }
}
