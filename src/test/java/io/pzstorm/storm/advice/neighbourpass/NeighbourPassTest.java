package io.pzstorm.storm.advice.neighbourpass;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NeighbourPassTest implements UnitTest {

    @Test
    void everyDirectionHasItsOwnBit() {
        Set<Integer> bits = new HashSet<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    assertTrue(bits.add(NeighbourPass.pairBit(dx, dy, dz)));
                }
            }
        }
        assertEquals(27, bits.size());
        assertEquals(0, NeighbourPass.pairBit(2, 0, 0));
        assertEquals(0, NeighbourPass.pairBit(0, -2, 0));
        assertEquals(0, NeighbourPass.pairBit(0, 0, 2));
    }

    @Test
    void slotsAreUniqueInsideTheAreaAndRefusedOutside() {
        Set<Integer> slots = new HashSet<>();
        for (int x = 0; x < NeighbourPass.WIDTH; x++) {
            for (int y = 0; y < NeighbourPass.WIDTH; y++) {
                for (int z = -32; z <= 31; z++) {
                    assertTrue(slots.add(NeighbourPass.slotIndex(x, y, z)));
                }
            }
        }
        assertEquals(16 * 16 * 64, slots.size());
        assertEquals(-1, NeighbourPass.slotIndex(-1, 0, 0));
        assertEquals(-1, NeighbourPass.slotIndex(0, 16, 0));
        assertEquals(-1, NeighbourPass.slotIndex(0, 0, 32));
        assertEquals(-1, NeighbourPass.slotIndex(0, 0, -33));
    }

    @Test
    void everyPairNextToStairsOrASlopeIsTestedAgain() {
        NeighbourPass.markLinkReaders(5, 5, 0);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                boolean near = Math.abs(dx) <= 1 && Math.abs(dy) <= 1;
                assertEquals(near, NeighbourPass.readsLinks(5 + dx, 5 + dy, 0));
            }
        }
        assertFalse(NeighbourPass.readsLinks(5, 5, 2));
    }
}
