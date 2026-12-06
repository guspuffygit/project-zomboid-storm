package io.pzstorm.storm.animal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.ondeath.AnimalFatalDrops;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.CharacterStat;
import zombie.characters.IsoPlayer;
import zombie.characters.Stats;
import zombie.characters.animals.AnimalDefinitions;
import zombie.characters.animals.IsoAnimal;

/** Drives the recorder on {@code Unsafe}-allocated animals, so no game world is needed. */
class AnimalFatalDropsTest implements UnitTest {

    @Test
    void recordsOnlyTheFirstFatalTransition() throws Exception {
        IsoAnimal animal = animal(0.7F, 0.9F);

        setHealth(animal, 0.4F);
        AnimalFatalDrops.afterChange(animal, 1.0F);
        assertNull(AnimalFatalDrops.get(animal), "a non-fatal change must not record");

        setHealth(animal, 0.0F);
        AnimalFatalDrops.afterChange(animal, 0.4F);
        AnimalFatalDrop first = AnimalFatalDrops.get(animal);
        assertNotNull(first);
        assertEquals(0.4F, first.healthBefore());
        assertEquals(0.0F, first.healthAfter());
        assertEquals(0.7F, first.hunger());
        assertEquals(0.9F, first.thirst());
        assertEquals(AnimalFatalDropsTest.class.getName(), first.siteClass());
        assertEquals("AnimalFatalDropsTest.recordsOnlyTheFirstFatalTransition", first.site());
        assertTrue(first.path().split(" <- ").length <= AnimalFatalDrops.MAX_FRAMES);

        AnimalFatalDrops.afterChange(animal, 0.0F);
        assertSame(first, AnimalFatalDrops.get(animal));
    }

    @Test
    void healingClearsTheDrop() throws Exception {
        IsoAnimal animal = animal(0.0F, 0.0F);
        setHealth(animal, 0.0F);
        AnimalFatalDrops.afterChange(animal, 0.5F);
        assertNotNull(AnimalFatalDrops.get(animal));

        setHealth(animal, 1.0F);
        AnimalFatalDrops.afterChange(animal, 0.0F);
        assertNull(AnimalFatalDrops.get(animal));
    }

    @Test
    void hutchKillRecordsAboveZeroAndNamesNoKiller() throws Exception {
        IsoAnimal animal = animal(0.1F, 0.1F);
        setHealth(animal, 0.6F);
        AnimalFatalDrops.beforeHutchKill(animal);
        AnimalFatalDrop drop = AnimalFatalDrops.get(animal);
        assertNotNull(drop);
        assertEquals(0.6F, drop.healthBefore());
        assertEquals(0.0F, drop.healthAfter());
        assertNull(AnimalFatalDrops.namedKiller(animal));
    }

    @Test
    void killerIsNamedOnlyOnceAndOnlyAfterADrop() throws Exception {
        IsoAnimal animal = animal(0.0F, 0.0F);
        IsoPlayer first = (IsoPlayer) unsafe().allocateInstance(IsoPlayer.class);
        IsoPlayer second = (IsoPlayer) unsafe().allocateInstance(IsoPlayer.class);

        AnimalFatalDrops.nameKiller(animal, first);
        assertNull(AnimalFatalDrops.namedKiller(animal), "no drop yet");

        setHealth(animal, 0.0F);
        AnimalFatalDrops.afterChange(animal, 0.3F);
        AnimalFatalDrops.nameKiller(animal, first);
        AnimalFatalDrops.nameKiller(animal, second);
        assertSame(first, AnimalFatalDrops.namedKiller(animal));
    }

    @Test
    void nonAnimalsAreIgnored() {
        assertTrue(Float.isNaN(AnimalFatalDrops.healthBefore(new Object())));
        AnimalFatalDrops.afterChange(new Object(), 1.0F);
        assertNull(AnimalFatalDrops.get(new Object()));
    }

    private static IsoAnimal animal(float hunger, float thirst) throws Exception {
        Unsafe unsafe = unsafe();
        IsoAnimal animal = (IsoAnimal) unsafe.allocateInstance(IsoAnimal.class);
        animal.adef = (AnimalDefinitions) unsafe.allocateInstance(AnimalDefinitions.class);
        Stats stats = new Stats();
        stats.set(CharacterStat.HUNGER, hunger);
        stats.set(CharacterStat.THIRST, thirst);
        Field statsField = field("stats");
        statsField.set(animal, stats);
        return animal;
    }

    private static void setHealth(IsoAnimal animal, float health) throws Exception {
        field("health").setFloat(animal, health);
    }

    private static Field field(String name) throws NoSuchFieldException {
        for (Class<?> c = IsoAnimal.class; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // keep climbing
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }
}
