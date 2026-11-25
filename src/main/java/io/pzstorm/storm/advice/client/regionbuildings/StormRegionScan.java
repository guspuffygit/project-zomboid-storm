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
 * served from a copy.
 */
public final class StormRegionScan {

    private static final HashMap<Long, Object[]> CELLS = new HashMap<>();
    private static Thread rebuilding;

    private StormRegionScan() {}

    /** Starts serving repeated cell scans from memory on the calling thread. */
    public static void begin() {
        CELLS.clear();
        rebuilding = Thread.currentThread();
    }

    public static void end() {
        rebuilding = null;
        CELLS.clear();
    }

    /** Fills {@code out} with the remembered scan of a cell and reports whether it had one. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean serve(int cellX, int cellY, ArrayList out) {
        if (rebuilding != Thread.currentThread() || out == null) {
            return false;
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

    public static void store(int cellX, int cellY, ArrayList<?> scanned) {
        if (rebuilding == Thread.currentThread() && scanned != null) {
            CELLS.put(key(cellX, cellY), scanned.toArray());
        }
    }

    private static long key(int cellX, int cellY) {
        return ((long) cellX << 32) | (cellY & 0xFFFFFFFFL);
    }
}
