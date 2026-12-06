package io.pzstorm.storm.advice.apop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.isoanimalwideid.IsoAnimalWideIdAdvice;
import io.pzstorm.storm.patch.fixes.AnimalOidContinuity;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.AnimalCell;
import zombie.characters.animals.AnimalChunk;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.VirtualAnimal;
import zombie.core.random.RandStandard;
import zombie.network.GameServer;

/** Drives the tracker against real animal cell, chunk and group objects. */
class ApopAnimalTrackerTest implements UnitTest {

    private static final int OID = 300;

    @BeforeAll
    static void seedEngineRandom() {
        RandStandard.INSTANCE.init();
    }

    private boolean savedServerFlag;

    @BeforeEach
    void setUp() {
        savedServerFlag = GameServer.server;
        GameServer.server = true;
        ApopAnimalTracker.reset();
    }

    @AfterEach
    void tearDown() {
        ApopAnimalTracker.reset();
        GameServer.server = savedServerFlag;
    }

    @Test
    void loadDropsAStaleVirtualCopyInAnotherCell() throws Exception {
        AnimalCell a = cell(10, 10);
        IsoAnimal stale = pen(a, hen(7, 10));
        assertFalse(ApopAnimalTracker.loaded(a, 10, 10, chunks(a)));

        AnimalCell b = cell(11, 10);
        IsoAnimal fresh = pen(b, hen(7, 20));
        assertFalse(ApopAnimalTracker.loaded(b, 11, 10, chunks(b)));

        assertTrue(animalsIn(a).isEmpty());
        assertTrue(dataChanged(a));
        assertEquals(List.of(fresh), animalsIn(b));
        assertTrue(ApopAnimalTracker.isMember(11, 10, fresh));
        assertFalse(ApopAnimalTracker.isMember(10, 10, stale));
    }

    @Test
    void loadDropsTheIncomingCopyWhenItLivedLess() throws Exception {
        AnimalCell a = cell(10, 10);
        IsoAnimal kept = pen(a, hen(7, 20));
        ApopAnimalTracker.loaded(a, 10, 10, chunks(a));

        AnimalCell b = cell(11, 10);
        pen(b, hen(7, 10));
        assertTrue(ApopAnimalTracker.loaded(b, 11, 10, chunks(b)));

        assertEquals(List.of(kept), animalsIn(a));
        assertTrue(animalsIn(b).isEmpty());
    }

    @Test
    void loadGivesADifferentAnimalAFreshId() throws Exception {
        AnimalCell a = cell(10, 10);
        IsoAnimal first = pen(a, hen(7, 20));
        ApopAnimalTracker.loaded(a, 10, 10, chunks(a));

        AnimalCell b = cell(11, 10);
        IsoAnimal other = pen(b, animal(7, 10, "cow", (short) 301));
        assertFalse(ApopAnimalTracker.loaded(b, 11, 10, chunks(b)));

        assertEquals(7, first.getAnimalID());
        assertNotEquals(7, other.getAnimalID());
        assertFalse(IsoAnimalWideIdAdvice.isVanillaRange(other.getAnimalID()));
        assertEquals(List.of(first), animalsIn(a));
        assertEquals(List.of(other), animalsIn(b));
    }

    @Test
    void saveHoldsADepartedAnimalUntilItsNewCellCommits() throws Exception {
        AnimalCell a = cell(10, 10);
        IsoAnimal hen = pen(a, hen(7, 10));
        ApopAnimalTracker.loaded(a, 10, 10, chunks(a));
        AnimalCell b = cell(11, 10);
        ApopAnimalTracker.loaded(b, 11, 10, chunks(b));

        VirtualAnimal moved = groupOf(a);
        chunk(a).getVirtualAnimals().clear();
        chunk(b).getVirtualAnimals().add(moved);

        List<VirtualAnimal> hackA = new ArrayList<>();
        ApopAnimalTracker.Plan planA = ApopAnimalTracker.hold(a, 10, 10, chunks(a), hackA);
        assertEquals(1, hackA.size());
        assertSame(hen, animals(hackA.get(0)).get(0));
        assertEquals(moved.getX(), hackA.get(0).getX());
        ApopAnimalTracker.committed(planA);
        assertTrue(ApopAnimalTracker.isMember(10, 10, hen));

        ApopAnimalTracker.hold(b, 11, 10, chunks(b), new ArrayList<>());
        hackA.clear();
        ApopAnimalTracker.hold(a, 10, 10, chunks(a), hackA);
        assertEquals(1, hackA.size(), "an uncommitted receiver leaves the animal in its old cell");

        setDataChanged(a, false);
        ApopAnimalTracker.committed(
                ApopAnimalTracker.hold(b, 11, 10, chunks(b), new ArrayList<>()));
        assertTrue(ApopAnimalTracker.isMember(11, 10, hen));
        assertTrue(dataChanged(a));

        hackA.clear();
        ApopAnimalTracker.hold(a, 10, 10, chunks(a), hackA);
        assertTrue(hackA.isEmpty());
    }

    @Test
    void saveLetsADeadAnimalGo() throws Exception {
        AnimalCell a = cell(10, 10);
        IsoAnimal hen = pen(a, hen(7, 10));
        ApopAnimalTracker.loaded(a, 10, 10, chunks(a));
        chunk(a).getVirtualAnimals().clear();
        setHealth(hen, 0);

        List<VirtualAnimal> hack = new ArrayList<>();
        ApopAnimalTracker.committed(ApopAnimalTracker.hold(a, 10, 10, chunks(a), hack));

        assertTrue(hack.isEmpty());
        assertFalse(ApopAnimalTracker.isMember(10, 10, hen));
    }

    private static IsoAnimal hen(int animalId, double hours) throws Exception {
        return animal(animalId, hours, "hen", (short) OID);
    }

    private static IsoAnimal animal(int animalId, double hours, String type, short savedOid)
            throws Exception {
        IsoAnimal animal = allocate(IsoAnimal.class);
        animal.setAnimalID(animalId);
        animal.setHoursSurvived(hours);
        setField(IsoAnimal.class, animal, "type", type);
        setHealth(animal, 1);
        ByteBuffer buffer = ByteBuffer.allocate(8);
        buffer.putShort(4, savedOid);
        buffer.position(6);
        AnimalOidContinuity.recordSaved(animal, buffer, 247);
        return animal;
    }

    private static IsoAnimal pen(AnimalCell cell, IsoAnimal animal) throws Exception {
        VirtualAnimal group = new VirtualAnimal();
        group.id = 0.0;
        group.setX((int) getField(AnimalCell.class, cell, "x") * 256 + 4);
        group.setY((int) getField(AnimalCell.class, cell, "y") * 256 + 4);
        animals(group).add(animal);
        chunk(cell).getVirtualAnimals().add(group);
        return animal;
    }

    private static AnimalCell cell(int x, int y) throws Exception {
        AnimalCell cell = allocate(AnimalCell.class);
        setField(AnimalCell.class, cell, "x", x);
        setField(AnimalCell.class, cell, "y", y);
        Constructor<AnimalChunk> ctor = AnimalChunk.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        AnimalChunk chunk = ctor.newInstance();
        setField(AnimalChunk.class, chunk, "x", -1000);
        setField(AnimalChunk.class, chunk, "y", -1000);
        setField(AnimalCell.class, cell, "chunks", new AnimalChunk[] {chunk});
        return cell;
    }

    private static Object[] chunks(AnimalCell cell) throws Exception {
        return (Object[]) getField(AnimalCell.class, cell, "chunks");
    }

    private static AnimalChunk chunk(AnimalCell cell) throws Exception {
        return (AnimalChunk) chunks(cell)[0];
    }

    private static VirtualAnimal groupOf(AnimalCell cell) throws Exception {
        return chunk(cell).getVirtualAnimals().get(0);
    }

    private static List<IsoAnimal> animalsIn(AnimalCell cell) throws Exception {
        List<IsoAnimal> out = new ArrayList<>();
        for (VirtualAnimal group : chunk(cell).getVirtualAnimals()) {
            out.addAll(animals(group));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<IsoAnimal> animals(VirtualAnimal group) throws Exception {
        return (List<IsoAnimal>) getField(VirtualAnimal.class, group, "animals");
    }

    private static boolean dataChanged(AnimalCell cell) throws Exception {
        return (boolean) getField(AnimalCell.class, cell, "dataChanged");
    }

    private static void setDataChanged(AnimalCell cell, boolean value) throws Exception {
        setField(AnimalCell.class, cell, "dataChanged", value);
    }

    private static void setHealth(IsoAnimal animal, float health) throws Exception {
        setField(IsoGameCharacter.class, animal, "health", health);
    }

    private static Object getField(Class<?> owner, Object target, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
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
