package io.pzstorm.storm.advice.worldmap;

/**
 * Bounds the plain grid lines {@code WorldMapVisited.renderGrid} draws outside the visited-data
 * bounds. Vanilla covers the four strips of the view that fall outside those bounds with {@code
 * renderGridLinesVertical} / {@code renderGridLinesHorizontal}, but each call loops over the whole
 * world along the strip and never checks that the strip exists. With the view inside the bounds
 * every strip has a zero or negative extent, and the loops still submit one off-screen line per
 * grid step across the world, every frame, on the world map and the minimap.
 *
 * <p>{@link #begin} records the visible cell range for the duration of one {@code renderGrid}. The
 * line advice then drops a call whose strip is empty and clamps the loop range of the rest to the
 * visible cells. Line coordinates are in grid units of 32 squares, eight to a cell. Render thread
 * only. {@link #setEnabled(boolean)} restores the vanilla loops for A/B checks; {@link #stats()}
 * counts.
 */
public final class StormWorldMapGridClamp {

    public static final int UNITS_PER_CELL = 8;

    private static volatile boolean enabled = true;

    private static boolean viewValid;
    private static int viewMinX;
    private static int viewMinY;
    private static int viewMaxX;
    private static int viewMaxY;

    private static long emptyStrips;
    private static long clampedStrips;
    private static long vanillaStrips;

    private StormWorldMapGridClamp() {}

    public static void begin(int minCellX, int minCellY, int maxCellX, int maxCellY) {
        viewMinX = minCellX * UNITS_PER_CELL;
        viewMinY = minCellY * UNITS_PER_CELL;
        viewMaxX = (maxCellX + 1) * UNITS_PER_CELL;
        viewMaxY = (maxCellY + 1) * UNITS_PER_CELL;
        viewValid = true;
    }

    public static void end() {
        viewValid = false;
    }

    public static boolean active() {
        if (enabled && viewValid) {
            return true;
        }
        vanillaStrips++;
        return false;
    }

    /** True when a line running from {@code from} to {@code to} has no length to draw. */
    public static boolean emptySpan(int from, int to) {
        if (from < to) {
            return false;
        }
        emptyStrips++;
        return true;
    }

    public static int startX(int start, int mult) {
        return clampStart(start, mult, viewMinX);
    }

    public static int endX(int end) {
        return clampEnd(end, viewMaxX);
    }

    public static int startY(int start, int mult) {
        return clampStart(start, mult, viewMinY);
    }

    public static int endY(int end) {
        return clampEnd(end, viewMaxY);
    }

    /** True when the clamped loop range holds no line. */
    public static boolean emptyRange(int start, int end) {
        if (start < end) {
            clampedStrips++;
            return false;
        }
        emptyStrips++;
        return true;
    }

    /** First loop value at or after {@code low}, on the {@code start + k * mult} lattice. */
    static int clampStart(int start, int mult, int low) {
        if (start >= low || mult < 1) {
            return start;
        }
        return start + (low - start + mult - 1) / mult * mult;
    }

    /** Exclusive loop bound that still admits a line at {@code high}. */
    static int clampEnd(int end, int high) {
        return Math.min(end, high + 1);
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static String stats() {
        return "emptyStrips="
                + emptyStrips
                + " clampedStrips="
                + clampedStrips
                + " vanillaStrips="
                + vanillaStrips
                + " enabled="
                + enabled;
    }
}
