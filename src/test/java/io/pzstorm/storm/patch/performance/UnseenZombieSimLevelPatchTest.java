package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

/**
 * Verifies the patched {@code MovingObjectUpdateScheduler} bytecode asks {@code
 * UnseenZombieSimLevel} for a level once, from the per-object level method only.
 */
class UnseenZombieSimLevelPatchTest implements UnitTest {

    private static final String TARGET = "zombie/MovingObjectUpdateScheduler";
    private static final String HELPER =
            "io/pzstorm/storm/advice/zombiesimlevel/UnseenZombieSimLevel";
    private static final String LEVEL_FOR_OBJECT =
            "getUpdateSchedulerSimulationLevelForObject"
                    + "(Lzombie/iso/IsoMovingObject;F)Lzombie/UpdateSchedulerSimulationLevel;";

    @Test
    void patchHooksOnlyTheLevelMethod() throws Exception {
        PuddlePatchScan scan = PuddlePatchScan.weave(new UnseenZombieSimLevelPatch(), TARGET);

        assertTrue(scan.hasMethod(LEVEL_FOR_OBJECT));
        assertEquals(1, scan.calls(LEVEL_FOR_OBJECT, HELPER, "levelFor"));
        assertEquals(0, scan.callsOutside(HELPER, LEVEL_FOR_OBJECT));
    }
}
