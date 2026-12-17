package io.pzstorm.storm.advice.neighbourpass;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.lang.reflect.Field;
import java.util.ArrayList;
import zombie.iso.IsoChunk;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;

/**
 * Remembers what one {@code IsoChunk.loadInMainThread} call has already worked out, so the repeats
 * can be skipped.
 *
 * <p>The vanilla pass reaches most border squares several times. Each visit rebuilds the square's
 * properties and tests the same pairs of squares for collision, pathfinding and vision. Once every
 * square exists and its properties are fresh, those answers do not change within the pass.
 *
 * <p>Stairs and slopes are the exception. Their collision and path tests also read the links
 * between neighbouring squares, and the pass makes those links one square at a time. Pairs next to
 * stairs or a slope are therefore tested every time.
 *
 * <p>The memory covers the chunk and {@value #MARGIN} squares around it. A square outside that area
 * runs vanilla, and so does any thread other than the one inside the pass.
 *
 * <p>Re-validate on each game update: {@code loadInMainThread} still creates every missing square
 * before the first recalculation; {@code RecalcProperties} still reads only the square itself; the
 * collision, path and vision tests still read only the properties and existence of squares, plus
 * neighbour links where a square has stairs or a slope; {@code setBlockedGridPointers} still reads
 * only the square's own path bits, stairs and floor flags, and the floor flags of the square above.
 */
public final class NeighbourPass {

    static final int MARGIN = 4;
    static final int WIDTH = 16;
    static final int LEVELS = 64;
    static final int MIN_LEVEL = -32;

    public static volatile boolean enabled = true;
    public static volatile boolean failed;

    /** The thread inside a pass, or null. Other threads only compare it with themselves. */
    public static Thread owner;

    public static long passes;
    public static long passNanos;
    public static long vanillaPasses;
    public static long vanillaPassNanos;
    public static long propertiesSkipped;
    public static long pairsSkipped;
    public static long pairsRun;
    public static long pointersSkipped;

    private static final int[] STAMP = new int[WIDTH * WIDTH * LEVELS];
    private static final int[] COLLIDE = new int[STAMP.length];
    private static final int[] PATH = new int[STAMP.length];
    private static final int[] VISION = new int[STAMP.length];
    private static final boolean[] REFRESHED = new boolean[STAMP.length];
    private static final boolean[] READS_LINKS = new boolean[STAMP.length];
    private static final boolean[] PROPERTIES = new boolean[STAMP.length];
    private static final boolean[] POINTERS = new boolean[STAMP.length];

    private static int generation = 1;
    private static boolean prepared;
    private static IsoChunk chunk;
    private static int originX;
    private static int originY;
    private static ArrayList<?> newSquares;

    private NeighbourPass() {}

    /** Returns the start time, which {@link #end} takes back. */
    public static long begin(Object loading) {
        owner = null;
        if (enabled && !failed) {
            try {
                if (newSquares == null) {
                    Field field = IsoChunk.class.getDeclaredField("newSquareList");
                    field.setAccessible(true);
                    newSquares = (ArrayList<?>) field.get(null);
                }
                chunk = (IsoChunk) loading;
                originX = chunk.wx * 8 - MARGIN;
                originY = chunk.wy * 8 - MARGIN;
                forget();
                owner = Thread.currentThread();
            } catch (Throwable t) {
                fail(t);
            }
        }
        return System.nanoTime();
    }

    public static void end(long started) {
        long nanos = System.nanoTime() - started;
        if (owner == null) {
            vanillaPasses++;
            vanillaPassNanos += nanos;
        } else {
            passes++;
            passNanos += nanos;
        }
        owner = null;
        chunk = null;
    }

    /** A new square can change its neighbours' answers. */
    public static void squareCreated() {
        if (owner == Thread.currentThread()) {
            forget();
        }
    }

    private static void forget() {
        generation++;
        prepared = false;
    }

    public static boolean skipProperties(Object square) {
        if (owner != Thread.currentThread()) {
            return false;
        }
        int slot = slot((IsoGridSquare) square);
        if (slot < 0) {
            return false;
        }
        if (PROPERTIES[slot]) {
            propertiesSkipped++;
            return true;
        }
        PROPERTIES[slot] = true;
        return false;
    }

    public static boolean skipCollide(Object from, Object to) {
        return owner == Thread.currentThread() && skipPair(COLLIDE, from, to) >= 0;
    }

    public static boolean skipVision(Object from, Object to) {
        return owner == Thread.currentThread() && skipPair(VISION, from, to) >= 0;
    }

    public static boolean skipPath(Object from, Object to) {
        if (owner != Thread.currentThread()) {
            return false;
        }
        if (skipPair(PATH, from, to) >= 0) {
            return true;
        }
        int slot = slot((IsoGridSquare) from);
        if (slot >= 0) {
            POINTERS[slot] = false;
        }
        return false;
    }

    public static boolean skipPointers(Object square) {
        if (owner != Thread.currentThread()) {
            return false;
        }
        int slot = slot((IsoGridSquare) square);
        if (slot < 0) {
            return false;
        }
        if (POINTERS[slot]) {
            pointersSkipped++;
            return true;
        }
        POINTERS[slot] = true;
        return false;
    }

    /**
     * {@code RecalcAllWithNeighbour} writes the links of both squares itself, so they are redone.
     */
    public static void linkWritten(Object square, Object direction) {
        if (owner != Thread.currentThread()) {
            return;
        }
        IsoGridSquare from = (IsoGridSquare) square;
        IsoDirections dir = (IsoDirections) direction;
        int x = from.x - originX;
        int y = from.y - originY;
        forgetPointers(currentSlot(x, y, from.z));
        forgetPointers(currentSlot(x + dir.dx(), y + dir.dy(), from.z));
    }

    private static void forgetPointers(int slot) {
        if (slot >= 0) {
            POINTERS[slot] = false;
        }
    }

    /** Returns the slot when the pair is already done, otherwise -1 after marking it done. */
    private static int skipPair(int[] done, Object from, Object to) {
        if (to == null) {
            return -1;
        }
        if (!prepared) {
            try {
                prepare();
            } catch (Throwable t) {
                fail(t);
                return -1;
            }
        }
        IsoGridSquare a = (IsoGridSquare) from;
        IsoGridSquare b = (IsoGridSquare) to;
        int bit = pairBit(b.x - a.x, b.y - a.y, b.z - a.z);
        int slot = slot(a);
        if (bit == 0 || slot < 0 || (done != VISION && READS_LINKS[slot])) {
            return -1;
        }
        if ((done[slot] & bit) != 0) {
            pairsSkipped++;
            return slot;
        }
        done[slot] |= bit;
        pairsRun++;
        return -1;
    }

    static int pairBit(int dx, int dy, int dz) {
        if (dx < -1 || dx > 1 || dy < -1 || dy > 1 || dz < -1 || dz > 1) {
            return 0;
        }
        return 1 << ((dx + 1) + (dy + 1) * 3 + (dz + 1) * 9);
    }

    static int slotIndex(int x, int y, int level) {
        int z = level - MIN_LEVEL;
        if (x < 0 || x >= WIDTH || y < 0 || y >= WIDTH || z < 0 || z >= LEVELS) {
            return -1;
        }
        return x + y * WIDTH + z * WIDTH * WIDTH;
    }

    private static int slot(IsoGridSquare square) {
        return currentSlot(square.x - originX, square.y - originY, square.z);
    }

    private static int currentSlot(int x, int y, int z) {
        int slot = slotIndex(x, y, z);
        if (slot >= 0 && STAMP[slot] != generation) {
            STAMP[slot] = generation;
            COLLIDE[slot] = 0;
            PATH[slot] = 0;
            VISION[slot] = 0;
            REFRESHED[slot] = false;
            READS_LINKS[slot] = false;
            PROPERTIES[slot] = false;
            POINTERS[slot] = false;
        }
        return slot;
    }

    /**
     * Rebuilds the properties the pass would rebuild anyway, before the first pair is tested. A
     * pair is tested once, so it has to see the final properties.
     */
    private static void prepare() {
        prepared = true;
        for (int i = 0; i < newSquares.size(); i++) {
            IsoGridSquare created = (IsoGridSquare) newSquares.get(i);
            refreshAround(created.x, created.y, created.z);
        }
        int x = originX + MARGIN;
        int y = originY + MARGIN;
        int top = Math.min(chunk.maxLevel + 1, MIN_LEVEL + LEVELS - 1);
        for (int z = Math.max(chunk.minLevel - 1, MIN_LEVEL); z <= top; z++) {
            for (int i = -1; i <= 8; i++) {
                for (int depth = -1; depth <= 1; depth++) {
                    refresh(x + i, y + depth, z);
                    refresh(x + i, y + 7 - depth, z);
                    refresh(x + depth, y + i, z);
                    refresh(x + 7 - depth, y + i, z);
                }
            }
        }
    }

    static boolean readsLinks(int x, int y, int z) {
        return READS_LINKS[currentSlot(x, y, z)];
    }

    private static void refreshAround(int x, int y, int z) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    refresh(x + dx, y + dy, z + dz);
                }
            }
        }
    }

    private static void refresh(int x, int y, int z) {
        int slot = currentSlot(x - originX, y - originY, z);
        if (slot >= 0 && REFRESHED[slot]) {
            return;
        }
        if (slot >= 0) {
            REFRESHED[slot] = true;
        }
        IsoGridSquare square = IsoGridSquare.cellGetSquare.getGridSquare(x, y, z);
        if (square == null) {
            return;
        }
        square.solidFloorCached = false;
        square.RecalcPropertiesIfNeeded();
        if (square.HasStairs() || square.getSlopedSurfaceDirection() != null) {
            markLinkReaders(x - originX, y - originY, z);
        }
    }

    /** A pair's tests look at squares up to one step away from its first square. */
    static void markLinkReaders(int x, int y, int z) {
        for (int dz = -1; dz <= 1; dz++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int slot = currentSlot(x + dx, y + dy, z + dz);
                    if (slot >= 0) {
                        READS_LINKS[slot] = true;
                    }
                }
            }
        }
    }

    private static void fail(Throwable t) {
        failed = true;
        owner = null;
        LOGGER.error("NeighbourPass is off; chunks connect to their neighbours as vanilla", t);
    }
}
