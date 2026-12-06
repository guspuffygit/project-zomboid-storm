package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.zomboid.OnPlayerEnterWorldEvent;
import io.pzstorm.storm.event.zomboid.OnPlayerLeaveWorldEvent;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;
import zombie.popman.animal.AnimalSynchronizationManager;

/**
 * Keeps the server's item tick in step with who is online, for animals carried by players.
 *
 * <p>A held animal lives on the server only through {@code AnimalInventoryItem.update}, which runs
 * from {@code IsoCell.processItems}. Clients never run it, because {@code
 * IsoCell.addToProcessItems} is a no-op there.
 *
 * <p>Vanilla never puts a login-loaded inventory on that list. Single player does it in {@code
 * IngameState}, but the server's {@code receivePlayerConnect} has no counterpart, so an animal a
 * player logs in holding never ages, eats or drinks and never reaches {@link
 * AnimalOidContinuity#adoptSaved}. {@link #onEnterWorld} puts the joining player's animal items on
 * the list, and {@link #adoptHeld} has already moved their animals back to their saved onlineIDs.
 *
 * <p>Vanilla also leaves every item of a leaving player on the list. {@code disconnectPlayer}
 * unregisters top-level held animals, but the animal keeps updating under its offline owner, and
 * {@link IsoAnimalMapInvariant} would register it again as a second copy of an animal the player
 * still holds. {@link #onLeaveWorld} takes the leaving player's items off the list and unregisters
 * animals carried in bags. {@link #dropIfOrphaned} is the backstop the map invariant calls for any
 * animal whose item still ticks under a player who is no longer online.
 *
 * <p>Death needs neither, because the corpse takes over the inventory before the character leaves
 * the world, and those items keep ticking under the corpse.
 *
 * <p>All of it runs only while {@code Storm.AnimalHeldFixes} is on. A player whose items {@link
 * #onEnterWorld} put on the tick still has them taken off when leaving after the option went off.
 */
public final class AnimalHeldInventory {

    private static final int MAX_CONTAINER_DEPTH = 4;
    private static final int MAX_PARENT_WALK = 16;

    private static final Set<IsoPlayer> TICKING =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private AnimalHeldInventory() {}

    /**
     * Enter advice of {@code GameServer.sendPlayerConnected}. Main thread. {@code
     * receivePlayerConnect} loads the character, then sends it to every client, and the {@code
     * Equip} packet in that send serializes hand-held animals with their onlineIDs. Moving them
     * back to their saved ids first means no client ever receives the fresh ones.
     */
    public static void adoptHeld(Object playerRef) {
        if (!GameServer.server || !AnimalFixOptions.heldFixes()) {
            return;
        }
        try {
            if (!(playerRef instanceof IsoPlayer player) || !isOnline(player)) {
                return;
            }
            ArrayList<AnimalInventoryItem> animals = new ArrayList<>();
            collectAnimalItems(player.getInventory(), animals, 0);
            if (animals.isEmpty()) {
                return;
            }
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            int adopted = 0;
            for (int i = 0; i < animals.size(); i++) {
                IsoAnimal animal = animals.get(i).getAnimal();
                if (animal != null && AnimalOidContinuity.adoptPlaced(animal, manager)) {
                    adopted++;
                }
            }
            if (adopted > 0) {
                IsoObjectIdPoolMetrics.recordAnimalAdoptedAtLoad(adopted);
            }
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "held-adopt",
                    "AnimalHeldInventory: adopting a joining player's animals failed",
                    t);
        }
    }

    @SubscribeEvent
    public static void onEnterWorld(OnPlayerEnterWorldEvent event) {
        if (!GameServer.server || !AnimalFixOptions.heldFixes()) {
            return;
        }
        try {
            IsoPlayer player = event.getPlayer();
            IsoCell cell = IsoWorld.instance != null ? IsoWorld.instance.currentCell : null;
            if (player == null || cell == null) {
                return;
            }
            ArrayList<AnimalInventoryItem> animals = new ArrayList<>();
            collectAnimalItems(player.getInventory(), animals, 0);
            for (int i = 0; i < animals.size(); i++) {
                cell.addToProcessItems(animals.get(i));
            }
            if (!animals.isEmpty()) {
                TICKING.add(player);
                IsoObjectIdPoolMetrics.recordAnimalHeldTicking(animals.size());
            }
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "held-enter",
                    "AnimalHeldInventory: putting held animals on the tick failed",
                    t);
        }
    }

    @SubscribeEvent
    public static void onLeaveWorld(OnPlayerLeaveWorldEvent event) {
        if (!GameServer.server) {
            return;
        }
        try {
            IsoPlayer player = event.getPlayer();
            boolean ticking = player != null && TICKING.remove(player);
            if (!ticking && !AnimalFixOptions.heldFixes()) {
                return;
            }
            IsoCell cell = IsoWorld.instance != null ? IsoWorld.instance.currentCell : null;
            if (player == null || cell == null) {
                return;
            }
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            if (manager == null) {
                return;
            }
            int released = releaseItems(player.getInventory(), cell, manager, 0);
            if (released > 0) {
                IsoObjectIdPoolMetrics.recordAnimalOfflineReleased(released);
            }
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "held-leave",
                    "AnimalHeldInventory: releasing a leaving player's items failed",
                    t);
        }
    }

    /**
     * Keeps {@code animal} out of the animal map when its item still ticks under a player who is no
     * longer online. Unregisters it if it holds its slot, takes its item off the tick, and returns
     * {@code true}. Main thread.
     */
    static boolean dropIfOrphaned(IsoAnimal animal, AnimalInstanceManager manager) {
        if (!AnimalFixOptions.heldFixes()) {
            return false;
        }
        ItemContainer container = animal.getContainer();
        if (container == null) {
            return false;
        }
        IsoPlayer owner = offlineOwner(container);
        if (owner == null) {
            return false;
        }
        AnimalInventoryItem item = findItem(container, animal);
        if (item == null) {
            return false;
        }
        short id = animal.getOnlineID();
        if (manager.get(id) == animal) {
            manager.remove(animal);
            AnimalSynchronizationManager.getInstance().delete(id);
        }
        IsoCell cell = IsoWorld.instance != null ? IsoWorld.instance.currentCell : null;
        if (cell != null) {
            cell.addToProcessItemsRemove(item);
        }
        IsoObjectIdPoolMetrics.recordAnimalOrphanDropped();
        AnimalOidContinuity.logThrottled(
                "orphan",
                "AnimalHeldInventory: animalId="
                        + animal.getAnimalID()
                        + " onlineID "
                        + id
                        + " still ticked under offline player "
                        + owner.getUsername()
                        + "; dropped",
                null);
        return true;
    }

    /**
     * The player whose inventory holds {@code container}, through any bags. {@code null} when the
     * outermost container belongs to anything else or a bag in the chain is not in a container.
     */
    static IsoPlayer owningPlayer(ItemContainer container) {
        ItemContainer top = container;
        for (int depth = 0; depth < MAX_PARENT_WALK && top != null; depth++) {
            InventoryItem bag = top.getContainingItem();
            if (bag == null) {
                return top.getParent() instanceof IsoPlayer player && !(player instanceof IsoAnimal)
                        ? player
                        : null;
            }
            ItemContainer up = bag.getContainer();
            if (up == top) {
                return null;
            }
            top = up;
        }
        return null;
    }

    /**
     * The player who carries {@code container} if that player is no longer online, else {@code
     * null}.
     */
    static IsoPlayer offlineOwner(ItemContainer container) {
        IsoPlayer owner = owningPlayer(container);
        return owner != null && !isOnline(owner) ? owner : null;
    }

    static boolean isOnline(IsoPlayer player) {
        return GameServer.IDToPlayerMap.get(player.getOnlineID()) == player;
    }

    static void collectAnimalItems(
            ItemContainer container, ArrayList<AnimalInventoryItem> out, int depth) {
        if (container == null || depth > MAX_CONTAINER_DEPTH) {
            return;
        }
        ArrayList<InventoryItem> items = container.getItems();
        for (int i = 0; i < items.size(); i++) {
            InventoryItem item = items.get(i);
            if (item instanceof AnimalInventoryItem animalItem) {
                if (animalItem.getAnimal() != null) {
                    out.add(animalItem);
                }
            } else if (item instanceof InventoryContainer bag) {
                collectAnimalItems(bag.getInventory(), out, depth + 1);
            }
        }
    }

    private static int releaseItems(
            ItemContainer container, IsoCell cell, AnimalInstanceManager manager, int depth) {
        if (container == null || depth > MAX_CONTAINER_DEPTH) {
            return 0;
        }
        ArrayList<InventoryItem> items = container.getItems();
        int released = 0;
        for (int i = 0; i < items.size(); i++) {
            InventoryItem item = items.get(i);
            if (item == null) {
                continue;
            }
            cell.addToProcessItemsRemove(item);
            released++;
            if (item instanceof AnimalInventoryItem animalItem) {
                IsoAnimal animal = animalItem.getAnimal();

                // Vanilla unregisters top-level animals itself, by id and without checking
                // which animal holds the slot.
                if (depth > 0 && animal != null && manager.get(animal.getOnlineID()) == animal) {
                    manager.remove(animal);
                    if (!animal.isDead()) {
                        AnimalSynchronizationManager.getInstance().delete(animal.getOnlineID());
                    }
                }
            } else if (item instanceof InventoryContainer bag) {
                released += releaseItems(bag.getInventory(), cell, manager, depth + 1);
            }
        }
        return released;
    }

    private static AnimalInventoryItem findItem(ItemContainer container, IsoAnimal animal) {
        ArrayList<InventoryItem> items = container.getItems();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) instanceof AnimalInventoryItem item && item.getAnimal() == animal) {
                return item;
            }
        }
        return null;
    }
}
