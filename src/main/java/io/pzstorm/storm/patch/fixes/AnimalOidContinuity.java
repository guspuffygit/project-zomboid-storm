package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.StormEventDispatcher;
import io.pzstorm.storm.event.zomboid.OnAnimalReidEvent;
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
import zombie.iso.objects.IsoHutch;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.popman.animal.AnimalInstanceManager;
import zombie.popman.animal.AnimalSynchronizationManager;

/**
 * Keeps an item-held or coop animal's onlineID the same across a relog, a restart and a chunk
 * reload, so the client's copy and the server's copy agree.
 *
 * <p>Vanilla saves the onlineID with every animal record. On load the client restores it, but the
 * server's {@code IsoAnimal.init} allocates a fresh one and ignores the saved value. From then on
 * the server sends the animal's updates under the new id, the client builds a second copy for it,
 * and actions that send a held animal resolve to the wrong animal on the server. A nest-box hen is
 * the coop animal this splits, because clients load her from the chunk bytes. Clients skip the
 * coop's inside animals and request them from the server.
 *
 * <ul>
 *   <li>{@link #recordSaved} runs at the end of {@code IsoAnimal.load} and remembers the saved id
 *       for that animal.
 *   <li>{@link #adoptCellAnimals} moves crated and coop animals back to their saved ids when their
 *       cell enters the world, before the server can serialize the chunk for a client. It also
 *       links each nest-box hen to her coop. {@link AnimalHeldInventory} does the same for a
 *       joining player's inventory.
 *   <li>{@link #adoptSaved} catches every other item-held animal on its first tick from {@link
 *       IsoAnimalMapInvariant#ensureMapEntry}, before {@code AnimalSynchronizationManager} has sent
 *       the fresh id.
 *   <li>{@link #releaseContainedAnimals} frees the ids of crated animals when their chunk unloads.
 *       Vanilla only does this on the client, so every crate reload leaked one map entry per animal
 *       and kept the saved id taken.
 * </ul>
 *
 * <p>Animal items parsed from client packets are never placed in a loading cell and never tick, so
 * their remembered ids are dropped with the weak map and can never take a slot.
 *
 * <p>All of it runs only while {@code Storm.AnimalHeldFixes} is on. {@link #recordSaved} also runs
 * for {@code Storm.AnimalCellCustody}, whose load dedupe reads {@link #savedId}.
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
     * is the last field of the animal record, so it sits right before the buffer position.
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
     * Exit advice of {@code IsoAnimal.load(ByteBuffer, int, boolean)}. May run off the main thread.
     * Records every loaded animal; only held, crated and coop animals ever adopt.
     */
    public static void recordSaved(Object animalRef, ByteBuffer input, int worldVersion) {
        if (!GameServer.server
                || !(AnimalFixOptions.heldFixes() || AnimalFixOptions.cellCustody())) {
            return;
        }
        try {
            IsoAnimal animal = (IsoAnimal) animalRef;
            short saved = readSavedId(input, worldVersion);
            if (isUsableSavedId(saved, animal.getOnlineID())) {
                SAVED.put(animal, saved);
            }
        } catch (Throwable t) {
            logThrottled("record", "AnimalOidContinuity: reading the saved onlineID failed", t);
        }
    }

    /**
     * The onlineID {@code IsoAnimal.load} read for {@code animal}, or {@link #NO_SAVED_ID} when it
     * read none or the animal has since ticked.
     */
    public static short savedId(Object animal) {
        Short saved = SAVED.get(animal);
        return saved == null ? NO_SAVED_ID : saved;
    }

    /**
     * Forgets every saved id. Runs whenever {@code Storm.AnimalHeldFixes} flips, so an id recorded
     * before the flip is never adopted after the fresh one has reached clients.
     */
    static void forgetSaved() {
        SAVED.clear();
    }

    /**
     * Moves {@code self} back to its saved id on its first tick. Returns {@code true} when it
     * changed the map, so the caller skips its own check for this tick.
     */
    static boolean adoptSaved(IsoAnimal self, AnimalInstanceManager manager) {
        return adopt(self, manager, false);
    }

    /**
     * Same as {@link #adoptSaved} for an animal whose item the caller found in its container,
     * before the animal has ticked. Main thread.
     */
    static boolean adoptPlaced(IsoAnimal self, AnimalInstanceManager manager) {
        return adopt(self, manager, true);
    }

    private static boolean adopt(IsoAnimal self, AnimalInstanceManager manager, boolean placed) {
        if (SAVED.isEmpty() || !AnimalFixOptions.heldFixes()) {
            return false;
        }
        Short boxed = SAVED.remove(self);
        if (boxed == null) {
            return false;
        }
        short saved = boxed;
        short current = self.getOnlineID();
        if (!isUsableSavedId(saved, current) || !(placed || isLiveHeld(self))) {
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
                if (!evict(occupant, saved, manager, OnAnimalReidEvent.ADOPT_EVICT, self)) {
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
        if (!AnimalFixOptions.heldFixes()) {
            return false;
        }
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
                if (evict(occupant, id, manager, OnAnimalReidEvent.COLLISION_EVICT, self)) {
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
     * {@code claimant} is the animal that keeps {@code oldId}.
     */
    static void notifyIdMoved(IsoAnimal animal, short oldId, short newId, IsoAnimal claimant) {
        if (!AnimalFixOptions.heldFixes()) {
            return;
        }
        AnimalSynchronizationManager.getInstance().delete(oldId);
        IsoObjectIdPoolMetrics.recordAnimalCollisionMoved();
        StormEventDispatcher.dispatchEvent(
                new OnAnimalReidEvent(
                        animal, oldId, newId, OnAnimalReidEvent.MAP_COLLISION, claimant));
    }

    private static boolean evict(
            IsoAnimal occupant,
            short id,
            AnimalInstanceManager manager,
            String reason,
            IsoAnimal claimant) {
        short fresh = manager.allocateID();
        if (fresh == IsoAnimalMapInvariant.ID_INVALID) {
            return false;
        }
        manager.add(occupant, fresh);
        AnimalSynchronizationManager.getInstance().delete(id);
        StormEventDispatcher.dispatchEvent(
                new OnAnimalReidEvent(occupant, id, fresh, reason, claimant));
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

    /**
     * Enter advice of {@code ServerMap.ServerCell.Load2()}. Main thread. Puts every animal in the
     * cell's containers and coops back on its saved id before the cell can be sent to a client, so
     * the chunk data clients receive already carries the id they restore from it.
     */
    public static void adoptCellAnimals(Object cellRef) {
        if (!GameServer.server || !AnimalFixOptions.heldFixes()) {
            return;
        }
        try {
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            if (manager == null) {
                return;
            }
            IsoChunk[][] chunks = ((ServerMap.ServerCell) cellRef).chunks;
            int adopted = 0;
            for (IsoChunk[] column : chunks) {
                for (IsoChunk chunk : column) {
                    if (chunk != null) {
                        adopted += walkChunk(chunk, manager, true);
                    }
                }
            }
            if (adopted > 0) {
                IsoObjectIdPoolMetrics.recordAnimalAdoptedAtLoad(adopted);
            }
        } catch (Throwable t) {
            logThrottled(
                    "adopt-cell",
                    "AnimalOidContinuity: adopting a loading cell's animals failed",
                    t);
        }
    }

    /** Enter advice of {@code IsoChunk.removeFromWorld()}. Main thread. */
    public static void releaseContainedAnimals(Object chunkRef) {
        if (!GameServer.server || !AnimalFixOptions.heldFixes()) {
            return;
        }
        try {
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            if (manager == null) {
                return;
            }
            int released = walkChunk((IsoChunk) chunkRef, manager, false);
            if (released > 0) {
                IsoObjectIdPoolMetrics.recordAnimalUnloadReleased(released);
            }
        } catch (Throwable t) {
            logThrottled("release", "AnimalOidContinuity: releasing crated animals failed", t);
        }
    }

    /**
     * Visits every animal item in the chunk's object containers and in bags lying on its floor.
     * Adopts saved ids when {@code adopt}, otherwise releases ids. Returns how many it changed.
     */
    private static int walkChunk(IsoChunk chunk, AnimalInstanceManager manager, boolean adopt) {
        int changed = 0;
        for (int z = chunk.getMinLevel(); z <= chunk.getMaxLevel(); z++) {
            for (int x = 0; x < 8; x++) {
                for (int y = 0; y < 8; y++) {
                    IsoGridSquare square = chunk.getGridSquare(x, y, z);
                    if (square != null) {
                        changed += walkSquare(square, manager, adopt);
                    }
                }
            }
        }
        return changed;
    }

    private static int walkSquare(
            IsoGridSquare square, AnimalInstanceManager manager, boolean adopt) {
        List<IsoObject> objects = square.getObjects();
        int changed = 0;
        for (int i = 0; i < objects.size(); i++) {
            IsoObject object = objects.get(i);
            if (object == null) {
                continue;
            }
            for (int c = 0; c < object.getContainerCount(); c++) {
                changed += walkItems(object.getContainerByIndex(c), manager, adopt, 0);
            }
            if (object instanceof IsoWorldInventoryObject floorItem
                    && floorItem.getItem() instanceof InventoryContainer bag) {
                changed += walkItems(bag.getInventory(), manager, adopt, 1);
            }
            if (adopt && object instanceof IsoHutch hutch && !hutch.isSlave()) {
                changed += adoptHutch(hutch, manager);
            }
        }
        return changed;
    }

    /**
     * Adopts saved ids for the coop's inside and nest-box animals. Links each nest-box hen to the
     * coop first, because {@code NestBox.load} leaves {@code hutch} null. An unlinked hen syncs as
     * a world animal, and clients build a second copy of her on her saved square.
     */
    static int adoptHutch(IsoHutch hutch, AnimalInstanceManager manager) {
        int changed = 0;
        for (IsoAnimal animal : new ArrayList<>(hutch.animalInside.values())) {
            if (animal != null && adoptPlaced(animal, manager)) {
                changed++;
            }
        }
        for (int i = 0; i <= hutch.getMaxNestBox(); i++) {
            IsoHutch.NestBox box = hutch.getNestBox(i);
            IsoAnimal hen = box != null ? box.animal : null;
            if (hen == null) {
                continue;
            }
            if (hen.hutch != hutch) {
                hen.hutch = hutch;
                IsoObjectIdPoolMetrics.recordAnimalNestRelinked();
            }
            if (adoptPlaced(hen, manager)) {
                changed++;
            }
        }
        return changed;
    }

    static int releaseItems(ItemContainer container, AnimalInstanceManager manager, int depth) {
        return walkItems(container, manager, false, depth);
    }

    private static int walkItems(
            ItemContainer container, AnimalInstanceManager manager, boolean adopt, int depth) {
        if (container == null || depth > MAX_CONTAINER_DEPTH) {
            return 0;
        }
        ArrayList<InventoryItem> items = container.getItems();
        int changed = 0;
        for (int i = 0; i < items.size(); i++) {
            InventoryItem item = items.get(i);
            if (item instanceof AnimalInventoryItem animalItem) {
                IsoAnimal animal = animalItem.getAnimal();
                if (animal == null) {
                    continue;
                }
                if (adopt) {
                    if (adoptPlaced(animal, manager)) {
                        changed++;
                    }
                } else if (manager.get(animal.getOnlineID()) == animal) {
                    manager.remove(animal);
                    changed++;
                }
            } else if (item instanceof InventoryContainer bag) {
                changed += walkItems(bag.getInventory(), manager, adopt, depth + 1);
            }
        }
        return changed;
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
