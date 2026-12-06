package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import java.lang.reflect.Method;
import zombie.GameTime;
import zombie.characters.animals.IsoAnimal;
import zombie.core.random.Rand;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoHutch;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;
import zombie.popman.animal.AnimalSynchronizationManager;

/**
 * Handles the hens sitting in a coop's nest boxes when the coop leaves the world, the way vanilla
 * handles the hens in {@code animalInside}.
 *
 * <p>{@code IsoHutch.removeFromWorld} calls {@code removeFromUpdateLists} only for {@code
 * animalInside}. Nest hens keep their {@code AnimalInstanceManager} entry, and clients keep their
 * copy. {@code NestBox.load} builds a new {@code IsoAnimal} on every chunk load, so each unload
 * with a nesting hen leaves a stale entry on the server until restart. {@link #releaseOnRemove}
 * frees those entries.
 *
 * <p>{@code IsoHutch.removeHutchObject} (destroy, fire) runs {@code releaseAllAnimals}, which sets
 * only {@code animalInside} loose, so nest hens vanish with the coop. {@link #releaseOnDestroy}
 * empties each nest slot first and releases the hen at the coop's door, the same way.
 */
public final class HutchNestBoxRelease {

    private static Method releaseAnimal;

    private static long lastLogMs;

    private HutchNestBoxRelease() {}

    /** Enter advice of {@code IsoHutch.releaseAllAnimals()}. Main thread. */
    public static void releaseOnDestroy(Object hutchRef) {
        if (!GameServer.server || !AnimalFixOptions.coopFixes()) {
            return;
        }
        try {
            IsoHutch hutch = (IsoHutch) hutchRef;
            if (hutch.isSlave()) {
                return;
            }
            IsoGridSquare door =
                    IsoWorld.instance.currentCell.getGridSquare(
                            hutch.savedX + hutch.getEnterSpotX(),
                            hutch.savedY + hutch.getEnterSpotY(),
                            hutch.savedZ);
            if (door == null) {
                return;
            }
            int released = 0;
            for (int i = 0; i < hutch.getMaxNestBox() + 1; i++) {
                IsoHutch.NestBox box = hutch.getNestBox(i);
                IsoAnimal hen = box != null ? box.animal : null;
                if (hen == null || hen.isDead()) {
                    continue;
                }
                box.animal = null;
                hen.nestBox = -1;
                hen.getData().eggTime = nextEggTime();
                releaseMethod().invoke(hutch, door, hen);
                released++;
            }
            if (released > 0) {
                IsoObjectIdPoolMetrics.recordAnimalNestReleasedOnDestroy(released);
            }
        } catch (Throwable t) {
            logThrottled("HutchNestBoxRelease: releasing nest hens of a removed coop failed", t);
        }
    }

    /**
     * Enter advice of {@code IsoHutch.removeFromWorld()}. Main thread. Leaves the nest slots alone,
     * because a chunk unload saves the coop after this runs.
     */
    public static void releaseOnRemove(Object hutchRef) {
        if (!GameServer.server || !AnimalFixOptions.coopFixes()) {
            return;
        }
        try {
            IsoHutch hutch = (IsoHutch) hutchRef;
            if (hutch.isSlave()) {
                return;
            }
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            int released = 0;
            for (int i = 0; i < hutch.getMaxNestBox() + 1; i++) {
                IsoHutch.NestBox box = hutch.getNestBox(i);
                IsoAnimal hen = box != null ? box.animal : null;
                if (hen == null) {
                    continue;
                }
                short id = hen.getOnlineID();
                if (manager.get(id) != hen) {
                    continue;
                }
                manager.remove(hen);
                if (!hen.isDead()) {
                    AnimalSynchronizationManager.getInstance().delete(id);
                }
                released++;
            }
            if (released > 0) {
                IsoObjectIdPoolMetrics.recordAnimalNestUnloadReleased(released);
            }
        } catch (Throwable t) {
            logThrottled("HutchNestBoxRelease: releasing nest hens' onlineIDs failed", t);
        }
    }

    /** {@code IsoHutch.removeAnimalFromNestBox}'s egg time for a hen leaving her nest. */
    private static int nextEggTime() {
        long nowSeconds = GameTime.instance.getCalender().getTimeInMillis() / 1000L;
        return (int) nowSeconds + Rand.Next(0, 86400);
    }

    private static Method releaseMethod() throws NoSuchMethodException {
        Method method = releaseAnimal;
        if (method == null) {
            method =
                    IsoHutch.class.getDeclaredMethod(
                            "releaseAnimal", IsoGridSquare.class, IsoAnimal.class);
            method.setAccessible(true);
            releaseAnimal = method;
        }
        return method;
    }

    private static void logThrottled(String message, Throwable t) {
        long now = System.currentTimeMillis();
        if (now - lastLogMs < 60_000L) {
            return;
        }
        lastLogMs = now;
        LOGGER.error(message, t);
    }
}
