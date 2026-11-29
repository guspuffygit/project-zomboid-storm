package io.pzstorm.storm.advice.worldmap;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL20;
import zombie.core.Core;
import zombie.core.DefaultShader;
import zombie.core.ShaderHelper;
import zombie.core.opengl.MatrixStack;
import zombie.core.opengl.ShaderProgram;
import zombie.core.opengl.VBORenderer;
import zombie.core.textures.TextureID;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;

/**
 * Draws the unvisited-area grid of {@code WorldMapVisited.renderGrid} with the lines the widget can
 * show. The game is handed the bounds of the whole world, so its pass inside the visited-data
 * bounds adds two vertices per grid step across the world on every redraw, for a minimap that shows
 * a few cells. The lines here are the game's own, with the same endpoints, colours and texture
 * coordinates. Only the loop ranges differ, cut to the widget's rectangle as the game's matrices
 * map it onto the map plane.
 *
 * <p>Render thread only, but for the counters.
 */
public final class StormWorldMapGridView {

    public static volatile boolean enabled =
            !"false".equals(System.getProperty("storm.worldmap.gridView"));

    /** Grids drawn here, lines they held, and lines the game's loops would have held. */
    public static volatile long grids;

    public static volatile long lines;
    public static volatile long worldLines;

    /** Grids left to the game because the widget's rectangle on the map plane had no bounds. */
    public static volatile long unbounded;

    /** Pixels and grid steps added around the widget's rectangle. */
    static final float MARGIN_PIXELS = 2f;

    static final int MARGIN_STEPS = 1;

    private static final Matrix4f inverse = new Matrix4f();
    private static final Vector3f near = new Vector3f();
    private static final Vector3f far = new Vector3f();
    private static final float[] box = new float[4];

    private StormWorldMapGridView() {}

    public static String stats() {
        long g = Math.max(1, grids);
        return "mapGridView on="
                + enabled
                + " grids="
                + grids
                + " lines/grid="
                + lines / g
                + " worldLines/grid="
                + worldLines / g
                + " unbounded="
                + unbounded;
    }

    public static void reset() {
        grids = lines = worldLines = unbounded = 0;
    }

    /**
     * Stands in for the body of {@code renderGrid}. False leaves the grid to the game. {@code own*}
     * are the visited-data bounds in cells, the other names are the game's.
     */
    public static boolean draw(
            float renderX,
            float renderY,
            int minX,
            int minY,
            int maxX,
            int maxY,
            float worldScale,
            float zoomF,
            int ownMinX,
            int ownMinY,
            int ownMaxX,
            int ownMaxY,
            TextureID textureId,
            int textureW,
            int textureH,
            float r,
            float g,
            float b,
            float a,
            ShaderProgram program) {
        if (!enabled || zoomF < 11f || program == null || !program.isCompiled()) {
            return false;
        }
        Core core = Core.getInstance();
        MatrixStack projection = core.projectionMatrixStack;
        MatrixStack modelView = core.modelViewMatrixStack;
        if (projection.isEmpty()
                || modelView.isEmpty()
                || !(worldScale > 0f)
                || !plane(projection.peek(), modelView.peek(), box)) {
            unbounded++;
            return false;
        }
        float loX = box[0] - MARGIN_PIXELS;
        float loY = box[1] - MARGIN_PIXELS;
        float hiX = box[2] + MARGIN_PIXELS;
        float hiY = box[3] + MARGIN_PIXELS;
        float step = 32f * worldScale;
        float originX = renderX - ownMinX * 256 * worldScale;
        int mult = zoomF < 13f ? 8 : zoomF < 14f ? 4 : zoomF < 15f ? 2 : 1;
        long drawn = 0;

        VBORenderer vbor = VBORenderer.getInstance();
        vbor.startRun(vbor.formatPositionColor);
        vbor.setMode(1);
        vbor.setLineWidth(0.5F);
        int left = ownMinX * 8;
        int right = (ownMaxX + 1) * 8 + mult;
        int top = ownMinY * 8;
        int bottom = (ownMaxY + 1) * 8;
        int y0 = minY * 8;
        int y1 = (maxY + 1) * 8;
        int x0 = minX * 8;
        int x1 = (maxX + 1) * 8;
        int ownRight = (ownMaxX + 1) * 8;
        red = r;
        green = g;
        blue = b;
        alpha = a;
        scale = worldScale;
        drawn += vertical(vbor, renderX, renderY, ownMinX, x0, y0, left, y1, mult, loX, hiX);
        drawn += vertical(vbor, renderX, renderY, ownMinX, left, y0, right, top, mult, loX, hiX);
        drawn += vertical(vbor, renderX, renderY, ownMinX, left, bottom, right, y1, mult, loX, hiX);
        drawn += vertical(vbor, renderX, renderY, ownMinX, right, y0, x1, y1, mult, loX, hiX);
        drawn += horizontal(vbor, renderX, renderY, ownMinY, x0, y0, x1, top, mult, loY, hiY);
        drawn +=
                horizontal(
                        vbor,
                        renderX,
                        renderY,
                        ownMinY,
                        x0,
                        top,
                        left,
                        bottom + mult,
                        mult,
                        loY,
                        hiY);
        drawn +=
                horizontal(
                        vbor,
                        renderX,
                        renderY,
                        ownMinY,
                        ownRight,
                        top,
                        x1,
                        bottom + mult,
                        mult,
                        loY,
                        hiY);
        drawn +=
                horizontal(
                        vbor, renderX, renderY, ownMinY, x0, bottom + mult, x1, y1, mult, loY, hiY);
        vbor.endRun();
        vbor.flush();

        minX = clamp(minX, ownMinX, ownMaxX);
        minY = clamp(minY, ownMinY, ownMaxY);
        maxX = clamp(maxX, ownMinX, ownMaxX);
        maxY = clamp(maxY, ownMinY, ownMaxY);
        program.Start();
        float minXui = renderX + (minX * 256 - ownMinX * 256) * worldScale;
        float minYui = renderY + (minY * 256 - ownMinY * 256) * worldScale;
        float maxXui = minXui + (maxX - minX + 1) * 256 * worldScale;
        float maxYui = minYui + (maxY - minY + 1) * 256 * worldScale;
        IsoMetaGrid metaGrid = IsoWorld.instance.getMetaGrid();
        int widthInCells = metaGrid.maxX - metaGrid.minX + 1;
        int heightInCells = metaGrid.maxY - metaGrid.minY + 1;

        vbor.startRun(vbor.formatPositionColorUv);
        vbor.setMode(1);
        vbor.setLineWidth(0.5F);
        vbor.setShaderProgram(program);
        vbor.setTextureID(textureId);
        vbor.cmdShader2f("UVOffset", 0.5F / textureW, 0.0F);
        int end = (maxX + 1) * 8;
        int last = last(end, originX, step, hiX);
        for (int x = first(minX * 8, end, mult, originX, step, loX); x <= last; x += mult) {
            vbor.reserve(2);
            float at = renderX + (x * 32 - ownMinX * 256) * worldScale;
            float u = (float) (1 + x - ownMinX * 8) / textureW;
            vbor.addElement(at, minYui, 0.0F, u, 1.0F / textureH, r, g, b, a);
            vbor.addElement(
                    at, maxYui, 0.0F, u, (float) (1 + heightInCells * 8) / textureH, r, g, b, a);
            drawn++;
        }
        vbor.endRun();
        long world = (end - minX * 8) / mult + 1;

        vbor.startRun(vbor.formatPositionColorUv);
        vbor.setMode(1);
        vbor.setLineWidth(0.5F);
        vbor.setShaderProgram(program);
        vbor.setTextureID(textureId);
        vbor.cmdShader2f("UVOffset", 0.0F, 0.5F / textureH);
        end = (maxY + 1) * 8;
        float originY = renderY - ownMinY * 256 * worldScale;
        last = last(end, originY, step, hiY);
        for (int y = first(minY * 8, end, mult, originY, step, loY); y <= last; y += mult) {
            vbor.reserve(2);
            float at = renderY + (y * 32 - ownMinY * 256) * worldScale;
            float v = (float) (1 + y - ownMinY * 8) / textureH;
            vbor.addElement(minXui, at, 0.0F, 1.0F / textureW, v, r, g, b, a);
            vbor.addElement(
                    maxXui, at, 0.0F, (float) (1 + widthInCells * 8) / textureW, v, r, g, b, a);
            drawn++;
        }
        vbor.endRun();
        world += (end - minY * 8) / mult + 1;
        vbor.flush();
        program.End();
        DefaultShader.isActive = false;
        ShaderHelper.forgetCurrentlyBound();
        GL20.glUseProgram(0);

        grids++;
        lines += drawn;
        worldLines += world;
        return true;
    }

    private static float red;
    private static float green;
    private static float blue;
    private static float alpha;
    private static float scale;

    /** The game's {@code renderGridLinesVertical}, for the steps the widget can show. */
    private static int vertical(
            VBORenderer vbor,
            float renderX,
            float renderY,
            int ownMinX,
            int minX,
            int minY,
            int maxX,
            int maxY,
            int mult,
            float lo,
            float hi) {
        if (minY >= maxY) {
            return 0;
        }
        float origin = renderX - ownMinX * 256 * scale;
        float step = 32f * scale;
        int count = 0;
        int last = last(maxX - 1, origin, step, hi);
        for (int x = first(minX, maxX - 1, mult, origin, step, lo); x <= last; x += mult) {
            vbor.reserve(2);
            float at = renderX + (x * 32 - ownMinX * 256) * scale;
            vbor.addElement(at, renderY + minY * 32 * scale, 0.0F, red, green, blue, alpha);
            vbor.addElement(at, renderY + maxY * 32 * scale, 0.0F, red, green, blue, alpha);
            count++;
        }
        return count;
    }

    /** The game's {@code renderGridLinesHorizontal}, for the steps the widget can show. */
    private static int horizontal(
            VBORenderer vbor,
            float renderX,
            float renderY,
            int ownMinY,
            int minX,
            int minY,
            int maxX,
            int maxY,
            int mult,
            float lo,
            float hi) {
        if (minX >= maxX) {
            return 0;
        }
        float origin = renderY - ownMinY * 256 * scale;
        float step = 32f * scale;
        int count = 0;
        int last = last(maxY - 1, origin, step, hi);
        for (int y = first(minY, maxY - 1, mult, origin, step, lo); y <= last; y += mult) {
            vbor.reserve(2);
            float at = renderY + (y * 32 - ownMinY * 256) * scale;
            vbor.addElement(renderX + minX * 32 * scale, at, 0.0F, red, green, blue, alpha);
            vbor.addElement(renderX + maxX * 32 * scale, at, 0.0F, red, green, blue, alpha);
            count++;
        }
        return count;
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : Math.min(value, max);
    }

    /**
     * First value of the loop {@code start, start + mult, ...} up to {@code end} whose line, at
     * {@code origin + value * step}, is not below {@code lo}. Past {@code end} when there is none.
     */
    static int first(int start, int end, int mult, float origin, float step, float lo) {
        double low = Math.floor((lo - origin) / step) - MARGIN_STEPS;
        if (!(low > start) || mult < 1) {
            return start;
        }
        if (low > end) {
            return end + 1;
        }
        long steps = ((long) low - start + mult - 1) / mult;
        return (int) (start + steps * mult);
    }

    /** Last value up to {@code end} whose line is not above {@code hi}. */
    static int last(int end, float origin, float step, float hi) {
        double high = Math.ceil((hi - origin) / step) + MARGIN_STEPS;
        return high < end ? (int) Math.max(high, Integer.MIN_VALUE) : end;
    }

    /**
     * The bounds of the viewport's four corners on the plane z = 0, as min x, min y, max x, max y.
     * False when a view ray runs along the plane.
     */
    static boolean plane(Matrix4f projection, Matrix4f modelView, float[] out) {
        inverse.set(projection).mul(modelView).invert();
        float loX = Float.POSITIVE_INFINITY;
        float loY = Float.POSITIVE_INFINITY;
        float hiX = Float.NEGATIVE_INFINITY;
        float hiY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            float nx = (i & 1) == 0 ? -1f : 1f;
            float ny = (i & 2) == 0 ? -1f : 1f;
            inverse.transformProject(nx, ny, -1f, near);
            inverse.transformProject(nx, ny, 1f, far);
            float dz = near.z - far.z;
            float t = near.z / dz;
            float x = near.x + (far.x - near.x) * t;
            float y = near.y + (far.y - near.y) * t;
            if (!(Math.abs(dz) > 1e-6f) || !Float.isFinite(x) || !Float.isFinite(y)) {
                return false;
            }
            loX = Math.min(loX, x);
            loY = Math.min(loY, y);
            hiX = Math.max(hiX, x);
            hiY = Math.max(hiY, y);
        }
        out[0] = loX;
        out[1] = loY;
        out[2] = hiX;
        out[3] = hiY;
        return true;
    }
}
