package io.pzstorm.storm.advice.fencecutaway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

class FenceCutawayLimitTest implements UnitTest {

    @Test
    void alongDistanceIsZeroInsideTheHalfOpenSpan() {
        assertEquals(0, FenceCutawayLimit.alongDistance(10, 10, 18));
        assertEquals(0, FenceCutawayLimit.alongDistance(17, 10, 18));
        assertEquals(1, FenceCutawayLimit.alongDistance(18, 10, 18));
        assertEquals(1, FenceCutawayLimit.alongDistance(9, 10, 18));
        assertEquals(12, FenceCutawayLimit.alongDistance(29, 10, 18));
        assertEquals(12, FenceCutawayLimit.alongDistance(-2, 10, 18));
    }

    @Test
    void aZeroLengthSpanMeasuresFromItsStart() {
        assertEquals(0, FenceCutawayLimit.alongDistance(10, 10, 10));
        assertEquals(3, FenceCutawayLimit.alongDistance(13, 10, 10));
    }

    @Test
    void horizontalWallsMeasureAlongXAndVerticalWallsAlongY() {
        // Horizontal: x in [16, 24) at y = 40. The square sits in front at y = 37.
        assertTrue(FenceCutawayLimit.inside(35, 37, 16, 40, 24, 40, 12));
        assertFalse(FenceCutawayLimit.inside(35, 37, 16, 40, 24, 40, 11));
        assertTrue(FenceCutawayLimit.inside(4, 37, 16, 40, 24, 40, 12));
        assertFalse(FenceCutawayLimit.inside(3, 37, 16, 40, 24, 40, 12));
        // The distance in front plays no part; vanilla already checked it.
        assertTrue(FenceCutawayLimit.inside(20, -500, 16, 40, 24, 40, 1));

        // Vertical: y in [16, 24) at x = 40.
        assertTrue(FenceCutawayLimit.inside(37, 31, 40, 16, 40, 24, 8));
        assertFalse(FenceCutawayLimit.inside(37, 32, 40, 16, 40, 24, 8));
        assertTrue(FenceCutawayLimit.inside(-500, 20, 40, 16, 40, 24, 1));
    }

    @Test
    void zeroIsVanilla() {
        int before = FenceCutawayLimit.maxAlongSquares;
        try {
            FenceCutawayLimit.maxAlongSquares = 0;
            assertFalse(FenceCutawayLimit.active());
            assertTrue(FenceCutawayLimit.within(null, 0, 0, 8, 0));
        } finally {
            FenceCutawayLimit.maxAlongSquares = before;
        }
    }

    @Test
    void aThrowableLatchesTheLimitOff() {
        int before = FenceCutawayLimit.maxAlongSquares;
        try {
            FenceCutawayLimit.maxAlongSquares = 8;
            assertTrue(FenceCutawayLimit.within("not a square", 0, 0, 8, 0));
            assertTrue(FenceCutawayLimit.failed);
            assertFalse(FenceCutawayLimit.active());
        } finally {
            FenceCutawayLimit.maxAlongSquares = before;
            FenceCutawayLimit.failed = false;
        }
    }
}
