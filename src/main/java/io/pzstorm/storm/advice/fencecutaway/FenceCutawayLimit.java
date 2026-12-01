package io.pzstorm.storm.advice.fencecutaway;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.client.render.RendererHooks;
import zombie.iso.IsoGridSquare;

/**
 * Bounds how far along an exterior wall or fence a point of interest can lower it.
 *
 * <p>{@code CutawayWall.shouldCutawayFence(square, range)} lowers a wall segment when the square
 * sits within {@code range} squares in front of the wall line, however far along the line it is. A
 * long fence therefore lowers across the whole screen. With {@link #maxAlongSquares} above zero, a
 * vanilla yes also needs the square within that many squares of the segment, measured along the
 * wall. Zero is vanilla. Inside the limit the answer is vanilla's.
 *
 * <p>The limit starts at {@value #DEFAULT_MAX_ALONG_SQUARES} squares. {@code
 * -Dstorm.client.fenceCutawayReach=<squares>} sets another starting value, and 0 starts vanilla.
 *
 * <p>A wall segment covers {@code [x1, x2)} at {@code y1} when {@code y1 == y2}, and {@code [y1,
 * y2)} at {@code x1} otherwise. All state belongs to MainThread.
 *
 * <p>Re-validate on each game update: {@code IsoGridSquare.x}/{@code y} still public int world
 * coordinates; the segment span convention above still matching {@code CutawayWall}.
 */
public final class FenceCutawayLimit {

    public static final int DEFAULT_MAX_ALONG_SQUARES = 30;
    public static final int STARTING_MAX_ALONG_SQUARES =
            Math.max(
                    0,
                    Integer.getInteger(
                            "storm.client.fenceCutawayReach", DEFAULT_MAX_ALONG_SQUARES));

    public static volatile int maxAlongSquares = STARTING_MAX_ALONG_SQUARES;
    public static volatile boolean failed;

    public static long kept;
    public static long dropped;

    private FenceCutawayLimit() {}

    public static boolean active() {
        return maxAlongSquares > 0 && !failed && !RendererHooks.get().drawsWorld();
    }

    /** Called only after vanilla said yes. */
    public static boolean within(Object square, int x1, int y1, int x2, int y2) {
        int limit = maxAlongSquares;
        if (limit <= 0 || failed) {
            return true;
        }
        try {
            IsoGridSquare sq = (IsoGridSquare) square;
            boolean ok = inside(sq.x, sq.y, x1, y1, x2, y2, limit);
            if (ok) {
                kept++;
            } else {
                dropped++;
            }
            return ok;
        } catch (Throwable t) {
            failed = true;
            LOGGER.error("Fence cutaway limit is off; fences lower as vanilla", t);
            return true;
        }
    }

    static boolean inside(int x, int y, int x1, int y1, int x2, int y2, int limit) {
        return y1 == y2 ? alongDistance(x, x1, x2) <= limit : alongDistance(y, y1, y2) <= limit;
    }

    /** Squares from {@code at} to the half-open span {@code [from, to)}; zero inside it. */
    static int alongDistance(int at, int from, int to) {
        if (at < from) {
            return from - at;
        }
        int last = Math.max(from, to - 1);
        return at > last ? at - last : 0;
    }

    public static String stats() {
        return "maxAlongSquares="
                + maxAlongSquares
                + " failed="
                + failed
                + " kept="
                + kept
                + " dropped="
                + dropped;
    }

    public static void resetStats() {
        kept = 0;
        dropped = 0;
    }
}
