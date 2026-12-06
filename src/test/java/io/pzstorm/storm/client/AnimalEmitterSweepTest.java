package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fmod.fmod.FMODSoundEmitter;
import io.pzstorm.storm.UnitTest;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.BaseSoundManager;
import zombie.SoundManager;
import zombie.audio.BaseSoundEmitter;
import zombie.characters.CharacterSoundEmitter;
import zombie.characters.animals.IsoAnimal;
import zombie.network.GameServer;

/**
 * Builds animals the way a sound-enabled client does, with a real {@code SoundManager} and the
 * vanilla {@code CharacterSoundEmitter} constructor, and drives {@link AnimalEmitterSweep} against
 * them.
 */
class AnimalEmitterSweepTest implements UnitTest {

    private final Set<IsoAnimal> cell = Collections.newSetFromMap(new IdentityHashMap<>());

    private BaseSoundManager savedManager;
    private boolean savedServerFlag;
    private SoundManager manager;

    @BeforeEach
    void simulateClient() throws Exception {
        savedManager = SoundManager.instance;
        savedServerFlag = GameServer.server;
        GameServer.server = false;
        manager = allocate(SoundManager.class);
        Field emitters = SoundManager.class.getDeclaredField("emitters");
        emitters.setAccessible(true);
        emitters.set(manager, new HashSet<BaseSoundEmitter>());
        SoundManager.instance = manager;
        AnimalEmitterSweep.resetForTest();
    }

    @AfterEach
    void restore() {
        SoundManager.instance = savedManager;
        GameServer.server = savedServerFlag;
        AnimalEmitterSweep.resetForTest();
    }

    @Test
    void vanillaKeepsEveryAnimalReachableThroughItsEmitters() throws Exception {
        WeakReference<IsoAnimal> ref = new WeakReference<>(animalWithEmitters());

        assertEquals(3, animalEmitters().size());
        assertFalse(collected(ref), "SoundManager.emitters pins the animal");
    }

    @Test
    void emittersLeaveTheSetWhenTheAnimalLeavesTheCell() throws Exception {
        IsoAnimal animal = animalWithEmitters();
        FMODSoundEmitter plain = new FMODSoundEmitter();
        cell.add(animal);

        sweep();
        assertEquals(3, animalEmitters().size(), "an animal in the cell keeps its emitters");

        cell.remove(animal);
        sweep();
        assertTrue(animalEmitters().isEmpty());
        assertTrue(registered().contains(plain), "emitters without an animal stay");
        assertEquals(3L, AnimalEmitterSweep.released);
        assertEquals(3, AnimalEmitterSweep.parked);
    }

    @Test
    void anAnimalThatComesBackGetsItsEmittersAgain() throws Exception {
        IsoAnimal animal = animalWithEmitters();
        List<BaseSoundEmitter> before = animalEmitters();

        sweep();
        assertTrue(animalEmitters().isEmpty(), "picked up, in a hutch or in a trailer");

        cell.add(animal);
        sweep();
        List<BaseSoundEmitter> after = animalEmitters();
        assertEquals(3, after.size());
        assertTrue(after.containsAll(before), "the same three emitters come back");
        assertEquals(3L, AnimalEmitterSweep.restored);
        assertEquals(0, AnimalEmitterSweep.parked);

        sweep();
        assertEquals(3, animalEmitters().size(), "a second sweep leaves it alone");
        assertEquals(3L, AnimalEmitterSweep.released);
    }

    @Test
    void aReleasedAnimalCanBeCollected() throws Exception {
        WeakReference<IsoAnimal> ref = new WeakReference<>(animalWithEmitters());

        sweep();
        assertTrue(collected(ref), "neither SoundManager nor the sweep holds the animal");
        assertEquals(0, AnimalEmitterSweep.parkedCount());
    }

    @Test
    void ownerIsTheFmodParentOnlyWhenItIsAnAnimal() throws Exception {
        IsoAnimal animal = allocate(IsoAnimal.class);
        FMODSoundEmitter emitter = new FMODSoundEmitter();
        assertNull(AnimalEmitterSweep.owner(emitter));

        emitter.parent = animal;
        assertSame(animal, AnimalEmitterSweep.owner(emitter));
        assertNull(AnimalEmitterSweep.owner(null));
    }

    private void sweep() throws ReflectiveOperationException {
        AnimalEmitterSweep.sweep(manager, cell::contains);
    }

    private IsoAnimal animalWithEmitters() throws Exception {
        IsoAnimal animal = allocate(IsoAnimal.class);
        assertNotNull(new CharacterSoundEmitter(animal));
        return animal;
    }

    private Set<BaseSoundEmitter> registered() throws ReflectiveOperationException {
        return AnimalEmitterSweep.registered(manager);
    }

    private List<BaseSoundEmitter> animalEmitters() throws ReflectiveOperationException {
        List<BaseSoundEmitter> found = new ArrayList<>();
        for (BaseSoundEmitter emitter : registered()) {
            if (AnimalEmitterSweep.owner(emitter) != null) {
                found.add(emitter);
            }
        }
        return found;
    }

    private static boolean collected(WeakReference<?> ref) throws InterruptedException {
        for (int i = 0; i < 50 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
        return ref.get() == null;
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        return (T) unsafe().allocateInstance(type);
    }
}
