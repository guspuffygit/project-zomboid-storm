package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import fmod.fmod.FMODSoundEmitter;
import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnTickEvenPausedEvent;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import zombie.BaseSoundManager;
import zombie.GameWindow;
import zombie.SoundManager;
import zombie.audio.BaseSoundEmitter;
import zombie.characters.animals.IsoAnimal;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;

/**
 * Stops {@code SoundManager} from keeping every animal the client has ever built.
 *
 * <p>Each client {@code IsoAnimal} builds a {@code CharacterSoundEmitter}, whose three {@code
 * FMODSoundEmitter}s register in {@code SoundManager.emitters} from their constructors and point
 * back at the animal through {@code parent}. Vanilla unregisters character emitters only for
 * players and recycled zombies, so every animal stays reachable for the whole session, about 120 KB
 * each. A pen that unloads and reloads leaks a full generation of animals per cycle.
 *
 * <p>{@code SoundManager.stop()} is the only reader of that set. It stops every registered emitter
 * when the player leaves the game, and nothing ticks or plays through the set. So this sweep
 * unregisters the emitters of every animal that is not in the cell and parks them in a weak map,
 * which lets the garbage collector take an animal the game has dropped. An animal that comes back
 * into the cell, from a hutch, an arm or a trailer, gets its emitters registered again on the next
 * sweep.
 *
 * <p>The sweep runs on the game thread every {@link #PERIOD_NANOS}. Any failure logs once and turns
 * the sweep off for the session, which leaves vanilla's behaviour.
 */
public final class AnimalEmitterSweep {

    static final long PERIOD_NANOS = 5_000_000_000L;

    private static final WeakHashMap<BaseSoundEmitter, Boolean> PARKED = new WeakHashMap<>();
    private static final ArrayList<BaseSoundEmitter> LEAVING = new ArrayList<>();

    private static Field emittersField;
    private static long lastSweepNanos;
    private static boolean everSwept;
    private static volatile boolean disabled;

    static volatile long released;
    static volatile long restored;
    static volatile int parked;

    private AnimalEmitterSweep() {}

    @SubscribeEvent
    public static void onFrame(OnTickEvenPausedEvent event) {
        if (disabled || Thread.currentThread() != GameWindow.gameThread) {
            return;
        }
        long now = System.nanoTime();
        if (everSwept && now - lastSweepNanos < PERIOD_NANOS) {
            return;
        }
        everSwept = true;
        lastSweepNanos = now;
        try {
            if (!(SoundManager.instance instanceof SoundManager manager)) {
                return;
            }
            sweep(manager, AnimalEmitterSweep::inCell);
        } catch (Throwable t) {
            disabled = true;
            LOGGER.error(
                    "Storm: animal emitter sweep failed and is off for this session; client"
                            + " animals stay registered with SoundManager as in vanilla",
                    t);
        }
    }

    /**
     * Restores the parked emitters of animals back in the cell, then parks the registered emitters
     * of animals that are not.
     */
    static void sweep(SoundManager manager, Predicate<IsoAnimal> inCell)
            throws ReflectiveOperationException {
        for (Iterator<BaseSoundEmitter> it = PARKED.keySet().iterator(); it.hasNext(); ) {
            BaseSoundEmitter emitter = it.next();
            IsoAnimal animal = owner(emitter);
            if (animal == null || inCell.test(animal)) {
                manager.registerEmitter(emitter);
                it.remove();
                restored++;
            }
        }

        Object[] snapshot;
        try {
            snapshot = registered(manager).toArray();
        } catch (RuntimeException raced) {
            // the world streamer thread registers emitters for animals in the hutches it loads
            parked = PARKED.size();
            return;
        }
        for (Object entry : snapshot) {
            BaseSoundEmitter emitter = (BaseSoundEmitter) entry;
            IsoAnimal animal = owner(emitter);
            if (animal != null && !inCell.test(animal)) {
                LEAVING.add(emitter);
            }
        }
        for (int i = 0; i < LEAVING.size(); i++) {
            BaseSoundEmitter emitter = LEAVING.get(i);
            manager.unregisterEmitter(emitter);
            PARKED.put(emitter, Boolean.TRUE);
            released++;
        }
        LEAVING.clear();
        parked = PARKED.size();
    }

    static IsoAnimal owner(BaseSoundEmitter emitter) {
        return emitter instanceof FMODSoundEmitter fmod && fmod.parent instanceof IsoAnimal animal
                ? animal
                : null;
    }

    @SuppressWarnings("unchecked")
    static Set<BaseSoundEmitter> registered(BaseSoundManager manager)
            throws ReflectiveOperationException {
        Field field = emittersField;
        if (field == null) {
            field = SoundManager.class.getDeclaredField("emitters");
            field.setAccessible(true);
            emittersField = field;
        }
        return (Set<BaseSoundEmitter>) field.get(manager);
    }

    private static boolean inCell(IsoAnimal animal) {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.getCell();
        return cell != null
                && (cell.getObjectList().contains(animal) || cell.getAddList().contains(animal));
    }

    static boolean isParked(BaseSoundEmitter emitter) {
        return PARKED.containsKey(emitter);
    }

    static int parkedCount() {
        return PARKED.size();
    }

    static void resetForTest() {
        PARKED.clear();
        LEAVING.clear();
        released = 0L;
        restored = 0L;
        parked = 0;
        disabled = false;
        everSwept = false;
    }

    public static String stats() {
        return "released="
                + released
                + " restored="
                + restored
                + " parked="
                + parked
                + " disabled="
                + disabled;
    }
}
