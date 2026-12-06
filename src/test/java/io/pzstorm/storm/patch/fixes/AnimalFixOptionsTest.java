package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.animals.IsoAnimal;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.network.GameServer;

/** Each gated helper takes the vanilla path on a server while its option is off. */
class AnimalFixOptionsTest implements UnitTest {

    private boolean savedServerFlag;

    @BeforeEach
    void serverWithEveryOptionOff() {
        savedServerFlag = GameServer.server;
        GameServer.server = true;
        AnimalFixOptions.setAll(false);
    }

    @AfterEach
    void restore() {
        AnimalFixOptions.setAll(false);
        AnimalSyncFairScan.reset();
        AnimalSyncRequestQueue.reset();
        GameServer.server = savedServerFlag;
    }

    @Test
    void everyOptionIsOnOffTheServer() {
        GameServer.server = false;
        assertTrue(AnimalFixOptions.cellCustody());
        assertTrue(AnimalFixOptions.heldFixes());
        assertTrue(AnimalFixOptions.coopFixes());
        assertTrue(AnimalFixOptions.mapCleanup());
        assertTrue(AnimalFixOptions.syncFairness());
    }

    @Test
    void optionsFollowTheirFlagsOnTheServer() {
        assertFalse(AnimalFixOptions.cellCustody());
        assertFalse(AnimalFixOptions.heldFixes());
        assertFalse(AnimalFixOptions.coopFixes());
        assertFalse(AnimalFixOptions.mapCleanup());
        assertFalse(AnimalFixOptions.syncFairness());

        AnimalFixOptions.setAll(true);
        assertTrue(AnimalFixOptions.cellCustody());
        assertTrue(AnimalFixOptions.heldFixes());
        assertTrue(AnimalFixOptions.coopFixes());
        assertTrue(AnimalFixOptions.mapCleanup());
        assertTrue(AnimalFixOptions.syncFairness());
    }

    @Test
    void syncOffLeavesRequestsToVanilla() throws Exception {
        UdpConnection connection = allocate(UdpConnection.class);
        HashMap<Long, HashSet<Short>> requests = new HashMap<>();
        HashSet<Short> request = new HashSet<>(List.of((short) 1, (short) 2));

        assertFalse(AnimalSyncRequestQueue.merge(requests, connection, request));
        assertTrue(requests.isEmpty());

        requests.put(connection.getConnectedGUID(), request);
        assertEquals(null, AnimalSyncRequestQueue.takeBatch(requests, connection));
        assertEquals(2, requests.get(connection.getConnectedGUID()).size());

        AnimalFixOptions.setSyncFairness(true);
        assertTrue(AnimalSyncRequestQueue.merge(requests, connection, new HashSet<>()));
    }

    @Test
    void syncOffKeepsTheVanillaScanAndSetsNoFlags() {
        Object connection = new Object();
        Map<Object, HashSet<Short>> extraUpdate = new HashMap<>();
        HashSet<Short> received = new HashSet<>();
        List<Short> overflow = new ArrayList<>(List.of((short) 7, (short) 8));

        assertSame(received, outer(received, extraUpdate, connection));
        assertSame(overflow, overflowCall(received, extraUpdate, connection, overflow));
        assertTrue(extraUpdate.isEmpty());
    }

    @Test
    void syncOnFlagsTheOverflow() {
        AnimalFixOptions.setSyncFairness(true);
        Object connection = new Object();
        Map<Object, HashSet<Short>> extraUpdate = new HashMap<>();
        HashSet<Short> received = new HashSet<>();
        List<Short> overflow = new ArrayList<>(List.of((short) 7, (short) 8));

        outer(received, extraUpdate, connection);
        overflowCall(received, extraUpdate, connection, overflow);

        assertEquals(new HashSet<>(overflow), extraUpdate.get(connection));
    }

    @Test
    void turningSyncOffForgetsTheActiveClient() {
        AnimalFixOptions.setSyncFairness(true);
        Object connection = new Object();
        Map<Object, HashSet<Short>> extraUpdate = new HashMap<>();
        HashSet<Short> received = new HashSet<>();
        List<Short> overflow = new ArrayList<>(List.of((short) 7, (short) 8));

        outer(received, extraUpdate, connection);
        AnimalFixOptions.setSyncFairness(false);
        AnimalFixOptions.setSyncFairness(true);
        overflowCall(received, extraUpdate, connection, overflow);

        assertTrue(extraUpdate.isEmpty());
    }

    @Test
    void heldOffNeitherForcesTheDropBroadcastNorGrowsInTheContainer() throws Exception {
        AnimalInventoryItem item = allocate(AnimalInventoryItem.class);
        assertFalse(AnimalDropBroadcast.shouldForce(item));

        IsoAnimal parent = allocate(IsoAnimal.class);
        ItemContainer container = new ItemContainer();
        parent.container = container;
        assertFalse(AnimalContainerGrowFix.handle(parent, "hen"));
        assertSame(container, parent.container);

        AnimalFixOptions.setHeldFixes(true);
        assertTrue(AnimalDropBroadcast.shouldForce(item));
    }

    @Test
    void mapCleanupOffNeverRetiresATrailerParent() throws Exception {
        IsoAnimal parent = allocate(IsoAnimal.class);
        AnimalTrailerGrowRelease.releaseReplacedParent(parent);
        assertFalse(IsoAnimalMapInvariant.isRetired(parent));
    }

    @Test
    void coopOffNeverHoldsAHenInHerNest() throws Exception {
        assertFalse(HutchNestBoxStay.holdInNest(new Object(), allocate(IsoAnimal.class)));
    }

    private static Object outer(
            HashSet<Short> received, Map<Object, HashSet<Short>> extraUpdate, Object connection) {
        return AnimalSyncFairScan.enter(
                received, extraUpdate, connection, received, null, null, 0L);
    }

    private static Object overflowCall(
            HashSet<Short> received,
            Map<Object, HashSet<Short>> extraUpdate,
            Object connection,
            List<Short> overflow) {
        return AnimalSyncFairScan.enter(
                received, extraUpdate, connection, overflow, overflow, List.of(), 0L);
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (T) ((Unsafe) field.get(null)).allocateInstance(type);
    }
}
