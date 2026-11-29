package io.pzstorm.storm.advice.worldmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class StormWorldMapGridViewTest implements UnitTest {

    private static Matrix4f ortho(float w, float h) {
        return new Matrix4f().setOrtho(-w / 2f, w / 2f, h / 2f, -h / 2f, -2000f, 2000f);
    }

    @Test
    void aFlatViewBoundsTheWidgetRectangle() {
        float[] box = new float[4];
        assertTrue(StormWorldMapGridView.plane(ortho(204f, 150f), new Matrix4f(), box));
        assertEquals(-102f, box[0], 0.01f);
        assertEquals(-75f, box[1], 0.01f);
        assertEquals(102f, box[2], 0.01f);
        assertEquals(75f, box[3], 0.01f);
    }

    @Test
    void theIsometricViewBoundsEveryPointTheWidgetShows() {
        Matrix4f projection = ortho(204f, 204f);
        Matrix4f modelView =
                new Matrix4f().rotateXYZ((float) (Math.PI / 3), 0f, (float) (Math.PI / 4));
        float[] box = new float[4];
        assertTrue(StormWorldMapGridView.plane(projection, modelView, box));

        Matrix4f mvp = new Matrix4f(projection).mul(modelView);
        Vector4f p = new Vector4f();
        int shown = 0;
        for (float x = -600f; x <= 600f; x += 7f) {
            for (float y = -600f; y <= 600f; y += 7f) {
                mvp.transform(p.set(x, y, 0f, 1f));
                if (Math.abs(p.x) <= 1f && Math.abs(p.y) <= 1f) {
                    shown++;
                    assertTrue(x >= box[0] - 0.01f && x <= box[2] + 0.01f, "x " + x);
                    assertTrue(y >= box[1] - 0.01f && y <= box[3] + 0.01f, "y " + y);
                }
            }
        }
        assertTrue(shown > 100);
        assertTrue(box[2] - box[0] < 1200f);
    }

    @Test
    void anEdgeOnViewHasNoBounds() {
        Matrix4f modelView = new Matrix4f().rotateX((float) (Math.PI / 2));
        assertFalse(StormWorldMapGridView.plane(ortho(204f, 204f), modelView, new float[4]));
    }

    @Test
    void theLoopKeepsEveryLineInViewAndStaysOnItsLattice() {
        float origin = -37.5f;
        float step = 3.25f;
        float lo = 400f;
        float hi = 600f;
        for (int mult : new int[] {1, 2, 4, 8}) {
            int start = 3;
            int end = 4000;
            int first = StormWorldMapGridView.first(start, end, mult, origin, step, lo);
            int last = StormWorldMapGridView.last(end, origin, step, hi);
            assertEquals(0, (first - start) % mult);
            assertTrue(first >= start);
            int kept = 0;
            for (int x = start; x <= end; x += mult) {
                float at = origin + x * step;
                boolean inView = at >= lo && at <= hi;
                boolean drawn = x >= first && x <= last;
                assertTrue(!inView || drawn, "line " + x + " is in view");
                kept += drawn ? 1 : 0;
            }
            int inViewLines = (int) ((hi - lo) / step / mult);
            assertTrue(kept <= inViewLines + 6, kept + " lines for " + inViewLines);
        }
    }

    @Test
    void aViewPastTheLoopLeavesNoLine() {
        int first = StormWorldMapGridView.first(0, 100, 4, 0f, 1f, 5000f);
        int last = StormWorldMapGridView.last(100, 0f, 1f, 6000f);
        assertTrue(first > last);
        first = StormWorldMapGridView.first(0, 100, 4, 0f, 1f, -6000f);
        last = StormWorldMapGridView.last(100, 0f, 1f, -5000f);
        assertTrue(first > last);
    }

    @Test
    void aViewOverTheWholeLoopKeepsItsRange() {
        assertEquals(8, StormWorldMapGridView.first(8, 800, 8, 0f, 1f, -1e9f));
        assertEquals(800, StormWorldMapGridView.last(800, 0f, 1f, 1e9f));
        assertEquals(8, StormWorldMapGridView.first(8, 800, 8, 0f, 1f, Float.NaN));
        assertEquals(800, StormWorldMapGridView.last(800, 0f, 1f, Float.NaN));
    }
}
