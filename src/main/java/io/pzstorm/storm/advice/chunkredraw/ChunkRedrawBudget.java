package io.pzstorm.storm.advice.chunkredraw;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.client.render.RendererHooks;
import java.util.HashMap;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * Caps the time the client spends redrawing chunk textures in one frame.
 *
 * <p>{@code FBORenderChunkManager.beginRenderChunkLevel} asks {@link #isDirty} in place of {@code
 * FBORenderLevels.isDirty(int, float)}. The clock starts at the first dirty level group of a frame.
 * Once {@link #budgetMicros} have passed, a dirty group reports clean for this frame, so the
 * renderer draws its previous texture and its cached per-frame square lists, and the dirty flag
 * stays set for the next frame.
 *
 * <p>A group always redraws when its texture is new and holds nothing yet, when it sits within one
 * chunk of the camera character, when fewer than {@link #minPerFrame} groups have redrawn this
 * frame, or when it has waited {@link #maxDeferFrames} frames.
 *
 * <p>Both levels of a group must get the same answer within a frame, because the renderer opens the
 * texture on the lower level and closes it on the upper one. The single-entry memo relies on {@code
 * renderOneChunk} asking for the levels of one chunk back to back.
 *
 * <p>All state belongs to MainThread.
 */
public final class ChunkRedrawBudget {

    public static final long DIRTY_CREATE = 512L;

    public static volatile int budgetMicros =
            Integer.getInteger("storm.client.chunkRedrawBudgetMicros", 2000);
    public static volatile int minPerFrame = 2;
    public static volatile int maxDeferFrames = 20;
    public static volatile boolean failed;

    public static long redrawn;
    public static long deferred;
    public static long forcedFresh;
    public static long forcedNear;
    public static long forcedAge;
    public static int maxRedrawnInFrame;
    public static long groupRedraws;

    private static final HashMap<Long, Integer> FIRST_DEFERRED = new HashMap<>();
    private static int frame = Integer.MIN_VALUE;
    private static int usedThisFrame;
    private static long frameStartNanos;
    private static Object memoLevels;
    private static int memoMinLevel;
    private static int memoFrame = Integer.MIN_VALUE;
    private static boolean memoAllow;

    private ChunkRedrawBudget() {}

    public static boolean active() {
        return budgetMicros > 0 && !failed && !RendererHooks.get().drawsWorld();
    }

    public static boolean isDirty(Object renderLevels, int level, float cameraZoom) {
        FBORenderLevels levels = (FBORenderLevels) renderLevels;
        int now = IsoCamera.frameState.frameCount;
        if (!levels.isDirty(level, cameraZoom)) {
            return false;
        }
        int minLevel = FBORenderLevels.calculateMinLevel(level);
        if (levels == memoLevels && minLevel == memoMinLevel && now == memoFrame) {
            return memoAllow;
        }
        boolean redraw = true;
        if (active()) {
            try {
                redraw = allow(levels, level, cameraZoom, minLevel, now);
            } catch (Throwable t) {
                failed = true;
                LOGGER.error("Chunk redraw budget is off; chunk textures redraw as vanilla", t);
                redraw = true;
            }
        }
        if (redraw) {
            groupRedraws++;
        }
        memoLevels = levels;
        memoMinLevel = minLevel;
        memoFrame = now;
        memoAllow = redraw;
        return redraw;
    }

    /** Vanilla empties a group's cached square lists on invalidate; a held group draws them. */
    public static boolean clearCachedSquaresOnInvalidate() {
        return FBORenderLevels.clearCachedSquares && !active();
    }

    static long key(FBORenderLevels levels, int minLevel) {
        IsoChunk chunk = levels.getChunk();
        return ((long) (chunk.wx & 0xFFFFF) << 30)
                | ((long) (chunk.wy & 0xFFFFF) << 10)
                | ((long) ((minLevel / 2 + 32) & 0x7F) << 3)
                | (levels.getPlayerIndex() & 0x7);
    }

    private static boolean allow(
            FBORenderLevels levels, int level, float cameraZoom, int minLevel, int now) {
        if (now != frame) {
            if (usedThisFrame > maxRedrawnInFrame) {
                maxRedrawnInFrame = usedThisFrame;
            }
            frame = now;
            usedThisFrame = 0;
            frameStartNanos = System.nanoTime();
        }
        IsoChunk chunk = levels.getChunk();
        Long key = key(levels, minLevel);
        boolean allow;
        if (levels.isDirty(level, DIRTY_CREATE, cameraZoom)) {
            forcedFresh++;
            allow = true;
        } else if (nearCamera(chunk)) {
            forcedNear++;
            allow = true;
        } else {
            Integer first = FIRST_DEFERRED.get(key);
            int waited = first == null ? 0 : now - first;
            if (first != null && (waited >= maxDeferFrames || waited < 0)) {
                forcedAge++;
                allow = true;
            } else if (usedThisFrame < minPerFrame
                    || System.nanoTime() - frameStartNanos < budgetMicros * 1000L) {
                allow = true;
            } else {
                allow = false;
                deferred++;
                if (first == null) {
                    if (FIRST_DEFERRED.size() > 4096) {
                        FIRST_DEFERRED.clear();
                    }
                    FIRST_DEFERRED.put(key, now);
                }
            }
        }
        if (allow) {
            usedThisFrame++;
            redrawn++;
            if (!FIRST_DEFERRED.isEmpty()) {
                FIRST_DEFERRED.remove(key);
            }
        }
        return allow;
    }

    private static boolean nearCamera(IsoChunk chunk) {
        int cx = (int) Math.floor(IsoCamera.frameState.camCharacterX / 8.0F);
        int cy = (int) Math.floor(IsoCamera.frameState.camCharacterY / 8.0F);
        return Math.abs(chunk.wx - cx) <= 1 && Math.abs(chunk.wy - cy) <= 1;
    }

    public static String stats() {
        return "budgetMicros="
                + budgetMicros
                + " minPerFrame="
                + minPerFrame
                + " maxDeferFrames="
                + maxDeferFrames
                + " failed="
                + failed
                + " redrawn="
                + redrawn
                + " deferred="
                + deferred
                + " forcedFresh="
                + forcedFresh
                + " forcedNear="
                + forcedNear
                + " forcedAge="
                + forcedAge
                + " maxRedrawnInFrame="
                + maxRedrawnInFrame
                + " groupRedraws="
                + groupRedraws;
    }

    public static void resetStats() {
        redrawn = 0;
        deferred = 0;
        forcedFresh = 0;
        forcedNear = 0;
        forcedAge = 0;
        maxRedrawnInFrame = 0;
        groupRedraws = 0;
    }
}
