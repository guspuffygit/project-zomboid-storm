package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.*;

import io.pzstorm.storm.UnitTest;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.SurvivorDesc;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.component.StateMachineComponent;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.advancedanimation.AnimState;
import zombie.core.skinnedmodel.advancedanimation.AnimationSet;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.population.OutfitManager;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.sprite.IsoSprite;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.util.Pool;

/**
 * Covers the reclaim predicate, the absence clock, and the sweep itself against the game's real
 * {@code AnimationPlayer} and {@code AnimLayer} pools. Only the cell lookup is replaced.
 */
class StormAnimationPlayerSweepTest implements UnitTest {

    private static final long GRACE = 60_000L;

    private static final long NOW = 1_000_000L;

    @Test
    void inWorldCharactersAreNeverReclaimed() {
        assertFalse(
                StormAnimationPlayerSweep.isReclaimable(true, GRACE * 10, GRACE),
                "a character in the cell keeps its animation player no matter how long it has"
                        + " been absent before");
    }

    @Test
    void reclaimsOnlyAfterTheGracePeriod() {
        assertFalse(
                StormAnimationPlayerSweep.isReclaimable(false, GRACE - 1, GRACE),
                "one millisecond short of the grace period must not fire");
        assertTrue(
                StormAnimationPlayerSweep.isReclaimable(false, GRACE, GRACE),
                "exactly at the grace period fires");
        assertTrue(StormAnimationPlayerSweep.isReclaimable(false, GRACE * 10, GRACE));
    }

    @Test
    void vanillaRemovalStampIsPreferredOverTheObservedClock() {
        assertEquals(
                GRACE * 2,
                StormAnimationPlayerSweep.resolveAgeMs(NOW - GRACE * 2, NOW, NOW),
                "a stamped character ages from the stamp, not from the sweep that first saw it");
    }

    /**
     * Dead animals and zombies observed in production sit out of the world with {@code
     * removedFromWorldMs == 0} because no removal path ever ran. They must still age, from the
     * first sweep that saw them.
     */
    @Test
    void unstampedCharactersAgeFromTheFirstSweepThatSawThem() {
        assertEquals(
                0,
                StormAnimationPlayerSweep.resolveAgeMs(0L, NOW, NOW),
                "the sweep that first sees a character gives it no age at all");
        assertEquals(GRACE, StormAnimationPlayerSweep.resolveAgeMs(0L, NOW - GRACE, NOW));
        assertFalse(StormAnimationPlayerSweep.isReclaimable(false, 0L, GRACE));
        assertTrue(
                StormAnimationPlayerSweep.isReclaimable(
                        false,
                        StormAnimationPlayerSweep.resolveAgeMs(0L, NOW - GRACE, NOW),
                        GRACE));
    }

    /**
     * Vanilla's deferred-removal windows are 5s, so an animal virtualized and re-realized inside
     * one is back in the world long before the default grace period expires.
     */
    @Test
    void vanillaDeferredRemovalWindowIsWellInsideTheGracePeriod() {
        long vanillaWindowMs = 5_000L;
        assertFalse(
                StormAnimationPlayerSweep.isReclaimable(
                        false,
                        StormAnimationPlayerSweep.resolveAgeMs(NOW - vanillaWindowMs, NOW, NOW),
                        GRACE));
    }

    @Test
    void clockGoingBackwardsDoesNotReclaim() {
        assertEquals(
                0,
                StormAnimationPlayerSweep.resolveAgeMs(NOW + GRACE, NOW, NOW),
                "a removal stamped in the future must not be treated as long expired");
        assertEquals(0, StormAnimationPlayerSweep.resolveAgeMs(-1L, NOW + GRACE, NOW));
    }

    private final Set<IsoGameCharacter> alive = Collections.newSetFromMap(new IdentityHashMap<>());

    private boolean savedServerFlag;

    private OutfitManager savedOutfitManager;

    private Model model;

    @BeforeEach
    void simulateClient() throws Exception {
        savedServerFlag = GameServer.server;
        savedOutfitManager = OutfitManager.instance;
        GameServer.server = false;
        model = VehiclePartAnimSettleTest.fakeModel();
        StormAnimationPlayerSweep.forgetCharacters();
        emptyPools();
    }

    @AfterEach
    void restore() throws Exception {
        GameServer.server = savedServerFlag;
        OutfitManager.instance = savedOutfitManager;
        Field toRemove = ModelManager.class.getDeclaredField("toRemove");
        toRemove.setAccessible(true);
        ((List<?>) toRemove.get(ModelManager.instance)).clear();
        GameClient.IDToPlayerMap.clear();
        IsoPlayer.players[0] = null;
        StormAnimationPlayerSweep.forgetCharacters();
        emptyPools();
    }

    @Test
    void vanillaPoolsKeepACharacterNothingElseHolds() throws Exception {
        WeakReference<IsoAnimal> ref = new WeakReference<>(character(IsoAnimal.class));
        assertFalse(collected(ref));
    }

    @Test
    void theRootLayerAloneKeepsACharacter() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        animal.releaseAnimationPlayer();
        assertTrue(heldByPools(animal));

        WeakReference<IsoAnimal> ref = new WeakReference<>(animal);
        animal = null;
        assertFalse(collected(ref));
    }

    @Test
    void aCharacterThatLeftTheWorldCanBeCollected() throws Exception {
        WeakReference<IsoAnimal> ref = new WeakReference<>(character(IsoAnimal.class));

        sweep(NOW);
        sweep(NOW + GRACE);

        assertTrue(collected(ref), "neither the pools nor the sweep hold the animal");
    }

    @Test
    void aCharacterInTheWorldIsUntouched() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        AdvancedAnimator animator = animal.getAdvancedAnimator();
        Object player = animPlayerField().get(animal);
        alive.add(animal);

        sweep(NOW);
        sweep(NOW + GRACE * 10);

        assertSame(player, animPlayerField().get(animal));
        assertEquals(1, animator.getSubLayerCount());
        assertEquals("walk", animator.getCurrentStateName());
        assertTrue(layersInUse().contains(animator.getRootLayer()));
        assertTrue(layersInUse().contains(animator.getSubLayerAt(0)));
    }

    @Test
    void onlyTheRootLayerStaysWithTheCharacter() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        AdvancedAnimator animator = animal.getAdvancedAnimator();
        AnimLayer root = animator.getRootLayer();
        AnimLayer sub = animator.getSubLayerAt(0);

        leaveAndReclaim();

        assertFalse(heldByPools(animal));
        assertFalse(animal.hasAnimationPlayer());
        assertSame(root, animator.getRootLayer());
        assertSame(animal, root.getVariableSource());
        assertFalse(root.isFree(), "the pool must never hand the root layer to someone else");
        assertEquals("walk", animator.getCurrentStateName());
        assertEquals(0, animator.getSubLayerCount());
        assertTrue(sub.isFree());
    }

    @Test
    void aCharacterCanComeBackAndLeaveAgain() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        AdvancedAnimator animator = animal.getAdvancedAnimator();
        leaveAndReclaim();

        alive.add(animal);
        giveAnimationPlayer(animal);
        animator.setState("idle", List.of("walk"));
        sweep(NOW);
        assertEquals("idle", animator.getCurrentStateName());
        assertEquals(1, animator.getSubLayerCount());
        assertTrue(heldByPools(animal));

        alive.clear();
        leaveAndReclaim();
        assertFalse(heldByPools(animal));
    }

    @Test
    void anAbsenceShorterThanTheGraceStartsOver() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        sweep(NOW);
        alive.add(animal);
        sweep(NOW + GRACE / 2);
        alive.clear();
        sweep(NOW + GRACE);

        assertTrue(animal.hasAnimationPlayer());
        assertTrue(layersInUse().contains(animal.getAdvancedAnimator().getRootLayer()));
    }

    @Test
    void onlyTheServerTrustsTheRemovalStamp() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        animal.removedFromWorldMs = NOW - GRACE * 2;

        sweep(NOW);
        assertTrue(heldByPools(animal));

        StormAnimationPlayerSweep.startScan(true, NOW, GRACE);
        work(Long.MAX_VALUE);
        assertFalse(heldByPools(animal));
    }

    @Test
    void theClientSpreadsTheWorkOverFrames() throws Exception {
        List<IsoAnimal> animals = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            animals.add(character(IsoAnimal.class));
        }
        sweep(NOW);
        StormAnimationPlayerSweep.startScan(false, NOW + GRACE, GRACE);

        int frames = 0;
        while (StormAnimationPlayerSweep.pendingCount() != 1) {
            work(0L);
            frames++;
        }
        assertTrue(frames > 30, "a spent budget allows one reclaim per frame");
        assertEquals(1, stillHeld(animals));

        alive.addAll(animals);
        work(0L);
        assertEquals(1, stillHeld(animals), "a character that came back in between is kept");
        assertEquals(0, StormAnimationPlayerSweep.pendingCount());
    }

    @Test
    void theMainMenuForgetsEveryCharacter() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        sweep(NOW);

        StormAnimationPlayerSweep.onMainMenuEnter(null);

        sweep(NOW + GRACE);
        assertTrue(heldByPools(animal), "the grace starts over");
        sweep(NOW + GRACE * 2);
        assertFalse(heldByPools(animal));
    }

    @Test
    void aCharacterWithAModelWaitsForTheModelManager() throws Exception {
        IsoAnimal animal = character(IsoAnimal.class);
        Field added = IsoGameCharacter.class.getDeclaredField("isAddedToModelManager");
        added.setAccessible(true);
        added.setBoolean(animal, true);
        OutfitManager.instance = new OutfitManager();
        IsoSprite sprite = allocate(IsoSprite.class);
        animal.legsSprite = sprite;
        sprite.modelSlot = allocate(ModelManager.ModelSlot.class);

        sweep(NOW);
        sweep(NOW + GRACE);
        assertTrue(sprite.modelSlot.remove, "the model manager was asked to drop the model");
        assertTrue(animal.hasAnimationPlayer(), "the render thread may still use the model");

        sprite.modelSlot = null;
        sweep(NOW + GRACE);
        assertFalse(heldByPools(animal));
    }

    @Test
    void theWorldForgetsTheDescriptorOfACharacterThatLeft() throws Exception {
        IsoAnimal gone = character(IsoAnimal.class);
        IsoAnimal present = character(IsoAnimal.class);
        alive.add(present);
        SurvivorDesc goneDesc = describe(gone);
        SurvivorDesc presentDesc = describe(present);
        Map<Integer, SurvivorDesc> descriptors = IsoWorld.instance.survivorDescriptors;

        leaveAndReclaim();

        assertFalse(descriptors.containsValue(goneDesc));
        assertTrue(descriptors.containsValue(presentDesc));
        descriptors.values().remove(presentDesc);
    }

    private static SurvivorDesc describe(IsoGameCharacter chr) {
        SurvivorDesc desc = new SurvivorDesc();
        desc.setInstance(chr);
        chr.setDescriptor(desc);
        return desc;
    }

    @Test
    void localAndConnectedPlayersAreClientPlayers() throws Exception {
        IsoPlayer player = allocate(IsoPlayer.class);
        player.onlineId = 7;
        assertFalse(StormAnimationPlayerSweep.isClientPlayer(player));

        GameClient.IDToPlayerMap.put((short) 7, player);
        assertTrue(StormAnimationPlayerSweep.isClientPlayer(player));

        GameClient.IDToPlayerMap.put((short) 7, allocate(IsoPlayer.class));
        assertFalse(StormAnimationPlayerSweep.isClientPlayer(player), "the id was reused");

        IsoPlayer.players[0] = player;
        assertTrue(StormAnimationPlayerSweep.isClientPlayer(player));
    }

    private boolean isAlive(IsoGameCharacter chr) {
        return alive.contains(chr);
    }

    private void sweep(long nowMs) throws Exception {
        StormAnimationPlayerSweep.startScan(false, nowMs, GRACE);
        work(Long.MAX_VALUE);
    }

    private void work(long budgetNanos) throws Exception {
        StormAnimationPlayerSweep.work(this::isAlive, budgetNanos);
    }

    private void leaveAndReclaim() throws Exception {
        sweep(NOW);
        sweep(NOW + GRACE);
    }

    private static int stillHeld(List<IsoAnimal> animals) throws Exception {
        int held = 0;
        for (IsoAnimal animal : animals) {
            held += heldByPools(animal) ? 1 : 0;
        }
        return held;
    }

    /** A character with the animator vanilla builds, in state "walk" with one sublayer. */
    private <T extends IsoGameCharacter> T character(Class<T> type) throws Exception {
        T chr = allocate(type);
        Field components = IsoObject.class.getDeclaredField("ecsComponentMap");
        components.setAccessible(true);
        components.set(chr, new HashMap<>());
        chr.setECSComponent(new StateMachineComponent(chr));
        AdvancedAnimator animator = chr.getAdvancedAnimator();
        animator.init(chr, null);
        AnimationSet set = new AnimationSet();
        for (String name : List.of("idle", "walk")) {
            AnimState state = new AnimState();
            state.name = name;
            set.states.put(name, state);
        }
        animator.setAnimSet(set);
        animator.setState("walk", List.of("idle"));
        giveAnimationPlayer(chr);
        return chr;
    }

    private void giveAnimationPlayer(IsoGameCharacter chr) throws Exception {
        AnimationPlayer player = AnimationPlayer.alloc(model);
        player.setIsoGameCharacter(chr);
        animPlayerField().set(chr, player);
    }

    private static Field animPlayerField() throws Exception {
        Field field = IsoGameCharacter.class.getDeclaredField("animPlayer");
        field.setAccessible(true);
        return field;
    }

    private static boolean heldByPools(IsoGameCharacter chr) throws Exception {
        for (Object layer : layersInUse()) {
            if (((AnimLayer) layer).getVariableSource() == chr) {
                return true;
            }
        }
        for (Object player : inUse(AnimationPlayer.class)) {
            if (((AnimationPlayer) player).getIsoGameCharacter() == chr) {
                return true;
            }
        }
        return false;
    }

    private static List<Object> layersInUse() throws Exception {
        return inUse(AnimLayer.class);
    }

    private static List<Object> inUse(Class<?> type) throws Exception {
        return new ArrayList<>(stacks(type).getInUse());
    }

    private static void emptyPools() throws Exception {
        stacks(AnimLayer.class).getInUse().clear();
        stacks(AnimationPlayer.class).getInUse().clear();
    }

    private static Pool.PoolStacks stacks(Class<?> type) throws Exception {
        Field pool = type.getDeclaredField("s_pool");
        pool.setAccessible(true);
        return ((Pool<?>) pool.get(null)).getPoolStacks().get();
    }

    private static boolean collected(WeakReference<?> ref) throws InterruptedException {
        for (int i = 0; i < 50 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
        return ref.get() == null;
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (T) ((Unsafe) field.get(null)).allocateInstance(type);
    }
}
