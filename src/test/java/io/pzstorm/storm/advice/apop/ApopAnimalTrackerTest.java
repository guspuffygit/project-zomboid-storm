package io.pzstorm.storm.advice.apop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.isoanimalwideid.IsoAnimalWideIdAdvice;
import io.pzstorm.storm.patch.fixes.AnimalFixOptions;
import io.pzstorm.storm.patch.fixes.AnimalOidContinuity;
import io.pzstorm.storm.util.StormServerTaskQueue;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.AnimalCell;
import zombie.characters.animals.AnimalChunk;
import zombie.characters.animals.AnimalGene;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.VirtualAnimal;
import zombie.core.random.RandStandard;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;

/** Drives the tracker against real animal cell, chunk and group objects. */
class ApopAnimalTrackerTest implements UnitTest {

    private static final int OID = 300;

    @BeforeAll
    static void seedEngineRandom() {
        RandStandard.INSTANCE.init();
    }

    private static final short CRATE_OID = 31_001;

    private boolean savedServerFlag;
    private Thread savedMainThread;

    @BeforeEach
    void setUp() {
        savedServerFlag = GameServer.server;
        AnimalFixOptions.setAll(true);
        savedMainThread = GameServer.mainThread;
        GameServer.server = true;
        ApopGenomes.install();
        ApopAnimalTracker.reset();
    }

    @AfterEach
    void tearDown() {
        ApopAnimalTracker.reset();
        StormServerTaskQueue.reset();
        AnimalInstanceManager.getInstance().getAnimals().remove(CRATE_OID);
        ApopGenomes.restore();
        GameServer.mainThread = savedMainThread;
        AnimalFixOptions.setAll(false);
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
    void custodyOffKeepsBothCopiesAtLoad() throws Exception {
        AnimalFixOptions.setCellCustody(false);
        AnimalCell a = cell(10, 10);
        IsoAnimal kept = pen(a, hen(7, 20));
        ApopAnimalTracker.loaded(a, 10, 10, chunks(a));

        AnimalCell b = cell(11, 10);
        IsoAnimal twin = pen(b, hen(7, 10));
        assertFalse(ApopAnimalTracker.loaded(b, 11, 10, chunks(b)));

        assertEquals(List.of(kept), animalsIn(a));
        assertEquals(List.of(twin), animalsIn(b));
    }

    @Test
    void loadGivesADifferentAnimalAFreshId() throws Exception {
        AnimalCell a = cell(10, 10);
        IsoAnimal first = pen(a, hen(7, 20));
        ApopAnimalTracker.loaded(a, 10, 10, chunks(a));

        AnimalCell b = cell(11, 10);
        IsoAnimal other = pen(b, animal(7, 10, "cow", (short) 301));
        assertTrue(ApopAnimalTracker.loaded(b, 11, 10, chunks(b)), "the new id must be saved");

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

    @Test
    void loadHealsAHerdTwinAcrossCellsAndLeavesItsHerdAlone() throws Exception {
        AnimalCell a = cell(43, 38);
        IsoAnimal held = rabbit(6409, 30984, 1);
        IsoAnimal mate = rabbit(6410, 30990, 2);
        herd(a, held, mate);
        ApopAnimalTracker.loaded(a, 43, 38, chunks(a));

        AnimalCell b = cell(42, 38);
        IsoAnimal moved = rabbit(6409, 30985, 1);
        moved.setHoursSurvived(101);
        IsoAnimal other = rabbit(6411, 30991, 3);
        herd(b, moved, other);
        assertFalse(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        assertEquals(List.of(mate), animalsIn(a));
        assertEquals(List.of(moved, other), animalsIn(b));
        assertTrue(dataChanged(a));
        assertEquals(6410, mate.getAnimalID());
        assertEquals(6411, other.getAnimalID());
    }

    @Test
    void loadKeepsTheFirstLoadedHerdCopyOnATie() throws Exception {
        AnimalCell a = cell(43, 38);
        IsoAnimal held = rabbit(6409, 30984, 1);
        herd(a, held);
        ApopAnimalTracker.loaded(a, 43, 38, chunks(a));

        AnimalCell b = cell(42, 38);
        IsoAnimal moved = rabbit(6409, 30985, 1);
        IsoAnimal other = rabbit(6411, 30991, 3);
        herd(b, moved, other);
        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        assertEquals(List.of(held), animalsIn(a));
        assertEquals(List.of(other), animalsIn(b));
    }

    @Test
    void loadHealsLiveTwinsSavedIntoOneFile() throws Exception {
        AnimalCell b = cell(42, 38);
        IsoAnimal first = rabbit(6409, 30984, 1);
        IsoAnimal second = rabbit(6409, 30985, 1);
        herd(b, first);
        herd(b, second);

        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        assertEquals(List.of(first), animalsIn(b));
        assertEquals(1, chunk(b).getVirtualAnimals().size());
    }

    @Test
    void loadReidsADifferentHerdAnimalAndSavesTheNewId() throws Exception {
        AnimalCell a = cell(43, 38);
        IsoAnimal first = rabbit(6409, 30984, 1);
        herd(a, first);
        ApopAnimalTracker.loaded(a, 43, 38, chunks(a));

        AnimalCell b = cell(42, 38);
        IsoAnimal stranger = rabbit(6409, 30985, 2);
        herd(b, stranger);
        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        assertEquals(6409, first.getAnimalID());
        assertFalse(IsoAnimalWideIdAdvice.isVanillaRange(stranger.getAnimalID()));
        assertEquals(List.of(stranger), animalsIn(b));
    }

    @Test
    void sameFileReidSendsEachKitToItsOwnMother() throws Exception {
        Random random = new Random(21);
        AnimalCell b = cell(42, 38);
        IsoAnimal kept = pen(b, doe(7, ApopGenomes.founder(random), (short) 301));
        IsoAnimal incoming = pen(b, doe(7, ApopGenomes.founder(random), (short) 302));
        IsoAnimal keptKit = pen(b, kit(50, kept));
        IsoAnimal incomingKit = pen(b, kit(51, incoming));
        keptKit.setMother(incoming);
        incomingKit.setMother(incoming);

        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        int fresh = incoming.getAnimalID();
        assertNotEquals(7, fresh);
        assertSame(incoming, incomingKit.getMother());
        assertEquals(fresh, incomingKit.attachBackToMother);
        assertEquals(fresh, incomingKit.motherId);
        assertSame(kept, keptKit.getMother());
        assertEquals(7, keptKit.attachBackToMother);
        assertEquals(7, keptKit.motherId);
        assertEquals(List.of(incomingKit), incoming.getBabies());
        assertEquals(List.of(keptKit), kept.getBabies());
    }

    @Test
    void sameFileKitOfAThirdHolderGoesBackOnTheOldId() throws Exception {
        Random random = new Random(22);
        AnimalCell b = cell(42, 38);
        pen(b, doe(7, ApopGenomes.founder(random), (short) 301));
        IsoAnimal incoming = pen(b, doe(7, ApopGenomes.founder(random), (short) 302));
        IsoAnimal third = doe(7, ApopGenomes.founder(random), (short) 303);
        IsoAnimal orphan = pen(b, kit(50, third));
        orphan.setMother(incoming);

        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        assertNull(orphan.getMother());
        assertEquals(7, orphan.attachBackToMother);
        assertTrue(incoming.getBabies().isEmpty());
    }

    @Test
    void reidRelinksAKitInAnotherLoadedCell() throws Exception {
        Random random = new Random(23);
        IsoAnimal kept = doe(7, ApopGenomes.founder(random), (short) 301);
        IsoAnimal incoming = doe(7, ApopGenomes.founder(random), (short) 302);
        AnimalCell c = cell(40, 38);
        IsoAnimal incomingKit = pen(c, kit(50, incoming));
        IsoAnimal keptKit = pen(c, kit(51, kept));
        assertFalse(ApopAnimalTracker.loaded(c, 40, 38, chunks(c)));
        AnimalCell a = cell(43, 38);
        pen(a, kept);
        assertFalse(ApopAnimalTracker.loaded(a, 43, 38, chunks(a)));

        AnimalCell b = cell(42, 38);
        pen(b, incoming);
        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        int fresh = incoming.getAnimalID();
        assertSame(incoming, incomingKit.getMother());
        assertEquals(fresh, incomingKit.attachBackToMother);
        assertEquals(fresh, incomingKit.motherId);
        assertEquals(7, keptKit.attachBackToMother);
        assertTrue(dataChanged(c));
        assertFalse(dataChanged(a));
    }

    @Test
    void cellLoadedAfterTheReidChecksTheLedger() throws Exception {
        Random random = new Random(24);
        AnimalCell a = cell(43, 38);
        IsoAnimal kept = pen(a, doe(7, ApopGenomes.founder(random), (short) 301));
        ApopAnimalTracker.loaded(a, 43, 38, chunks(a));
        AnimalCell b = cell(42, 38);
        IsoAnimal incoming = pen(b, doe(7, ApopGenomes.founder(random), (short) 302));
        ApopAnimalTracker.loaded(b, 42, 38, chunks(b));

        AnimalCell c = cell(40, 38);
        IsoAnimal incomingKit = pen(c, kit(50, incoming));
        IsoAnimal keptKit = pen(c, kit(51, kept));
        assertTrue(ApopAnimalTracker.loaded(c, 40, 38, chunks(c)));

        assertEquals(incoming.getAnimalID(), incomingKit.attachBackToMother);
        assertSame(incoming, incomingKit.getMother());
        assertEquals(7, keptKit.attachBackToMother);
    }

    @Test
    void crateKitInTheAnimalMapRelinksOnTheMainThread() throws Exception {
        GameServer.mainThread = Thread.currentThread();
        IsoAnimal crated = reidWithCratedKit(1);

        assertEquals(crated.getMother().getAnimalID(), crated.attachBackToMother);
        assertNotEquals(7, crated.attachBackToMother);
    }

    @Test
    void crateKitOffTheMainThreadWaitsForTheQueue() throws Exception {
        GameServer.mainThread = new Thread(() -> {});
        IsoAnimal crated = reidWithCratedKit(1);
        assertEquals(7, crated.attachBackToMother);

        StormServerTaskQueue.drain();

        assertNotEquals(7, crated.attachBackToMother);
        assertEquals(crated.getMother().getAnimalID(), crated.attachBackToMother);
    }

    @Test
    void detachedLeakInTheAnimalMapIsLeftAlone() throws Exception {
        GameServer.mainThread = Thread.currentThread();
        IsoAnimal leaked = reidWithCratedKit(0);

        assertEquals(7, leaked.attachBackToMother);
        assertNull(leaked.getMother());
    }

    @Test
    void maleReidWithoutBabiesTouchesNoOtherCell() throws Exception {
        Random random = new Random(25);
        AnimalCell c = cell(40, 38);
        IsoAnimal stranger = pen(c, kit(50, doe(9, ApopGenomes.founder(random), (short) 309)));
        stranger.attachBackToMother = 9;
        ApopAnimalTracker.loaded(c, 40, 38, chunks(c));
        AnimalCell a = cell(43, 38);
        IsoAnimal kept = pen(a, doe(7, ApopGenomes.founder(random), (short) 301));
        ApopAnimalTracker.loaded(a, 43, 38, chunks(a));

        AnimalCell b = cell(42, 38);
        IsoAnimal buck = doe(7, ApopGenomes.founder(random), (short) 302);
        ApopGenomes.male(buck);
        pen(b, buck);
        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        assertNotEquals(7, buck.getAnimalID());
        assertEquals(7, kept.getAnimalID());
        assertNull(kept.getBabies());
        assertEquals(9, stranger.attachBackToMother);
        assertFalse(dataChanged(a));
        assertFalse(dataChanged(c));
    }

    @Test
    void relinkFailureKeepsTheReid() throws Exception {
        Random random = new Random(26);
        AnimalCell b = cell(42, 38);
        IsoAnimal kept = pen(b, doe(7, ApopGenomes.founder(random), (short) 301));
        IsoAnimal incoming = pen(b, doe(7, ApopGenomes.founder(random), (short) 302));
        IsoAnimal keptKit = pen(b, kit(50, kept));
        keptKit.setMother(incoming);
        ArrayList<IsoAnimal> broken =
                new ArrayList<>(incoming.getBabies()) {
                    @Override
                    public boolean remove(Object o) {
                        throw new IllegalStateException("broken babies list");
                    }
                };
        setField(IsoAnimal.class, incoming, "babies", broken);

        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));

        assertEquals(7, kept.getAnimalID());
        assertNotEquals(7, incoming.getAnimalID());
        assertEquals(List.of(kept, incoming, keptKit), animalsIn(b));
        assertSame(incoming, keptKit.getMother());
    }

    /** Loads the kept doe, puts her rival's kit in the animal map, then loads the rival. */
    private IsoAnimal reidWithCratedKit(int itemId) throws Exception {
        Random random = new Random(27);
        AnimalCell a = cell(43, 38);
        pen(a, doe(7, ApopGenomes.founder(random), (short) 301));
        ApopAnimalTracker.loaded(a, 43, 38, chunks(a));
        IsoAnimal incoming = doe(7, ApopGenomes.founder(random), (short) 302);
        IsoAnimal crated = kit(50, incoming);
        crated.itemId = itemId;
        AnimalInstanceManager.getInstance().getAnimals().put(CRATE_OID, crated);

        AnimalCell b = cell(42, 38);
        pen(b, incoming);
        assertTrue(ApopAnimalTracker.loaded(b, 42, 38, chunks(b)));
        return crated;
    }

    private static IsoAnimal doe(int animalId, HashMap<String, AnimalGene> genome, short savedOid)
            throws Exception {
        IsoAnimal doe = animal(animalId, 100, "rabdoe", savedOid);
        doe.fullGenome = genome;
        ApopGenomes.breeder(doe);
        return doe;
    }

    /** A kit of {@code mother} whose saved mother id is still 7. */
    private static IsoAnimal kit(int animalId, IsoAnimal mother) throws Exception {
        IsoAnimal kit = animal(animalId, 1, ApopGenomes.KIT, (short) (400 + animalId));
        kit.fullGenome = ApopGenomes.child(mother.fullGenome, null);
        kit.attachBackToMother = 7;
        return kit;
    }

    private static IsoAnimal rabbit(int animalId, int savedOid, int genomeSeed) throws Exception {
        IsoAnimal animal = animal(animalId, 100, "rabdoe", (short) savedOid);
        HashMap<String, AnimalGene> genome = new HashMap<>();
        for (String name : new String[] {"maxSize", "meatRatio", "maxWeight"}) {
            AnimalGene gene = new AnimalGene();
            gene.name = name;
            gene.id = genomeSeed * 1000 + name.length();
            genome.put(name, gene);
        }
        animal.fullGenome = genome;
        return animal;
    }

    /** Adds a wild migration-group virtual animal, as {@code saveRealAnimals} writes one. */
    private static void herd(AnimalCell cell, IsoAnimal... members) throws Exception {
        VirtualAnimal group = new VirtualAnimal();
        group.id = 101213.0;
        group.migrationGroup = "rabbit";
        group.setX((int) getField(AnimalCell.class, cell, "x") * 256 + 8);
        group.setY((int) getField(AnimalCell.class, cell, "y") * 256 + 8);
        animals(group).addAll(List.of(members));
        chunk(cell).getVirtualAnimals().add(group);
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
