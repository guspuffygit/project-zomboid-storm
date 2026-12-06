package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.zomboid.OnPlayerEnterWorldEvent;
import io.pzstorm.storm.event.zomboid.OnPlayerLeaveWorldEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.inventory.types.InventoryContainer;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;

/** Unit-tests the ownership walk and the inventory walks in {@link AnimalHeldInventory}. */
class AnimalHeldInventoryTest implements UnitTest {

    private boolean savedServerFlag;
    private HashMap<Short, IsoPlayer> savedPlayers;

    /**
     * {@code GameServer.server} and {@code IDToPlayerMap} are process-wide, so every test puts them
     * back.
     */
    @BeforeEach
    void captureState() {
        savedServerFlag = GameServer.server;
        AnimalFixOptions.setAll(true);
        savedPlayers = new HashMap<>(GameServer.IDToPlayerMap);
        GameServer.IDToPlayerMap.clear();
    }

    @AfterEach
    void restoreState() {
        AnimalFixOptions.setAll(false);
        GameServer.server = savedServerFlag;
        GameServer.IDToPlayerMap.clear();
        GameServer.IDToPlayerMap.putAll(savedPlayers);
    }

    @Test
    void ownerIsFoundThroughNestedBags() throws Exception {
        IsoPlayer player = player((short) 7);
        ItemContainer main = inventoryOf(player);
        ItemContainer bag = bagIn(main);
        ItemContainer pouch = bagIn(bag);

        assertSame(player, AnimalHeldInventory.owningPlayer(main));
        assertSame(player, AnimalHeldInventory.owningPlayer(bag));
        assertSame(player, AnimalHeldInventory.owningPlayer(pouch));
    }

    @Test
    void containersOutsideAPlayerHaveNoOwner() throws Exception {
        assertNull(AnimalHeldInventory.owningPlayer(new ItemContainer()));

        ItemContainer animalInventory = new ItemContainer();
        animalInventory.parent = allocate(IsoAnimal.class);
        assertNull(
                AnimalHeldInventory.owningPlayer(animalInventory), "IsoAnimal extends IsoPlayer");

        ItemContainer loop = new ItemContainer();
        InventoryContainer bag = allocate(InventoryContainer.class);
        bag.setContainer(loop);
        loop.containingItem = bag;
        assertNull(AnimalHeldInventory.owningPlayer(loop));
    }

    @Test
    void onlineMeansThisInstanceHoldsItsSlot() throws Exception {
        IsoPlayer player = player((short) 7);
        assertFalse(AnimalHeldInventory.isOnline(player));

        GameServer.IDToPlayerMap.put((short) 7, player);
        assertTrue(AnimalHeldInventory.isOnline(player));

        GameServer.IDToPlayerMap.put((short) 7, player((short) 7));
        assertFalse(
                AnimalHeldInventory.isOnline(player),
                "a new player reusing the onlineID does not bring the old one back");
    }

    @Test
    void collectFindsAnimalsInBagsAndSkipsEmptyItems() throws Exception {
        IsoPlayer player = player((short) 7);
        ItemContainer main = inventoryOf(player);
        ItemContainer bag = bagIn(main);
        AnimalInventoryItem inHand = animalItemIn(main, true);
        AnimalInventoryItem inBag = animalItemIn(bag, true);
        animalItemIn(main, false);

        ArrayList<AnimalInventoryItem> found = new ArrayList<>();
        AnimalHeldInventory.collectAnimalItems(main, found, 0);
        assertEquals(2, found.size());
        assertTrue(found.contains(inHand));
        assertTrue(found.contains(inBag));

        found.clear();
        AnimalHeldInventory.collectAnimalItems(null, found, 0);
        AnimalHeldInventory.collectAnimalItems(new ItemContainer(), found, 0);
        assertTrue(found.isEmpty());
    }

    @Test
    void worldAnimalsAndOnlineOwnersAreNeverDropped() throws Exception {
        // AnimalInstanceManager cannot initialize outside the game; these paths return before it.
        AnimalInstanceManager manager = null;
        IsoAnimal loose = allocate(IsoAnimal.class);
        assertFalse(AnimalHeldInventory.dropIfOrphaned(loose, manager));

        IsoPlayer player = player((short) 7);
        GameServer.IDToPlayerMap.put((short) 7, player);
        AnimalInventoryItem item = animalItemIn(bagIn(inventoryOf(player)), true);
        IsoAnimal held = item.getAnimal();
        held.container = item.getContainer();
        assertFalse(AnimalHeldInventory.dropIfOrphaned(held, manager));
    }

    @Test
    void offlineOwnerIsTheGonePlayerOnly() throws Exception {
        IsoPlayer player = player((short) 7);
        ItemContainer bag = bagIn(inventoryOf(player));
        assertSame(player, AnimalHeldInventory.offlineOwner(bag));

        GameServer.IDToPlayerMap.put((short) 7, player);
        assertNull(AnimalHeldInventory.offlineOwner(bag));
        assertNull(AnimalHeldInventory.offlineOwner(new ItemContainer()));
    }

    @Test
    void handlersIgnoreClientsAndMissingPlayers() {
        GameServer.server = false;
        AnimalHeldInventory.onEnterWorld(new OnPlayerEnterWorldEvent(null, null));
        AnimalHeldInventory.onLeaveWorld(new OnPlayerLeaveWorldEvent(null, null, true));

        GameServer.server = true;
        AnimalHeldInventory.onEnterWorld(new OnPlayerEnterWorldEvent(null, null));
        AnimalHeldInventory.onLeaveWorld(new OnPlayerLeaveWorldEvent(null, null, true));
        AnimalHeldInventory.adoptHeld(null);
        AnimalHeldInventory.adoptHeld(new Object());
    }

    @Test
    void handlersAreSubscribed() throws Exception {
        for (Class<?> event :
                new Class<?>[] {OnPlayerEnterWorldEvent.class, OnPlayerLeaveWorldEvent.class}) {
            Method handler = null;
            for (Method m : AnimalHeldInventory.class.getDeclaredMethods()) {
                if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == event) {
                    handler = m;
                }
            }
            assertNotNull(handler, "no handler for " + event.getSimpleName());
            assertTrue(handler.isAnnotationPresent(SubscribeEvent.class));
            assertTrue(Modifier.isStatic(handler.getModifiers()));
            assertTrue(Modifier.isPublic(handler.getModifiers()));
        }
    }

    private static IsoPlayer player(short onlineId) throws Exception {
        IsoPlayer player = allocate(IsoPlayer.class);
        player.onlineId = onlineId;
        return player;
    }

    private static ItemContainer inventoryOf(IsoPlayer player) {
        ItemContainer inventory = new ItemContainer();
        inventory.parent = player;
        return inventory;
    }

    private static ItemContainer bagIn(ItemContainer outer) throws Exception {
        InventoryContainer bag = allocate(InventoryContainer.class);
        ItemContainer inside = new ItemContainer();
        setField(InventoryContainer.class, bag, "container", inside);
        inside.containingItem = bag;
        bag.setContainer(outer);
        outer.getItems().add(bag);
        return inside;
    }

    private static AnimalInventoryItem animalItemIn(ItemContainer container, boolean withAnimal)
            throws Exception {
        AnimalInventoryItem item = allocate(AnimalInventoryItem.class);
        if (withAnimal) {
            setField(AnimalInventoryItem.class, item, "animal", allocate(IsoAnimal.class));
        }
        item.setContainer(container);
        container.getItems().add(item);
        return item;
    }

    private static void setField(Class<?> owner, Object target, String name, Object value)
            throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (T) ((Unsafe) field.get(null)).allocateInstance(type);
    }
}
