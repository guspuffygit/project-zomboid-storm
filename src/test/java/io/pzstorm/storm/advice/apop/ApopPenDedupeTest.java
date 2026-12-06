package io.pzstorm.storm.advice.apop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.apop.ApopPenDedupe.Action;
import io.pzstorm.storm.patch.fixes.IsoAnimalMapInvariant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ApopPenDedupeTest implements UnitTest {

    @Test
    void sameAnimalNeedsTheTypeAndOneIdentityMatch() {
        assertTrue(ApopPenDedupe.sameAnimal("hen", "hen", true, false));
        assertTrue(ApopPenDedupe.sameAnimal("hen", "hen", false, true));
        assertFalse(ApopPenDedupe.sameAnimal("hen", "hen", false, false));
        assertFalse(ApopPenDedupe.sameAnimal("hen", "cow", true, true));
        assertFalse(ApopPenDedupe.sameAnimal(null, null, true, true));
    }

    @Test
    void oidMatchesTheSavedOrCurrentIdButNeverASentinel() {
        assertTrue(ApopPenDedupe.oidMatches((short) 300, (short) 300, (short) 12));
        assertTrue(ApopPenDedupe.oidMatches((short) 300, (short) -1, (short) 300));
        assertFalse(ApopPenDedupe.oidMatches((short) 300, (short) 301, (short) 302));
        short invalid = IsoAnimalMapInvariant.ID_INVALID;
        short unassigned = IsoAnimalMapInvariant.ID_UNASSIGNED;
        assertFalse(ApopPenDedupe.oidMatches(invalid, invalid, invalid));
        assertFalse(ApopPenDedupe.oidMatches(unassigned, unassigned, unassigned));
    }

    @Test
    void genomeMatchesOnlyANonEmptyEqualGenome() {
        assertTrue(ApopPenDedupe.genomeMatches(Map.of("size", 3), Map.of("size", 3)));
        assertFalse(ApopPenDedupe.genomeMatches(Map.of("size", 3), Map.of("size", 4)));
        assertFalse(ApopPenDedupe.genomeMatches(Map.of(), Map.of()));
    }

    @Test
    void decideKeepsTheCopyThatLivedLonger() {
        assertEquals(Action.REID, ApopPenDedupe.decide(false, 50, 10, true));
        assertEquals(Action.DROP_EXISTING, ApopPenDedupe.decide(true, 50, 10, true));
        assertEquals(Action.DROP_INCOMING, ApopPenDedupe.decide(true, 10, 50, true));
        assertEquals(Action.DROP_INCOMING, ApopPenDedupe.decide(true, 10, 10, true));
    }

    @Test
    void decideDropsTheIncomingCopyWhenTheExistingOneCannotBeRemoved() {
        assertEquals(Action.DROP_INCOMING, ApopPenDedupe.decide(true, 50, 10, false));
    }
}
