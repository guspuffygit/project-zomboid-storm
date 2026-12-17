package io.pzstorm.storm.advice.chunkslice;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnMainMenuEnterEvent;
import java.util.ArrayList;
import zombie.LoadGridsquarePerformanceWorkaround;
import zombie.Lua.LuaEventManager;
import zombie.Lua.MapObjects;
import zombie.characters.IsoPlayer;
import zombie.core.logger.ExceptionLogger;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.WorldStreamer;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.network.GameClient;
import zombie.pathfind.PolygonalMap2;
import zombie.util.CappedConcurrentQueue;

/**
 * Spreads the per-square Lua work of a loading chunk over several frames on a multiplayer client.
 *
 * <p>Vanilla {@code IsoChunk.doLoadGridsquare} runs the {@code MapObjects} load callbacks and the
 * {@code LoadGridsquare} event for every square inside one frame. While {@code
 * IsoChunkMap.updateInternal} drains the load queue, this class collects those squares and runs
 * them until the frame's budget is spent. The rest runs in the next frames, then the tile overlays,
 * then {@code LoadChunk}. The engine half of the load still runs whole, so packets and unloading
 * always find a complete chunk.
 *
 * <p>Only one chunk is ever part-loaded, because the queue looks empty until that chunk is done. A
 * chunk next to a local player loads whole. While one is queued, the drain runs at vanilla's rate.
 *
 * <p>Pathfinding and the chunk texture can see a square before its Lua runs, so a square whose
 * objects change in a handler is refreshed in both.
 *
 * <p>All state belongs to MainThread. Re-validate on each game update with the list in {@code
 * ChunkLoadSlicePatch}.
 */
public final class ChunkLoadSlicer {

    static final int QUIET_CHUNKS = 38;
    static final int BACKLOG_CHUNKS = 57;

    /** Chunks from a player at which a missing chunk gets the whole backlog budget. */
    static final int URGENT_REACH = 3;

    public static volatile boolean enabled = true;
    public static volatile boolean failed;
    public static volatile long budgetNanos = 8_000_000L;
    public static volatile long backlogBudgetNanos = 25_000_000L;

    public static long chunksSliced;
    public static long chunksCarriedOver;
    public static long chunksFinishedEarly;
    public static long squaresRun;
    public static long squaresRefreshed;
    public static long longestSliceNanos;

    private static final CappedConcurrentQueue<IsoChunk> EMPTY = new CappedConcurrentQueue<>(0);
    private static final ArrayList<IsoGridSquare> SQUARES = new ArrayList<>();
    private static final ArrayList<IsoChunk> QUEUED = new ArrayList<>();

    /** The thread draining the load queue, or null. */
    private static Thread owner;

    private static long frameStart;
    private static long frameBudget;
    private static IsoChunk collecting;
    private static IsoChunk pending;
    private static boolean chunkEventDue;
    private static int nextSquare;
    private static int nextOverlay;

    /** True while a handler can re-enter this class. */
    private static boolean running;

    private static boolean finishNow;

    private ChunkLoadSlicer() {}

    public static boolean isPending() {
        return pending != null;
    }

    public static void beginDrain() {
        if (running) {
            return;
        }
        owner = null;
        if (!enabled || failed || !GameClient.client) {
            finishPending();
            return;
        }
        owner = Thread.currentThread();
        frameStart = System.nanoTime();
        frameBudget =
                queuedWithin(URGENT_REACH)
                        ? Math.max(budgetNanos, backlogBudgetNanos)
                        : budgetFor(IsoChunk.loadGridSquare.size());
        if (pending == null) {
            return;
        }
        if (nearPlayer(pending, 1) || queuedWithin(1)) {
            finishPending();
        } else if (stillLoaded(pending)) {
            run(false);
        } else {
            drop();
        }
    }

    /** Grows with the backlog, so a fast vehicle does not outrun the queue. */
    static long budgetFor(int queued) {
        if (queued <= QUIET_CHUNKS) {
            return budgetNanos;
        }
        long over = Math.min(queued, BACKLOG_CHUNKS) - QUIET_CHUNKS;
        return budgetNanos
                + (backlogBudgetNanos - budgetNanos) * over / (BACKLOG_CHUNKS - QUIET_CHUNKS);
    }

    private static boolean queuedWithin(int reach) {
        if (IsoChunk.loadGridSquare.isEmpty()) {
            return false;
        }
        IsoChunk.loadGridSquare.copyTo(QUEUED);
        boolean near = false;
        for (int i = 0; i < QUEUED.size() && !near; i++) {
            near = nearPlayer(QUEUED.get(i), reach);
        }
        QUEUED.clear();
        return near;
    }

    public static void endDrain() {
        if (!running) {
            owner = null;
        }
    }

    /** Stands in for {@code IsoChunk.loadGridSquare} inside {@code updateInternal}. */
    public static CappedConcurrentQueue<IsoChunk> queue() {
        if (owner == Thread.currentThread()
                && (pending != null || System.nanoTime() - frameStart > frameBudget / 2)
                && (running || !queuedWithin(1))) {
            return EMPTY;
        }
        return IsoChunk.loadGridSquare;
    }

    public static void beginChunk(Object loading) {
        if (running || owner != Thread.currentThread()) {
            return;
        }
        finishPending();
        IsoChunk chunk = (IsoChunk) loading;
        if (!nearPlayer(chunk, 1)) {
            SQUARES.clear();
            nextSquare = 0;
            nextOverlay = 0;
            chunkEventDue = false;
            collecting = chunk;
        }
    }

    public static void endChunk(Object loading) {
        if (collecting == null || collecting != loading || owner != Thread.currentThread()) {
            return;
        }
        pending = collecting;
        collecting = null;
        collectSquares(pending);
        chunksSliced++;
        run(false);
        if (pending != null) {
            chunksCarriedOver++;
        }
    }

    /** Stands in for {@code MapObjects.loadGridSquare} inside {@code doLoadGridsquare}. */
    public static void loadSquare(IsoGridSquare square) {
        if (!isCollecting()) {
            MapObjects.loadGridSquare(square);
        }
    }

    /** Stands in for {@code LuaEventManager.triggerEvent} inside {@code doLoadGridsquare}. */
    public static void event(String name, Object argument) {
        if (isCollecting()) {
            if ("LoadGridsquare".equals(name)) {
                return;
            }
            if ("LoadChunk".equals(name)) {
                chunkEventDue = true;
                return;
            }
        }
        LuaEventManager.triggerEvent(name, argument);
    }

    /** True skips {@code loadGridSquareIfNeeded}, whose work then runs after the Lua work. */
    public static boolean deferOverlay() {
        return isCollecting();
    }

    /** Empty squares count, because a handler can put the first object on one. */
    private static void collectSquares(IsoChunk chunk) {
        for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
            for (int x = 0; x < 8; x++) {
                for (int y = 0; y < 8; y++) {
                    IsoGridSquare square = chunk.getGridSquare(x, y, z);
                    if (square != null) {
                        SQUARES.add(square);
                    }
                }
            }
        }
    }

    private static boolean isCollecting() {
        return collecting != null && owner == Thread.currentThread();
    }

    public static void beforeRemove(Object chunk) {
        if (pending == null || pending != chunk) {
            return;
        }
        if (WorldStreamer.instance.finished) {
            drop();
        } else if (running) {
            finishNow = true;
        } else {
            chunksFinishedEarly++;
            run(true);
        }
    }

    public static void finishPending() {
        if (pending == null || running) {
            return;
        }
        if (stillLoaded(pending)) {
            chunksFinishedEarly++;
            run(true);
        } else {
            drop();
        }
    }

    /** Lets go of the old world once the player leaves it. */
    @SubscribeEvent
    public static void onMainMenuEnter(OnMainMenuEnterEvent event) {
        drop();
    }

    /**
     * Runs pending work until the budget is spent, or all of it when {@code whole} is set. A
     * handler that unloads the chunk sets {@link #finishNow}, so the rest runs now and in order.
     */
    private static void run(boolean whole) {
        IsoChunk chunk = pending;
        long started = System.nanoTime();
        IsoChunkMap.bSettingChunk.lock();
        boolean preventHotSave = chunk.preventHotSave;
        chunk.preventHotSave = true;
        running = true;
        finishNow = whole;
        try {
            while (pending == chunk && (finishNow || hasBudget())) {
                if (nextSquare < SQUARES.size()) {
                    runSquare(SQUARES.get(nextSquare++));
                } else if (nextOverlay < SQUARES.size()) {
                    runOverlay(SQUARES.get(nextOverlay++));
                } else {
                    boolean due = chunkEventDue;
                    drop();
                    chunk.preventHotSave = preventHotSave;
                    if (due) {
                        chunkEvent(chunk);
                    }
                }
            }
        } catch (Throwable t) {
            failed = true;
            LOGGER.error("ChunkLoadSlicer is off; chunks load whole as vanilla", t);
        } finally {
            running = false;
            chunk.preventHotSave = preventHotSave;
            IsoChunkMap.bSettingChunk.unlock();
            if (!whole) {
                longestSliceNanos = Math.max(longestSliceNanos, System.nanoTime() - started);
            }
        }
    }

    private static boolean hasBudget() {
        return System.nanoTime() - frameStart < frameBudget;
    }

    private static void chunkEvent(IsoChunk chunk) {
        try {
            LuaEventManager.triggerEvent("LoadChunk", chunk);
        } catch (Throwable t) {
            ExceptionLogger.logException(t);
        }
    }

    private static void runSquare(IsoGridSquare square) {
        if (square.getObjects().isEmpty()) {
            return;
        }
        squaresRun++;
        int before = fingerprint(square);
        try {
            MapObjects.loadGridSquare(square);
            LuaEventManager.triggerEvent("LoadGridsquare", square);
        } catch (Throwable t) {
            ExceptionLogger.logException(t);
        }
        if (fingerprint(square) != before && square.chunk != null && stillLoaded(square.chunk)) {
            squaresRefreshed++;
            square.invalidateRenderChunkLevel(FBORenderChunk.DIRTY_OBJECT_MODIFY);
            PolygonalMap2.instance.squareChanged(square);
        }
    }

    private static void runOverlay(IsoGridSquare square) {
        if (square.getObjects().isEmpty() || square.isOverlayDone()) {
            return;
        }
        try {
            int before = fingerprint(square);
            LoadGridsquarePerformanceWorkaround.LoadGridsquare(square);
            if (fingerprint(square) != before) {

                // The chunk may already have been drawn without these overlays.

                square.invalidateRenderChunkLevel(FBORenderChunk.DIRTY_OBJECT_MODIFY);
            }
        } catch (Throwable t) {
            ExceptionLogger.logException(t);
        }
    }

    private static int fingerprint(IsoGridSquare square) {
        int hash = square.getObjects().size();
        for (int i = 0; i < square.getObjects().size(); i++) {
            IsoObject object = square.getObjects().get(i);
            hash = 31 * hash + System.identityHashCode(object.sprite);
            hash = 31 * hash + System.identityHashCode(object.overlaySprite);
            hash = 31 * hash + System.identityHashCode(object.overlaySpriteColor);
            hash = 31 * hash + System.identityHashCode(object.attachedAnimSprite);
            if (object.attachedAnimSprite != null) {
                hash = 31 * hash + object.attachedAnimSprite.size();
            }
        }
        return hash;
    }

    private static void drop() {
        pending = null;
        SQUARES.clear();
        nextSquare = 0;
        nextOverlay = 0;
        chunkEventDue = false;
    }

    private static boolean stillLoaded(IsoChunk chunk) {
        return IsoWorld.instance != null
                && IsoWorld.instance.currentCell != null
                && IsoWorld.instance.currentCell.getChunk(chunk.wx, chunk.wy) == chunk;
    }

    private static boolean nearPlayer(IsoChunk chunk, int reach) {
        for (int i = 0; i < IsoPlayer.numPlayers; i++) {
            IsoPlayer player = IsoPlayer.players[i];
            if (player != null
                    && Math.abs(Math.floorDiv((int) Math.floor(player.getX()), 8) - chunk.wx)
                            <= reach
                    && Math.abs(Math.floorDiv((int) Math.floor(player.getY()), 8) - chunk.wy)
                            <= reach) {
                return true;
            }
        }
        return false;
    }
}
