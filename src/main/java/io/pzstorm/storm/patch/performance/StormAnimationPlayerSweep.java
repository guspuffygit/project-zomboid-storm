package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.EveryOneMinuteEvent;
import io.pzstorm.storm.event.lua.OnMainMenuEnterEvent;
import io.pzstorm.storm.event.lua.OnTickEvenPausedEvent;
import io.pzstorm.storm.metrics.StormAnimationPlayerSweepMetrics;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.SurvivorDesc;
import zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.advancedanimation.SubLayerSlot;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.statistics.counters.PoolCounter;
import zombie.util.Pool;

/**
 * Stops the animation pools from keeping characters that left the world, on the server and on the
 * client.
 *
 * <p>Two pools hold a character through the strong references in {@code Pool.PoolStacks.inUse}. The
 * {@code AnimationPlayer} pool holds it through {@code AnimationPlayer.character}, and the {@code
 * AnimLayer} pool holds it through {@code AnimLayer.character}. Both references have to go before
 * the garbage collector can take the character.
 *
 * <p>{@code IsoGameCharacter.animPlayer} is pool-allocated lazily by {@code getAnimationPlayer()}
 * and returned only by {@code releaseAnimationPlayer()}. Neither {@code
 * IsoGameCharacter.removeFromWorld()} nor any subclass override calls it, so removal alone never
 * gives the player back. Vanilla instead relies on deferred-removal lists, and only one of them
 * closes the loop:
 *
 * <ul>
 *   <li><b>Zombies</b> — {@code VirtualZombieManager.update()} moves an entry to the reuse queue 5s
 *       after removal and {@code IsoZombie.resetForReuse()} calls {@code releaseAnimationPlayer()}.
 *       Correct, and the only path that is.
 *   <li><b>Animals</b> — {@code AnimalPopulationManager.update()} expires the entry after the same
 *       5s but only stops the emitter. The {@code IsoAnimal} is then referenced by nothing, while
 *       its animation player stays in the pool's in-use set forever.
 *   <li><b>Players</b> — {@code IsoPlayer.removeFromWorld()} adds to {@code
 *       IsoPlayer.RecentlyRemoved}, but the drain ({@code IsoPlayer.UpdateRemovedEmitters}) is
 *       called under {@code if (!GameServer.server)}. On a dedicated server that list is never
 *       drained at all, so it grows one entry per removal and nothing ever releases the player.
 *   <li><b>Dead characters that never ran {@code removeFromWorld()}</b> — observed in production
 *       for both animals and zombies: dead, no square, absent from the cell, and {@code
 *       removedFromWorldMs} still 0. Nothing will bring them back and nothing will release them.
 * </ul>
 *
 * <p>The stranded players are not garbage either: {@code Pool.PoolStacks.inUse} holds a strong
 * reference, which transitively pins the character and — through {@code
 * AnimationPlayer.boneTransforms} — its {@code AnimatorsBoneTransform} objects at roughly 34:1.
 * That second pool is the one whose in-use table degenerates into the probe-length cliff {@link
 * StormPoolCompaction} repairs; this sweep removes the growth that feeds it.
 *
 * <p>Measured on a production server at 20 minutes uptime with 34 players: 2055 animation players
 * in use, 2036 of them held by characters actually in the world. Of the remaining 19, three
 * belonged to {@code IsoPlayer}s gone from the world (oldest 12.8 minutes past removal) and sixteen
 * to dead animals and zombies carrying no removal stamp at all.
 *
 * <p><b>How age is measured.</b> {@code removedFromWorldMs} is authoritative when it is set, but
 * the last bucket above never gets one, so the sweep stamps its own first-seen time the first sweep
 * it observes a character out of the world and ages from that instead. A character that returns to
 * the cell drops out of the table and starts over, so the grace period always measures an
 * uninterrupted absence.
 *
 * <p><b>Why the release goes through the character.</b> Releasing straight to the pool would leave
 * {@code character.animPlayer} pointing at a freed object, and {@code getAnimationPlayer()} only
 * re-allocates when that field is {@code null} — the next caller would get a player that the pool
 * had already handed to someone else. {@code releaseAnimationPlayer()} nulls the field as it
 * releases, so a character that comes back re-allocates cleanly. That is exactly what vanilla does
 * for a reused zombie.
 *
 * <p><b>Why a sweep and not a patch on the removal paths.</b> The decision is made from observed
 * state — the character is absent from the cell and has been for longer than the grace period —
 * rather than from an assumption at a call site about whether it will return. An animal can be
 * virtualized and re-realized as the same object, so a call-site release has to be right about the
 * future; this cannot fire for a character that is in the world, and the largest bucket has no call
 * site to patch in the first place. It also covers every holder class at once, including any added
 * by a future game update, with no bytecode to re-validate. Running on {@code EveryOneMinuteEvent}
 * puts it on the main thread, the only thread that mutates the cell membership it reads and the
 * {@code RecentlyRemoved} list it drains.
 *
 * <p><b>Animation layers.</b> {@code AdvancedAnimator.init()} allocates a root layer for every
 * character and vanilla never releases it. {@code AdvancedAnimator} uses the root layer without
 * null checks and a character can come back as the same object, so the sweep leaves the layer with
 * its animator and only takes it out of the pool's in-use set. The character then owns the layer
 * like any other object. Nothing may release that layer afterwards, because {@code Pool.release}
 * throws for an item that is not in use. Sublayers go back to their pool, because vanilla drops and
 * rebuilds those itself.
 *
 * <p><b>Descriptors.</b> Every {@code SurvivorDesc} adds itself to {@code
 * IsoWorld.survivorDescriptors} and points back at its character. The game clears that map only
 * when a world loads and never reads it, so the sweep takes the character's descriptor out.
 *
 * <p><b>On the client</b> the sweep also leaves alone local players and every player the server
 * still lists. A character that still has a model is only handed to {@code ModelManager} for
 * removal, and a later sweep reclaims it once the render thread is done with the model. Age counts
 * from the first sweep that saw the character absent, because an animal that came back keeps its
 * old removal stamp. The work is spread over frames, at most {@link #FRAME_BUDGET_NANOS} each.
 * Models drawn in the UI, mannequins and corpse renders belong to {@code AnimatedModel}, which is
 * not a character, so the sweep never sees them.
 *
 * <p>Any throwable turns the sweep off for the session.
 */
public final class StormAnimationPlayerSweep {

    /**
     * When the sweep first saw each absent character. Rebuilt every sweep, so a character that
     * returns to the world loses its entry and starts the grace period over.
     */
    private static Map<IsoGameCharacter, Long> firstSeenOutOfWorld = new IdentityHashMap<>();

    static final long FRAME_BUDGET_NANOS = 250_000L;

    private static final int SCAN_BATCH = 16;

    private static final ArrayDeque<IsoGameCharacter> PENDING = new ArrayDeque<>();

    private static final Map<String, Integer> RECLAIMED = new HashMap<>();

    private static List<Object> scan;

    private static int scanIndex;

    private static Map<IsoGameCharacter, Long> nextFirstSeen;

    private static int stranded;

    private static boolean trustRemovalStamp;

    private static long scanMs;

    private static long scanGraceMs;

    private static Field playerPoolField;

    private static Field layerPoolField;

    private static Field subLayersField;

    private static Field poolStacksField;

    private static Field animPlayerField;

    private static Field counterStacksField;

    private static Field lockField;

    private static Field recentlyRemovedField;

    private static boolean resolved;

    private static boolean failed;

    private static long lastSweepNanos;

    private static boolean everSwept;

    private StormAnimationPlayerSweep() {}

    /**
     * How long a character has been continuously out of the world. Prefers vanilla's removal stamp
     * and falls back to the first sweep that saw it absent. Negative ages — a stamp in the future,
     * or a clock that moved backwards — are treated as zero rather than as long expired.
     */
    public static long resolveAgeMs(
            long removedFromWorldMs, long firstSeenOutOfWorldMs, long nowMs) {
        long since = removedFromWorldMs > 0 ? removedFromWorldMs : firstSeenOutOfWorldMs;
        long age = nowMs - since;
        return age > 0 ? age : 0;
    }

    public static boolean isReclaimable(boolean inWorld, long ageMs, long graceMs) {
        return !inWorld && ageMs >= graceMs;
    }

    @SubscribeEvent
    public static void onEveryOneMinute(EveryOneMinuteEvent event) {
        sweep();
    }

    @SubscribeEvent
    public static void onFrame(OnTickEvenPausedEvent event) {
        if (!isBusy()) {
            return;
        }
        try {
            if (currentCell() == null) {
                forgetCharacters();
                return;
            }
            work(StormAnimationPlayerSweep::isAlive, FRAME_BUDGET_NANOS);
        } catch (Throwable t) {
            disable(t);
        }
    }

    @SubscribeEvent
    public static void onMainMenuEnter(OnMainMenuEnterEvent event) {
        forgetCharacters();
    }

    public static void sweep() {
        if (failed
                || !StormAnimationPlayerSweepConfig.isEnabled()
                || isBusy()
                || !intervalElapsed()) {
            return;
        }
        try {
            lastSweepNanos = System.nanoTime();
            everSwept = true;

            IsoCell cell = currentCell();
            if (cell == null) {
                return;
            }

            long now = System.currentTimeMillis();
            long graceMs = StormAnimationPlayerSweepConfig.graceMs();
            startScan(GameServer.server, now, graceMs);
            if (GameServer.server) {
                work(StormAnimationPlayerSweep::isAlive, Long.MAX_VALUE);
                drainRecentlyRemoved(cell, now, graceMs);
            }
        } catch (Throwable t) {
            disable(t);
        }
    }

    private static void disable(Throwable t) {
        failed = true;
        forgetCharacters();
        LOGGER.error("StormAnimationPlayerSweep failed; disabling for this session", t);
    }

    private static boolean isBusy() {
        return scan != null || !PENDING.isEmpty();
    }

    static void forgetCharacters() {
        firstSeenOutOfWorld = new IdentityHashMap<>();
        nextFirstSeen = null;
        scan = null;
        PENDING.clear();
    }

    /** Takes the snapshot that {@link #work} goes through. */
    static void startScan(boolean useRemovalStamp, long nowMs, long graceMs)
            throws ReflectiveOperationException {
        resolve();
        scan = snapshotInUse(playerPoolField);
        StormAnimationPlayerSweepMetrics.setInUse(scan.size());
        int players = scan.size();
        scan.addAll(snapshotInUse(layerPoolField));
        StormAnimationPlayerSweepMetrics.setLayersInUse(scan.size() - players);
        scanIndex = 0;
        stranded = 0;
        nextFirstSeen = new IdentityHashMap<>();
        trustRemovalStamp = useRemovalStamp;
        scanMs = nowMs;
        scanGraceMs = graceMs;
    }

    /** Finishes the scan, then reclaims what it found, until the budget is spent. */
    static void work(Predicate<IsoGameCharacter> alive, long budgetNanos)
            throws ReflectiveOperationException {
        long start = System.nanoTime();
        if (scan != null) {
            while (scanIndex < scan.size()) {
                visit(scan.get(scanIndex++), alive);
                if (scanIndex % SCAN_BATCH == 0 && System.nanoTime() - start >= budgetNanos) {
                    return;
                }
            }
            scan = null;
            firstSeenOutOfWorld = nextFirstSeen;
            nextFirstSeen = null;
            StormAnimationPlayerSweepMetrics.setStranded(stranded);
            StormAnimationPlayerSweepMetrics.setOutOfWorld(
                    firstSeenOutOfWorld.size() - PENDING.size());
        }
        reclaimPending(alive, start, budgetNanos);
    }

    private static void visit(Object item, Predicate<IsoGameCharacter> alive)
            throws ReflectiveOperationException {
        IsoGameCharacter chr;
        if (item instanceof AnimationPlayer player) {
            chr = player.getIsoGameCharacter();
            if (chr != null && animPlayerField.get(chr) != player) {
                stranded++;
                return;
            }
        } else {
            chr = ((AnimLayer) item).getVariableSource() instanceof IsoGameCharacter c ? c : null;
        }
        if (chr == null || alive.test(chr)) {
            return;
        }
        Long firstSeen = firstSeenOutOfWorld.getOrDefault(chr, scanMs);
        if (nextFirstSeen.putIfAbsent(chr, firstSeen) != null) {
            return;
        }
        long removedMs = trustRemovalStamp ? chr.removedFromWorldMs : 0L;
        if (isReclaimable(false, resolveAgeMs(removedMs, firstSeen, scanMs), scanGraceMs)) {
            PENDING.add(chr);
        }
    }

    private static void reclaimPending(
            Predicate<IsoGameCharacter> alive, long startNanos, long budgetNanos)
            throws ReflectiveOperationException {
        IsoGameCharacter chr;
        while ((chr = PENDING.poll()) != null) {
            if (alive.test(chr)) {
                firstSeenOutOfWorld.remove(chr);
            } else if (!GameServer.server && hasModel(chr)) {
                if (!isOnSquare(chr)) {
                    chr.setSceneCulled(true);
                }
            } else {
                reclaim(chr);
                firstSeenOutOfWorld.remove(chr);
            }
            if (System.nanoTime() - startNanos >= budgetNanos) {
                break;
            }
        }
        if (PENDING.isEmpty() && !RECLAIMED.isEmpty()) {
            LOGGER.info(
                    "StormAnimationPlayerSweep: released characters that left the world from the"
                            + " animation pools — {}",
                    RECLAIMED);
            RECLAIMED.clear();
        }
    }

    private static void reclaim(IsoGameCharacter chr) throws ReflectiveOperationException {
        String holder = chr.getClass().getSimpleName();
        AdvancedAnimator animator = chr.getAdvancedAnimator();
        AnimLayer root = animator.getRootLayer();
        String state = animator.getCurrentStateName();

        // The layers' LiveAnimNodes hold tracks that belong to the animation player, and releasing
        // them can allocate a player again, so the layers go first.
        animator.reset();
        List<?> subLayers = (List<?>) subLayersField.get(animator);
        for (Object slot : subLayers) {
            Pool.tryRelease((SubLayerSlot) slot);
        }
        subLayers.clear();

        if (chr.hasAnimationPlayer()) {
            chr.releaseAnimationPlayer();
            StormAnimationPlayerSweepMetrics.recordReclaimed(holder, 1);
        }
        if (root != null) {
            // The server applies an animator state only when the action state changes, so a
            // character that comes back needs the state it left with.
            if (state != null && animator.containsState(state)) {
                root.transitionTo(animator.animSet.GetState(state));
            }
            if (detach(root)) {
                StormAnimationPlayerSweepMetrics.recordLayerDetached(holder);
            }
        }
        forgetDescriptor(chr);
        RECLAIMED.merge(holder, 1, Integer::sum);
    }

    static void forgetDescriptor(IsoGameCharacter chr) {
        SurvivorDesc desc = chr.getDescriptor();
        if (desc != null && IsoWorld.instance != null) {
            IsoWorld.instance.survivorDescriptors.remove(desc.getID(), desc);
        }
    }

    private static boolean detach(AnimLayer layer) throws ReflectiveOperationException {
        Pool.PoolStacks stacks = (Pool.PoolStacks) poolStacksField.get(layer.getPoolReference());
        synchronized (lockField.get(stacks)) {
            return stacks.getInUse().remove(layer);
        }
    }

    static int pendingCount() {
        return PENDING.size();
    }

    private static boolean hasModel(IsoGameCharacter chr) {
        return chr.isAddedToModelManager()
                || (chr.legsSprite != null && chr.legsSprite.modelSlot != null);
    }

    private static boolean isOnSquare(IsoGameCharacter chr) {
        IsoGridSquare square = chr.getCurrentSquare();
        return square != null && square.getMovingObjects().contains(chr);
    }

    /**
     * Collects every checked-out item of a pool across every thread's stacks.
     *
     * <p>{@code Pool.getPoolStacks()} is a {@code ThreadLocal}, so reading it from the sweeping
     * thread would only ever see that thread's own set. {@code PoolCounter} keeps the set of every
     * {@code PoolStacks} the pool has handed out, and {@code Pool.alloc} registers with it
     * unconditionally, so a null counter means the pool has never allocated anything. Releasing
     * across threads is safe, because {@code Pool.release} takes the lock of the stacks the item
     * was allocated from.
     */
    private static List<Object> snapshotInUse(Field poolField) throws ReflectiveOperationException {
        List<Object> items = new ArrayList<>();
        PoolCounter counter = ((Pool<?>) poolField.get(null)).getMonitoringPoolCounter();
        if (counter == null) {
            return items;
        }
        Set<?> allStacks = (Set<?>) counterStacksField.get(counter);
        List<Object> stacksList;
        synchronized (allStacks) {
            stacksList = new ArrayList<>(allStacks);
        }
        for (Object stacks : stacksList) {
            synchronized (lockField.get(stacks)) {
                items.addAll(((Pool.PoolStacks) stacks).getInUse());
            }
        }
        return items;
    }

    /**
     * Vanilla's drain for this list runs only on the client, so on a dedicated server every removed
     * player stays in it for the life of the process — pinning the character and making the {@code
     * contains} check in {@code removeFromWorld} linear in the number of removals so far. The
     * emitter work vanilla does here is deliberately skipped: the client-side gate means a
     * dedicated server has never run it.
     */
    private static void drainRecentlyRemoved(IsoCell cell, long nowMs, long graceMs)
            throws ReflectiveOperationException {
        List<?> recentlyRemoved = (List<?>) recentlyRemovedField.get(null);
        int drained = 0;
        for (int i = recentlyRemoved.size() - 1; i >= 0; i--) {
            Object o = recentlyRemoved.get(i);
            if (!(o instanceof IsoGameCharacter)) {
                recentlyRemoved.remove(i);
                drained++;
                continue;
            }
            IsoGameCharacter chr = (IsoGameCharacter) o;
            long ageMs = resolveAgeMs(chr.removedFromWorldMs, nowMs, nowMs);
            if (inWorld(cell, chr) || isReclaimable(false, ageMs, graceMs)) {
                recentlyRemoved.remove(i);
                drained++;
            }
        }
        StormAnimationPlayerSweepMetrics.setRecentlyRemoved(recentlyRemoved.size());
        if (drained > 0) {
            StormAnimationPlayerSweepMetrics.recordRecentlyRemovedDrained(drained);
            LOGGER.debug(
                    "StormAnimationPlayerSweep: drained {} entries from IsoPlayer.RecentlyRemoved,"
                            + " {} left",
                    drained,
                    recentlyRemoved.size());
        }
    }

    private static IsoCell currentCell() {
        IsoWorld world = IsoWorld.instance;
        return world == null ? null : world.getCell();
    }

    private static boolean isAlive(IsoGameCharacter chr) {
        return inWorld(currentCell(), chr) || (!GameServer.server && isClientPlayer(chr));
    }

    /** Local players, and remote players the server still lists for this client. */
    static boolean isClientPlayer(IsoGameCharacter chr) {
        if (!(chr instanceof IsoPlayer player)) {
            return false;
        }
        for (IsoPlayer local : IsoPlayer.players) {
            if (local == player) {
                return true;
            }
        }
        return GameClient.IDToPlayerMap.get(player.getOnlineID()) == player;
    }

    /**
     * Warmed animals are parked out of their square but are deliberately kept in {@code
     * objectList}; the extra {@link StormCellWarmer#isWarmedAnimal} check makes the sweep
     * independent of that invariant so restore never has to re-allocate a player.
     */
    private static boolean inWorld(IsoCell cell, IsoGameCharacter chr) {
        return cell.getObjectList().contains(chr)
                || cell.getAddList().contains(chr)
                || StormCellWarmer.isWarmedAnimal(chr);
    }

    /**
     * Resolved on the first sweep rather than in a static initializer so that registering this
     * handler at launch does not pull {@code AnimationPlayer} and {@code IsoPlayer} — and their
     * static initializers — into the JVM before the game has started.
     */
    private static void resolve() throws ReflectiveOperationException {
        if (resolved) {
            return;
        }
        playerPoolField = AnimationPlayer.class.getDeclaredField("s_pool");
        playerPoolField.setAccessible(true);
        layerPoolField = AnimLayer.class.getDeclaredField("s_pool");
        layerPoolField.setAccessible(true);
        subLayersField = AdvancedAnimator.class.getDeclaredField("subLayers");
        subLayersField.setAccessible(true);
        poolStacksField = Pool.PoolReference.class.getDeclaredField("poolStacks");
        poolStacksField.setAccessible(true);
        animPlayerField = IsoGameCharacter.class.getDeclaredField("animPlayer");
        animPlayerField.setAccessible(true);
        counterStacksField = PoolCounter.class.getDeclaredField("poolStacks");
        counterStacksField.setAccessible(true);
        lockField = Pool.PoolStacks.class.getDeclaredField("lock");
        lockField.setAccessible(true);
        recentlyRemovedField = IsoPlayer.class.getDeclaredField("RecentlyRemoved");
        recentlyRemovedField.setAccessible(true);
        resolved = true;
    }

    private static boolean intervalElapsed() {
        if (!everSwept) {
            return true;
        }
        long elapsedMs = (System.nanoTime() - lastSweepNanos) / 1_000_000L;
        return elapsedMs >= StormAnimationPlayerSweepConfig.intervalMs();
    }
}
