package io.pzstorm.storm.advice.worldmap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

/** The record of a filter's inputs holds only for a walk that reads the same values. */
class StormWorldMapFilterKeepTest implements UnitTest {

    private static boolean walk(StormWorldMapFilterKeep.Key key, Object layer, int... numbers) {
        key.rewind();
        key.object(layer);
        for (int number : numbers) {
            key.number(number);
        }
        return key.finish();
    }

    @Test
    void firstWalkNeverHolds() {
        assertFalse(walk(new StormWorldMapFilterKeep.Key(), null));
        assertFalse(walk(new StormWorldMapFilterKeep.Key(), "layer", 0, 0));
    }

    @Test
    void sameInputsHold() {
        StormWorldMapFilterKeep.Key key = new StormWorldMapFilterKeep.Key();
        Object layer = new Object();
        assertFalse(walk(key, layer, 1, 2, 3));
        assertTrue(walk(key, layer, 1, 2, 3));
        assertTrue(walk(key, layer, 1, 2, 3));
    }

    @Test
    void aChangedNumberOrObjectBreaksOnce() {
        StormWorldMapFilterKeep.Key key = new StormWorldMapFilterKeep.Key();
        Object layer = new Object();
        walk(key, layer, 1, 2, 3);
        assertFalse(walk(key, layer, 1, 9, 3));
        assertTrue(walk(key, layer, 1, 9, 3));
        Object other = new Object();
        assertFalse(walk(key, other, 1, 9, 3));
        assertTrue(walk(key, other, 1, 9, 3));
    }

    @Test
    void aShorterOrLongerWalkBreaks() {
        StormWorldMapFilterKeep.Key key = new StormWorldMapFilterKeep.Key();
        Object layer = new Object();
        walk(key, layer, 1, 2, 3);
        assertFalse(walk(key, layer, 1, 2));
        assertTrue(walk(key, layer, 1, 2));
        assertFalse(walk(key, layer, 1, 2, 3));
        assertTrue(walk(key, layer, 1, 2, 3));
    }

    @Test
    void theRecordGrowsPastItsFirstSize() {
        StormWorldMapFilterKeep.Key key = new StormWorldMapFilterKeep.Key();
        int[] many = new int[500];
        for (int i = 0; i < many.length; i++) {
            many[i] = i;
        }
        assertFalse(walk(key, "layer", many));
        assertTrue(walk(key, "layer", many));
        many[499] = -1;
        assertFalse(walk(key, "layer", many));
    }
}
