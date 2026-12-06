package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import zombie.characters.animals.IsoAnimal;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoHutch;

/**
 * Replaces {@code IsoHutch.addAnimalInside(IsoAnimal)} at the vanilla call sites that ignore its
 * result. When the hutch refuses the animal, the animal goes out of the coop the way {@code
 * IsoHutch.releaseAnimal} sends it, instead of staying in no hutch, on no square and in no save.
 *
 * <p>{@code addAnimalInside} returns false when every position is taken. A hen sitting in a nest
 * box still holds the position she left, so a 20-slot coop with 16 birds inside and 4 laying has no
 * room. Two callers drop the animal when that happens:
 *
 * <ul>
 *   <li>{@code IsoHutch.removeAnimalFromNestBox}, when a hen finishes laying.
 *   <li>{@code Food.checkEggHatch}, when a nest-box egg hatches. The egg is consumed either way.
 * </ul>
 *
 * <p>Only {@code AnimalInstanceManager} keeps the dropped animal. No save walks it, so the next
 * restart deletes it with no death and no log.
 */
public final class HutchAddFallback {

    private HutchAddFallback() {}

    /**
     * Decides whether a refused animal has to be put back into the world.
     *
     * @param dead the animal has died
     * @param inWorld the animal is still on a square
     * @param inVehicle the animal sits in a trailer
     * @param inside the hutch already holds the animal
     * @return true when nothing else holds the animal
     */
    public static boolean needsRelease(
            boolean dead, boolean inWorld, boolean inVehicle, boolean inside) {
        return !dead && !inWorld && !inVehicle && !inside;
    }

    /**
     * Substitute for {@code hutch.addAnimalInside(animal)}. Parameters are {@code Object} so the
     * patched call site carries no casts to game classes.
     *
     * @param hutchRef the {@code IsoHutch}
     * @param animalRef the {@code IsoAnimal}
     * @return the vanilla result
     */
    public static boolean addInsideOrRelease(Object hutchRef, Object animalRef) {
        IsoHutch hutch = (IsoHutch) hutchRef;
        IsoAnimal animal = (IsoAnimal) animalRef;
        if (hutch.addAnimalInside(animal)) {
            return true;
        }
        if (!AnimalFixOptions.coopFixes()) {
            return false;
        }
        try {
            boolean inside = animal.hutch == hutch && hutch.animalInside.containsValue(animal);
            if (needsRelease(
                    animal.isDead(),
                    animal.isExistInTheWorld(),
                    animal.getVehicle() != null,
                    inside)) {
                release(hutch, animal);
            }
        } catch (Throwable t) {
            LOGGER.error(
                    "Failed to release {} (id {}) refused by hutch at {},{},{}",
                    animal.getAnimalType(),
                    animal.getOnlineID(),
                    hutch.savedX,
                    hutch.savedY,
                    hutch.savedZ,
                    t);
        }
        return false;
    }

    private static void release(IsoHutch hutch, IsoAnimal animal) {
        IsoGridSquare square = exitSquare(hutch);
        if (square == null) {
            LOGGER.error(
                    "{} (id {}) refused by hutch at {},{},{} has no loaded square to go to",
                    animal.getAnimalType(),
                    animal.getOnlineID(),
                    hutch.savedX,
                    hutch.savedY,
                    hutch.savedZ);
            return;
        }

        // Same steps as IsoHutch.releaseAnimal, minus the animalInside slot the animal never had.
        animal.hutch = null;
        animal.nestBox = -1;
        animal.getData().setPreferredHutchPosition(-1);
        animal.getData().setHutchPosition(-1);
        animal.getData().enterHutchTimerAfterDestroy = 300;
        animal.addToWorld();
        animal.setX(square.getX());
        animal.setY(square.getY());
        animal.setZ(square.getZ());
        IsoCell cell = animal.getCell();
        if (!cell.getObjectList().contains(animal) && !cell.getAddList().contains(animal)) {
            cell.addMovingObject(animal);
        }
        animal.setStateEventDelayTimer(0.0F);
        if (!hutch.animalOutside.contains(animal)) {
            hutch.animalOutside.add(animal);
        }
        hutch.sync();

        LOGGER.warn(
                "Hutch at {},{},{} has no free position; released {} (id {}) to {},{},{}",
                hutch.savedX,
                hutch.savedY,
                hutch.savedZ,
                animal.getAnimalType(),
                animal.getOnlineID(),
                square.getX(),
                square.getY(),
                square.getZ());
    }

    private static IsoGridSquare exitSquare(IsoHutch hutch) {
        IsoGridSquare entry =
                IsoWorld.instance.currentCell.getGridSquare(
                        hutch.savedX + hutch.getEnterSpotX(),
                        hutch.savedY + hutch.getEnterSpotY(),
                        hutch.savedZ);
        return entry != null ? entry : hutch.getSquare();
    }
}
