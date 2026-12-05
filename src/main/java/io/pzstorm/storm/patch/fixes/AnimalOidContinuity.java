package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;
import zombie.popman.animal.AnimalSynchronizationManager;

/**
 * Keeps an item-held animal's onlineID the same across a relog, a restart and a chunk reload, so
 * the client's copy and the server's copy agree.
 *
 * <p>Vanilla saves the onlineID with every animal item. On load the client restores it, but the
 * server's {@code IsoAnimal.init} allocates a fresh one and ignores the saved value. From then on
 * the server sends the held animal's updates under the new id, the client builds a second copy for
 * it, and actions that send the held animal resolve to the wrong animal on the server.
 *
 * <ul>
 *   <li>{@link #recordSaved} runs at the end of {@code AnimalInventoryItem.load} and remembers the
 *       saved id for that animal.
 *   <li>{@link #adoptSaved} runs on the animal's first tick from {@link
 *       IsoAnimalMapInvariant#ensureMapEntry}, before {@code AnimalSynchronizationManager} has sent
 *       the fresh id, and moves the animal back to the saved id.
 *   <li>{@link #releaseContainedAnimals} frees the ids of crated animals when their chunk unloads.
 *       Vanilla only does this on the client, so every crate reload leaked one map entry per animal
 *       and kept the saved id taken.
 * </ul>
 *
 * <p>Animal items parsed from client packets never tick, so their remembered ids are dropped with
 * the weak map and can never take a slot.
 */
public final class AnimalOidContinuity {

    /** {@code IsoAnimal.load} reads the trailing onlineID from this world version on. */
    public static final int OID_WORLD_VERSION = 247;

    public static final short NO_SAVED_ID = IsoAnimalMapInvariant.ID_INVALID;

    private static final int MAX_CONTAINER_DEPTH = 4;
    private static final long LOG_INTERVAL_MS = 10L * 60L * 1000L;

    private static final Map<Object, Short> SAVED =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ConcurrentHashMap<String, Long> LAST_LOG = new ConcurrentHashMap<>();

    /** What to do when an item-held animal's saved id differs from its current one. */
    public enum Adopt {
        /** The saved id is free; move to it. */
        RESTORE,
        /** A world animal holds the saved id; move it to a fresh id, then take the saved id. */
        EVICT,
        /** The saved id is held by an animal that must keep it; stay on the current id. */
        KEEP
    }

    /** What to do when another animal holds this animal's id. */
    public enum Collision {
        /** This is a stale copy of the occupant; leave it unregistered. */
        SUPERSEDED,
        /** This animal is held and the occupant is a world animal; move the occupant. */
        EVICT_OCCUPANT,
        /** Move this animal to a fresh id and tell clients to drop the old one. */
        MOVE_SELF
    }

    private AnimalOidContinuity() {}

    /**
     * Returns the onlineID that {@code IsoAnimal.load} just read, or {@link #NO_SAVED_ID}. The id
     * is the last field of the animal record and {@code AnimalInventoryItem.load} reads nothing
     * after it, so it sits right before the buffer position.
     */
    public static short readSavedId(ByteBuffer input, int worldVersion) {
        if (input == null || worldVersion < OID_WORLD_VERSION || input.position() < 2) {
            return NO_SAVED_ID;
        }
        return input.getShort(input.position() - 2);
    }

    public static boolean isUsableSavedId(short saved, short current) {
        return saved != current
                && saved != IsoAnimalMapInvariant.ID_UNASSIGNED
                && saved != IsoAnimalMapInvariant.ID_INVALID;
    }

    public static Adopt decideAdopt(boolean slotFree, boolean occupantEvictable) {
        if (slotFree) {
            return Adopt.RESTORE;
        }
        return occupantEvictable ? Adopt.EVICT : Adopt.KEEP;
    }

    public static Collision decideCollision(
            boolean sameAnimal, boolean selfInWorld, boolean selfHeld, boolean occupantBound) {
        if (sameAnimal && !selfInWorld) {
            return Collision.SUPERSEDED;
        }
        if (selfHeld && !occupantBound && !sameAnimal) {
            return Collision.EVICT_OCCUPANT;
        }
        return Collision.MOVE_SELF;
    }

    /**
     * Exit advice of {@code AnimalInventoryItem.load(ByteBuffer, int)}. May run off the main
     * thread.
     */
    public static void recordSaved(Object itemRef, ByteBuffer input, int worldVersion) {
        if (!GameServer.server) {
            return;
        }
        try {
            IsoAnimal animal = ((AnimalInventoryItem) itemRef).getAnimal();
            if (animal == null) {
                return;
            }
            short saved = readSavedId(input, worldVersion);
            if (isUsableSavedId(saved, animal.getOnlineID())) {
                SAVED.put(animal, saved);
            }
        } catch (Throwable t) {
            logThrottled("record", "AnimalOidContinuity: reading the saved onlineID failed", t);
        }
    }

    /**
     * Moves {@code self} back to its saved id on its first tick. Returns {@code true} when it
     * changed the map, so the caller skips its own check for this tick.
     */
    static boolean adoptSaved(IsoAnimal self, AnimalInstanceManager manager) {
        if (SAVED.isEmpty()) {
            return false;
        }
        Short boxed = SAVED.remove(self);
        if (boxed == null) {
            return false;
        }
        short saved = boxed;
        short current = self.getOnlineID();
        if (!isUsableSavedId(saved, current) || !isLiveHeld(self)) {
            return false;
        }
        IsoAnimal occupant = manager.get(saved);
        if (occupant == self) {
            return false;
        }
        if (occupant != null && AnimalHeldInventory.dropIfOrphaned(occupant, manager)) {
            occupant = manager.get(saved);
        }
        boolean evictable =
                occupant != null
                        && occupant.getAnimalID() != self.getAnimalID()
                        && !isBound(occupant);
        switch (decideAdopt(occupant == null, evictable)) {
            case RESTORE:
                manager.add(self, saved);
                IsoObjectIdPoolMetrics.recordAnimalOidRestored();
                return true;
            case EVICT:
                if (!evict(occupant, saved, manager)) {
                    return false;
                }
                manager.add(self, saved);
                IsoObjectIdPoolMetrics.recordAnimalOidEvicted();
                logThrottled(
                        "evict",
                        "AnimalOidContinuity: held animalId="
                                + self.getAnimalID()
                                + " took back onlineID "
                                + saved
                                + " from world animalId="
                                + occupant.getAnimalID()
                                + ", now "
                                + occupant.getOnlineID(),
                        null);
                return true;
            case KEEP:
            default:
                IsoObjectIdPoolMetrics.recordAnimalOidKeptNew();
                logThrottled(
                        "keep",
                        "AnimalOidContinuity: held animalId="
                                + self.getAnimalID()
                                + " keeps onlineID "
                                + current
                                + "; saved "
                                + saved
                                + " belongs to animalId="
                                + occupant.getAnimalID(),
                        null);
                return false;
        }
    }

    /**
     * Resolves a valid id held by another animal. Returns {@code true} when it handled the case;
     * {@code false} sends the caller to its allocate-fresh path.
     */
    static boolean resolveCollision(
            IsoAnimal self, IsoAnimal occupant, AnimalInstanceManager manager) {
        short id = self.getOnlineID();
        if (AnimalHeldInventory.dropIfOrphaned(occupant, manager)) {
            manager.add(self, id);
            return true;
        }
        Collision action =
                decideCollision(
                        occupant.getAnimalID() == self.getAnimalID(),
                        self.isExistInTheWorld(),
                        isLiveHeld(self),
                        isBound(occupant));
        switch (action) {
            case SUPERSEDED:
                IsoObjectIdPoolMetrics.recordAnimalSuperseded();
                return true;
            case EVICT_OCCUPANT:
                if (evict(occupant, id, manager)) {
                    manager.add(self, id);
                    IsoObjectIdPoolMetrics.recordAnimalOidEvicted();
                    return true;
                }
                return false;
            case MOVE_SELF:
            default:
                return false;
        }
    }

    /**
     * Clients may hold this animal's copy under {@code oldId}; make them drop and re-request it.
     */
    static void notifyIdMoved(short oldId) {
        AnimalSynchronizationManager.getInstance().delete(oldId);
        IsoObjectIdPoolMetrics.recordAnimalCollisionMoved();
    }

    private static boolean evict(IsoAnimal occupant, short id, AnimalInstanceManager manager) {
        short fresh = manager.allocateID();
        if (fresh == IsoAnimalMapInvariant.ID_INVALID) {
            return false;
        }
        manager.add(occupant, fresh);
        AnimalSynchronizationManager.getInstance().delete(id);
        return true;
    }

    /** True while {@code animal} is the animal of an item that sits in its container. */
    static boolean isLiveHeld(IsoAnimal animal) {
        ItemContainer container = animal.getContainer();
        if (container == null) {
            return false;
        }
        ArrayList<InventoryItem> items = container.getItems();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) instanceof AnimalInventoryItem item && item.getAnimal() == animal) {
                return true;
            }
        }
        return false;
    }

    /**
     * True for animals whose id clients learn from somewhere other than the animal sync, or that a
     * player holds. Moving them would split the client again.
     */
    static boolean isBound(IsoAnimal animal) {
        return animal.getItemID() != 0
                || animal.getContainer() != null
                || animal.getVehicle() != null
                || animal.getHutch() != null;
    }

    /** Enter advice of {@code IsoChunk.removeFromWorld()}. Main thread. */
    public static void releaseContainedAnimals(Object chunkRef) {
        if (!GameServer.server) {
            return;
        }
        try {
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            if (manager == null) {
                return;
            }
            IsoChunk chunk = (IsoChunk) chunkRef;
            int released = 0;
            for (int z = chunk.getMinLevel(); z <= chunk.getMaxLevel(); z++) {
                for (int x = 0; x < 8; x++) {
                    for (int y = 0; y < 8; y++) {
                        IsoGridSquare square = chunk.getGridSquare(x, y, z);
                        if (square != null) {
                            released += releaseSquare(square, manager);
                        }
                    }
                }
            }
            if (released > 0) {
                IsoObjectIdPoolMetrics.recordAnimalUnloadReleased(released);
            }
        } catch (Throwable t) {
            logThrottled("release", "AnimalOidContinuity: releasing crated animals failed", t);
        }
    }

    private static int releaseSquare(IsoGridSquare square, AnimalInstanceManager manager) {
        List<IsoObject> objects = square.getObjects();
        int released = 0;
        for (int i = 0; i < objects.size(); i++) {
            IsoObject object = objects.get(i);
            if (object == null) {
                continue;
            }
            for (int c = 0; c < object.getContainerCount(); c++) {
                released += releaseItems(object.getContainerByIndex(c), manager, 0);
            }
        }
        return released;
    }

    static int releaseItems(ItemContainer container, AnimalInstanceManager manager, int depth) {
        if (container == null || depth > MAX_CONTAINER_DEPTH) {
            return 0;
        }
        ArrayList<InventoryItem> items = container.getItems();
        int released = 0;
        for (int i = 0; i < items.size(); i++) {
            InventoryItem item = items.get(i);
            if (item instanceof AnimalInventoryItem animalItem) {
                IsoAnimal animal = animalItem.getAnimal();
                if (animal != null && manager.get(animal.getOnlineID()) == animal) {
                    manager.remove(animal);
                    released++;
                }
            } else if (item instanceof InventoryContainer bag) {
                released += releaseItems(bag.getInventory(), manager, depth + 1);
            }
        }
        return released;
    }

    static void logThrottled(String key, String message, Throwable t) {
        long now = System.currentTimeMillis();
        Long last = LAST_LOG.get(key);
        if (last != null && now - last < LOG_INTERVAL_MS) {
            return;
        }
        LAST_LOG.put(key, now);
        if (t != null) {
            LOGGER.error(message, t);
        } else {
            LOGGER.info(message);
        }
    }
}
