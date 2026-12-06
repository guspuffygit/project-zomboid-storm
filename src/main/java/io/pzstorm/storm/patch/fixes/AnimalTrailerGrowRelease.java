package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import java.util.ArrayList;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.packets.INetworkPacket;
import zombie.network.packets.character.AnimalCommandPacket;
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
 *
 * <p>Clients drop the parent from their {@code AnimalInstanceManager} on the sync delete but keep
 * it in the trailer's animal list, because that delete never touches a vehicle. Before the delete,
 * each relevant client gets an {@code AnimalCommandPacket} {@code RemoveAndGrabAnimalFromTrailer}
 * with no item, which takes the parent out of its trailer list and its manager and spawns nothing.
 */
public final class AnimalTrailerGrowRelease {

    private AnimalTrailerGrowRelease() {}

    /** Exit advice of {@code AnimalData.grow(String)}. Main thread. */
    public static void releaseReplacedParent(Object parentRef) {
        if (!GameServer.server || parentRef == null || !AnimalFixOptions.mapCleanup()) {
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
            sendTrailerRemove(vehicle, parent);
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

    private static void sendTrailerRemove(BaseVehicle vehicle, IsoAnimal parent) {
        if (GameServer.udpEngine == null) {
            return;
        }
        for (UdpConnection connection : GameServer.udpEngine.connections) {
            if (connection == null
                    || !connection.isFullyConnected()
                    || !connection.isRelevantTo(vehicle.getX(), vehicle.getY())) {
                continue;
            }
            IsoPlayer player = firstPlayer(connection);
            if (player != null) {
                INetworkPacket.send(
                        connection,
                        PacketTypes.PacketType.AnimalCommand,
                        trailerRemoveData(parent, player, vehicle));
            }
        }
    }

    /** The client resolves the player in its own player map, so it must be one of its players. */
    private static IsoPlayer firstPlayer(UdpConnection connection) {
        for (int i = 0; i < 4; i++) {
            IsoPlayer player = connection.getPlayerAt(i);
            if (player != null) {
                return player;
            }
        }
        return null;
    }

    static Object[] trailerRemoveData(IsoAnimal parent, IsoPlayer player, BaseVehicle vehicle) {
        return new Object[] {
            AnimalCommandPacket.Type.RemoveAndGrabAnimalFromTrailer, parent, player, vehicle, null
        };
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
