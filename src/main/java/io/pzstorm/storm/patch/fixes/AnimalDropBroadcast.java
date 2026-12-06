package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.network.GameServer;

/** Decision behind {@link AnimalDropBroadcastPatch}. */
public final class AnimalDropBroadcast {

    private static volatile boolean loggedFailure;

    private AnimalDropBroadcast() {}

    /** Returns {@code true} when a put-down of {@code item} must send {@code DropAnimal}. */
    public static boolean shouldForce(Object item) {
        if (!GameServer.server
                || !(item instanceof AnimalInventoryItem)
                || !AnimalFixOptions.heldFixes()) {
            return false;
        }
        try {
            IsoObjectIdPoolMetrics.recordAnimalDropBroadcast();
        } catch (Throwable t) {
            if (!loggedFailure) {
                loggedFailure = true;
                LOGGER.error("AnimalDropBroadcast: metric update failed", t);
            }
        }
        return true;
    }
}
