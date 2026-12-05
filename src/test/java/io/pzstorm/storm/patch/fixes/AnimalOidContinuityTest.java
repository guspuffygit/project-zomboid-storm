package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.patch.fixes.AnimalOidContinuity.Adopt;
import io.pzstorm.storm.patch.fixes.AnimalOidContinuity.Collision;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;
import zombie.characters.animals.IsoAnimal;
import zombie.inventory.ItemContainer;

/** Unit-tests the pure decisions in {@link AnimalOidContinuity}. */
class AnimalOidContinuityTest implements UnitTest {

    @Test
    void savedIdIsTheShortBeforeThePosition() {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putInt(42).putShort((short) 1666);
        assertEquals(1666, AnimalOidContinuity.readSavedId(buffer, 247));
        assertEquals(6, buffer.position(), "reading the saved id must not move the buffer");
    }

    @Test
    void oldSavesAndShortBuffersHaveNoSavedId() {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putInt(42).putShort((short) 1666);
        assertEquals(AnimalOidContinuity.NO_SAVED_ID, AnimalOidContinuity.readSavedId(buffer, 246));
        assertEquals(
                AnimalOidContinuity.NO_SAVED_ID,
                AnimalOidContinuity.readSavedId(ByteBuffer.allocate(4), 247));
        assertEquals(AnimalOidContinuity.NO_SAVED_ID, AnimalOidContinuity.readSavedId(null, 247));
    }

    @Test
    void sentinelsAndTheCurrentIdAreNotWorthRestoring() {
        assertTrue(AnimalOidContinuity.isUsableSavedId((short) 1666, (short) 5332));
        assertFalse(AnimalOidContinuity.isUsableSavedId((short) 5332, (short) 5332));
        assertFalse(
                AnimalOidContinuity.isUsableSavedId(
                        IsoAnimalMapInvariant.ID_UNASSIGNED, (short) 5332));
        assertFalse(
                AnimalOidContinuity.isUsableSavedId(
                        IsoAnimalMapInvariant.ID_INVALID, (short) 5332));
    }

    @Test
    void adoptRestoresAFreeSlotAndEvictsOnlyMovableOccupants() {
        assertEquals(Adopt.RESTORE, AnimalOidContinuity.decideAdopt(true, false));
        assertEquals(Adopt.EVICT, AnimalOidContinuity.decideAdopt(false, true));
        assertEquals(Adopt.KEEP, AnimalOidContinuity.decideAdopt(false, false));
    }

    @Test
    void staleCopyOfTheOccupantIsLeftAlone() {
        // The held instance ticking once more after a drop: same animal, not in the world.
        assertEquals(
                Collision.SUPERSEDED,
                AnimalOidContinuity.decideCollision(true, false, true, false));
        assertEquals(
                Collision.SUPERSEDED,
                AnimalOidContinuity.decideCollision(true, false, false, true));
    }

    @Test
    void sameAnimalInTheWorldTwiceStillGetsItsOwnId() {
        assertEquals(
                Collision.MOVE_SELF, AnimalOidContinuity.decideCollision(true, true, false, false));
    }

    @Test
    void heldAnimalMovesAWorldOccupant() {
        assertEquals(
                Collision.EVICT_OCCUPANT,
                AnimalOidContinuity.decideCollision(false, false, true, false));
    }

    @Test
    void boundOccupantsAndWorldAnimalsNeverEvict() {
        assertEquals(
                Collision.MOVE_SELF, AnimalOidContinuity.decideCollision(false, false, true, true));
        assertEquals(
                Collision.MOVE_SELF,
                AnimalOidContinuity.decideCollision(false, true, false, false));
        assertEquals(
                Collision.MOVE_SELF, AnimalOidContinuity.decideCollision(false, true, false, true));
    }

    @Test
    void placedAnimalWithoutASavedIdIsLeftAlone() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        IsoAnimal animal = (IsoAnimal) ((Unsafe) field.get(null)).allocateInstance(IsoAnimal.class);

        // No saved id means the manager is never touched; it cannot initialize outside the game.
        assertFalse(AnimalOidContinuity.adoptPlaced(animal, null));
    }

    @Test
    void releaseIgnoresMissingAndEmptyContainers() {
        assertEquals(0, AnimalOidContinuity.releaseItems(null, null, 0));
        assertEquals(0, AnimalOidContinuity.releaseItems(new ItemContainer(), null, 0));
    }
}
