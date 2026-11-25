package io.pzstorm.storm.advice.client.regionbuildings;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * Remembers each cell's world regions for the length of one client building rebuild.
 *
 * <p>{@code WorldRegionToMetaGrid.clientProcessBuildings} scans every changed cell and its eight
 * neighbours in a remove phase and again in a create phase, and each scan walks all 32 levels of
 * every chunk in the cell. Neighbouring changed cells share neighbours, so the same cell is scanned
 * many times. The rebuild changes which building a region belongs to and never the regions of a
 * cell, so between {@link #begin} and {@link #end} each cell is scanned once and later scans are
 * served from a copy. {@link StormRebuildSpread} opens the same window earlier, when it starts
 * preparing a rebuild on the waiting root.
 */
public final class StormRegionScan {

    private static final HashMap<Long, Object[]> CELLS = new HashMap<>();
    private static Thread rebuilding;
    private static Object onlyRoot;

    private StormRegionScan() {}

    /** Starts serving repeated cell scans from memory on the calling thread. */
    public static void begin() {
        begin(null);
    }

    /** As {@link #begin()}, but only for scans of {@code root} until {@link #anyRoot()}. */
    static void begin(Object root) {
        CELLS.clear();
        onlyRoot = root;
        rebuilding = Thread.currentThread();
    }

    static void anyRoot() {
        onlyRoot = null;
    }

    public static void end() {
        rebuilding = null;
        onlyRoot = null;
        CELLS.clear();
    }

    /** Fills {@code out} with the remembered scan of a cell and reports whether it had one. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean serve(Object root, int cellX, int cellY, ArrayList out) {
        if (rebuilding != Thread.currentThread() || out == null || foreign(root)) {
            return false;
        }
        if (StormRebuildSpread.removing()) {
            out.clear();
            StormRebuildSpread.serveCleared(cellX, cellY, out);
            return true;
        }
        Object[] regions = CELLS.get(key(cellX, cellY));
        if (regions == null) {
            return false;
        }
        out.clear();
        out.ensureCapacity(regions.length);
        for (Object region : regions) {
            out.add(region);
        }
        return true;
    }

    public static void store(Object root, int cellX, int cellY, ArrayList<?> scanned) {
        if (rebuilding == Thread.currentThread() && scanned != null && !foreign(root)) {
            CELLS.put(key(cellX, cellY), scanned.toArray());
        }
    }

    private static boolean foreign(Object root) {
        return onlyRoot != null && onlyRoot != root;
    }

    /** The remembered scan of a cell, or null. The array is shared and must not be changed. */
    static Object[] cell(int cellX, int cellY) {
        return rebuilding == Thread.currentThread() ? CELLS.get(key(cellX, cellY)) : null;
    }

    static long key(int cellX, int cellY) {
        return ((long) cellX << 32) | (cellY & 0xFFFFFFFFL);
    }
}
