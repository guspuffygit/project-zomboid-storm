package io.pzstorm.storm.advice.worldmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The clamp must keep every line vanilla would draw inside the visible cells, on the same step
 * lattice, and drop the rest.
 */
class StormWorldMapGridClampTest implements UnitTest {

    @AfterEach
    void closeView() {
        StormWorldMapGridClamp.end();
        StormWorldMapGridClamp.setEnabled(true);
    }

    private static List<Integer> steps(int start, int end, int mult) {
        List<Integer> out = new ArrayList<>();
        for (int v = start; v < end; v += mult) {
            out.add(v);
        }
        return out;
    }

    @Test
    void clampedLoopKeepsExactlyTheVanillaLinesInsideTheView() {
        int low = 24 * 8;
        int high = 27 * 8;
        int[] starts = {-250 * 8, 251 * 8 + 1, 251 * 8 + 2, 251 * 8 + 4, 25 * 8, low, high + 8};
        for (int mult : new int[] {1, 2, 4, 8}) {
            for (int start : starts) {
                int end = 251 * 8 + mult;
                List<Integer> expected = new ArrayList<>();
                for (int v : steps(start, end, mult)) {
                    if (v >= low && v <= high) {
                        expected.add(v);
                    }
                }
                int clampedStart = StormWorldMapGridClamp.clampStart(start, mult, low);
                int clampedEnd = StormWorldMapGridClamp.clampEnd(end, high);
                assertEquals(
                        expected,
                        steps(clampedStart, clampedEnd, mult),
                        "start=" + start + " mult=" + mult);
            }
        }
    }

    @Test
    void viewInsideTheBoundsDrawsNoStripLines() {
        StormWorldMapGridClamp.begin(22, 44, 22, 44);
        assertTrue(StormWorldMapGridClamp.active());
        assertTrue(StormWorldMapGridClamp.emptySpan(22 * 8, -250 * 8), "top strip is inverted");
        assertTrue(StormWorldMapGridClamp.emptySpan(251 * 8, 23 * 8), "bottom strip is inverted");
        assertTrue(StormWorldMapGridClamp.emptySpan(8, 8), "zero-length lines draw nothing");
        assertFalse(StormWorldMapGridClamp.emptySpan(8, 9));
    }

    @Test
    void stripAtTheWorldEdgeIsClampedToTheVisibleCells() {
        StormWorldMapGridClamp.begin(-252, -251, -249, -249);
        int start = StormWorldMapGridClamp.startX(-250 * 8, 1);
        int end = StormWorldMapGridClamp.endX(251 * 8 + 1);
        assertEquals(-250 * 8, start);
        assertEquals(-248 * 8 + 1, end);
        assertFalse(StormWorldMapGridClamp.emptyRange(start, end));
        assertEquals(-251 * 8, StormWorldMapGridClamp.startY(-300 * 8, 8));
        assertEquals(-248 * 8 + 1, StormWorldMapGridClamp.endY(0));
    }

    @Test
    void inactiveOutsideARenderGridCallOrWhenDisabled() {
        assertFalse(StormWorldMapGridClamp.active(), "no view open");
        StormWorldMapGridClamp.begin(0, 0, 1, 1);
        assertTrue(StormWorldMapGridClamp.active());
        StormWorldMapGridClamp.setEnabled(false);
        assertFalse(StormWorldMapGridClamp.active());
        StormWorldMapGridClamp.setEnabled(true);
        StormWorldMapGridClamp.end();
        assertFalse(StormWorldMapGridClamp.active());
    }
}
