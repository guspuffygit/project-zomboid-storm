package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import java.util.ArrayList;
import zombie.characters.animals.IsoAnimal;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;
import zombie.popman.animal.AnimalSynchronizationManager;
import zombie.vehicles.BaseVehicle;

/**
 * Unregisters an animal that grew up in a trailer.
 *
 * <p>{@code AnimalData.grow}'s vehicle branch swaps the grown animal into the trailer with {@code
 * BaseVehicle.replaceGrownAnimalInTrailer} and then deletes the grown animal instead of the parent.
 * The parent leaves the trailer but keeps its {@code AnimalInstanceManager} entry, so the server
 * holds a stale copy under the grown animal's {@code animalID} until restart and clients keep it
 * too. {@link IsoAnimalMapInvariant} registers the grown animal again on its first tick in the
 * trailer.
 */
public final class AnimalTrailerGrowRelease {

    private AnimalTrailerGrowRelease() {}

    /** Exit advice of {@code AnimalData.grow(String)}. Main thread. */
    public static void releaseReplacedParent(Object parentRef) {
        if (!GameServer.server || parentRef == null) {
            return;
        }
        try {
            IsoAnimal parent = (IsoAnimal) parentRef;
            BaseVehicle vehicle = parent.getVehicle();
            if (vehicle == null
                    || !wasReplaced(vehicle.getAnimals(), parent, parent.getAnimalID())) {
                return;
            }
            IsoAnimalMapInvariant.retire(parent);
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            short id = parent.getOnlineID();
            if (manager.get(id) != parent) {
                return;
            }
            manager.remove(parent);
            if (!parent.isDead()) {
                AnimalSynchronizationManager.getInstance().delete(id);
            }
            IsoObjectIdPoolMetrics.recordAnimalTrailerGrowReleased();
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "trailer-grow",
                    "AnimalTrailerGrowRelease: releasing a grown trailer animal's parent failed",
                    t);
        }
    }

    /** The parent left the trailer and another animal with its {@code animalID} took its place. */
    static boolean wasReplaced(ArrayList<IsoAnimal> trailer, Object parent, int animalId) {
        if (trailer.contains(parent)) {
            return false;
        }
        for (int i = 0; i < trailer.size(); i++) {
            IsoAnimal other = trailer.get(i);
            if (other != null && other != parent && other.getAnimalID() == animalId) {
                return true;
            }
        }
        return false;
    }
}
