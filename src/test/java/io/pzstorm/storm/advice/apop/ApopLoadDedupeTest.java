package io.pzstorm.storm.advice.apop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.apop.ApopLoadDedupe.Action;
import io.pzstorm.storm.patch.fixes.IsoAnimalMapInvariant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ApopLoadDedupeTest implements UnitTest {

    @Test
    void sameAnimalNeedsTheTypeAndOneIdentityMatch() {
        assertTrue(ApopLoadDedupe.sameAnimal("hen", "hen", true, false));
        assertTrue(ApopLoadDedupe.sameAnimal("hen", "hen", false, true));
        assertFalse(ApopLoadDedupe.sameAnimal("hen", "hen", false, false));
        assertFalse(ApopLoadDedupe.sameAnimal("hen", "cow", true, true));
        assertFalse(ApopLoadDedupe.sameAnimal(null, null, true, true));
    }

    @Test
    void oidMatchesTheSavedOrCurrentIdButNeverASentinel() {
        assertTrue(ApopLoadDedupe.oidMatches((short) 300, (short) 300, (short) 12));
        assertTrue(ApopLoadDedupe.oidMatches((short) 300, (short) -1, (short) 300));
        assertFalse(ApopLoadDedupe.oidMatches((short) 300, (short) 301, (short) 302));
        short invalid = IsoAnimalMapInvariant.ID_INVALID;
        short unassigned = IsoAnimalMapInvariant.ID_UNASSIGNED;
        assertFalse(ApopLoadDedupe.oidMatches(invalid, invalid, invalid));
        assertFalse(ApopLoadDedupe.oidMatches(unassigned, unassigned, unassigned));
    }

    @Test
    void genomeMatchesOnlyANonEmptyEqualGenome() {
        assertTrue(ApopLoadDedupe.genomeMatches(Map.of("size", 3), Map.of("size", 3)));
        assertFalse(ApopLoadDedupe.genomeMatches(Map.of("size", 3), Map.of("size", 4)));
        assertFalse(ApopLoadDedupe.genomeMatches(Map.of(), Map.of()));
    }

    @Test
    void decideKeepsTheCopyThatLivedLonger() {
        assertEquals(Action.REID, ApopLoadDedupe.decide(false, 50, 10, true));
        assertEquals(Action.DROP_EXISTING, ApopLoadDedupe.decide(true, 50, 10, true));
        assertEquals(Action.DROP_INCOMING, ApopLoadDedupe.decide(true, 10, 50, true));
        assertEquals(Action.DROP_INCOMING, ApopLoadDedupe.decide(true, 10, 10, true));
    }

    @Test
    void decideDropsTheIncomingCopyWhenTheExistingOneCannotBeRemoved() {
        assertEquals(Action.DROP_INCOMING, ApopLoadDedupe.decide(true, 50, 10, false));
    }
}
