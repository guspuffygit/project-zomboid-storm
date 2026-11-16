package io.pzstorm.storm.advice.worldmap;

import zombie.core.opengl.VBORenderer;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.worldMap.styles.WorldMapPolygonStyleLayer;

/**
 * Substitutes for the {@code VBORenderer.startRun} / {@code endRun} calls inside both {@code
 * WorldMapRenderer$Drawer.fillPolygon} overloads. Vanilla opens and closes one run per polygon, so
 * every building footprint pays a shader bind, two uniform uploads and its own draw call. While
 * {@code Drawer.renderVisibleCells} draws a polygon style layer, the untextured fills share one
 * open run instead. Colour is per vertex and the triangles are appended in the same order, so the
 * picture is the same. A textured fill closes the shared run before it starts its own, which keeps
 * the draw order. Render thread only. {@link #setEnabled(boolean)} restores one run per polygon for
 * A/B checks; {@link #stats()} counts.
 */
public final class StormWorldMapPolygonBatch {

    private static volatile boolean enabled = true;

    private static boolean batching;
    private static VBORenderer open;

    private static long runs;
    private static long merged;

    private StormWorldMapPolygonBatch() {}

    public static void begin(Object styleLayer) {
        batching = enabled && styleLayer instanceof WorldMapPolygonStyleLayer;
    }

    public static void end() {
        batching = false;
        close();
    }

    public static void startRun(VBORenderer vbo, VertexBufferObject.VertexFormat format) {
        if (open != null) {
            if (open == vbo && format == vbo.formatPositionColor) {
                merged++;
                return;
            }
            close();
        }
        vbo.startRun(format);
        if (batching && format == vbo.formatPositionColor) {
            open = vbo;
            runs++;
        }
    }

    public static void endRun(VBORenderer vbo) {
        if (open == vbo) {
            return;
        }
        vbo.endRun();
    }

    private static void close() {
        VBORenderer vbo = open;
        if (vbo != null) {
            open = null;
            vbo.endRun();
        }
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static String stats() {
        return "runs=" + runs + " merged=" + merged + " enabled=" + enabled;
    }
}
