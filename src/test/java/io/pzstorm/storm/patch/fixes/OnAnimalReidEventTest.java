package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.event.core.StormEventDispatcher;
import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.zomboid.OnAnimalReidEvent;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.animals.IsoAnimal;
import zombie.core.random.RandStandard;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;
import zombie.popman.animal.AnimalSynchronizationManager;

/** Drives each re-id path against the real animal map and checks the event it dispatches. */
class OnAnimalReidEventTest implements UnitTest {

    private final List<IsoAnimal> created = new ArrayList<>();
    private final Recorder recorder = new Recorder();
    private AnimalInstanceManager manager;
    private boolean savedServerFlag;
    private Set<Short> savedDeleted;

    /** The animal map's id counter starts from {@code Rand.Next}. */
    @BeforeAll
    static void seedEngineRandom() {
        RandStandard.INSTANCE.init();
    }

    @BeforeEach
    void setUp() throws Exception {
        savedServerFlag = GameServer.server;
        GameServer.server = true;
        manager = AnimalInstanceManager.getInstance();
        savedDeleted = new HashSet<>(deletedByServer());
        StormEventDispatcher.registerEventHandler(recorder);
    }

    @AfterEach
    void tearDown() throws Exception {
        StormEventDispatcher.unregisterEventHandlers(Set.of(Recorder.class));
        for (IsoAnimal animal : created) {
            manager.getAnimals().remove(animal);
        }
        deletedByServer().retainAll(savedDeleted);
        GameServer.server = savedServerFlag;
    }

    @Test
    void collisionEvictReportsTheEvictedOccupant() throws Exception {
        IsoAnimal occupant = registered(1, (short) 100);
        IsoAnimal self = held(animal(2));
        self.onlineId = 100;

        assertTrue(AnimalOidContinuity.resolveCollision(self, occupant, manager));

        assertSame(self, manager.get((short) 100));
        assertSingleEvent(occupant, (short) 100, OnAnimalReidEvent.COLLISION_EVICT, self);
    }

    @Test
    void adoptEvictReportsTheEvictedOccupantOnly() throws Exception {
        IsoAnimal occupant = registered(1, (short) 300);
        IsoAnimal self = held(registered(2, (short) 200));
        AnimalOidContinuity.recordSaved(self, savedIdBuffer((short) 300), 247);

        assertTrue(AnimalOidContinuity.adoptSaved(self, manager));

        assertSame(self, manager.get((short) 300));
        assertSingleEvent(occupant, (short) 300, OnAnimalReidEvent.ADOPT_EVICT, self);
    }

    @Test
    void mapCollisionReportsTheAnimalThatMoved() throws Exception {
        IsoAnimal occupant = registered(1, (short) 400);
        IsoAnimal self = onSquare(animal(2));
        self.onlineId = 400;

        IsoAnimalMapInvariant.ensureMapEntry(self);

        assertSame(occupant, manager.get((short) 400));
        assertSame(self, manager.get(self.getOnlineID()));
        assertSingleEvent(self, (short) 400, OnAnimalReidEvent.MAP_COLLISION, occupant);
    }

    @Test
    void firstAssignmentFromASentinelIdIsNotAReid() throws Exception {
        IsoAnimal self = onSquare(animal(1));
        self.onlineId = IsoAnimalMapInvariant.ID_UNASSIGNED;

        IsoAnimalMapInvariant.ensureMapEntry(self);

        assertNotEquals(IsoAnimalMapInvariant.ID_UNASSIGNED, self.getOnlineID());
        assertSame(self, manager.get(self.getOnlineID()));
        assertEquals(List.of(), recorder.events);
    }

    private void assertSingleEvent(
            IsoAnimal moved, short oldId, String reason, IsoAnimal claimant) {
        assertEquals(1, recorder.events.size());
        OnAnimalReidEvent event = recorder.events.get(0);
        assertSame(moved, event.getAnimal());
        assertEquals(oldId, event.getOldId());
        assertEquals(moved.getOnlineID(), event.getNewId());
        assertNotEquals(oldId, event.getNewId());
        assertSame(moved, manager.get(event.getNewId()));
        assertEquals(reason, event.getReason());
        assertSame(claimant, event.getClaimant());
    }

    private IsoAnimal animal(int animalId) throws Exception {
        IsoAnimal animal = allocate(IsoAnimal.class);
        animal.setAnimalID(animalId);
        created.add(animal);
        return animal;
    }

    private IsoAnimal registered(int animalId, short onlineId) throws Exception {
        IsoAnimal animal = animal(animalId);
        manager.add(animal, onlineId);
        return animal;
    }

    private static IsoAnimal held(IsoAnimal animal) throws Exception {
        ItemContainer container = new ItemContainer();
        AnimalInventoryItem item = allocate(AnimalInventoryItem.class);
        setField(AnimalInventoryItem.class, item, "animal", animal);
        container.getItems().add(item);
        animal.container = container;
        return animal;
    }

    private static IsoAnimal onSquare(IsoAnimal animal) throws Exception {
        setField(IsoMovingObject.class, animal, "current", allocate(IsoGridSquare.class));
        return animal;
    }

    private static ByteBuffer savedIdBuffer(short savedId) {
        ByteBuffer buffer = ByteBuffer.allocate(8);
        buffer.putShort(4, savedId);
        buffer.position(6);
        return buffer;
    }

    @SuppressWarnings("unchecked")
    private static Set<Short> deletedByServer() throws Exception {
        Field field = AnimalSynchronizationManager.class.getDeclaredField("deletedByServer");
        field.setAccessible(true);
        return (Set<Short>) field.get(null);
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

    public static class Recorder {
        final List<OnAnimalReidEvent> events = new ArrayList<>();

        @SubscribeEvent
        public void onReid(OnAnimalReidEvent event) {
            events.add(event);
        }
    }
}
