package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import zombie.characters.animals.IsoAnimal;

/** Logic behind {@link AnimalHolderDetachPatch} and {@link AnimalHutchDetachPatch}. */
public final class AnimalHolderDetach {

    private static volatile boolean loggedFailure;

    private AnimalHolderDetach() {}

    /**
     * Enter advice of {@code IsoAnimal.removeFromWorld()}. Gated on {@code Storm.AnimalHeldFixes}.
     */
    public static void detachOnRemove(Object animalRef) {
        if (AnimalFixOptions.heldFixes()) {
            detach(animalRef);
        }
    }

    /**
     * Exit advice of {@code IsoHutch.addAnimalInside(IsoAnimal, boolean)} when the coop took the
     * animal. Gated on {@code Storm.AnimalCoopFixes}.
     */
    public static void detachOnHutchEnter(Object animalRef) {
        if (AnimalFixOptions.coopFixes()) {
            detach(animalRef);
        }
    }

    /** Clears the holding container from {@code animalRef}. */
    public static void detach(Object animalRef) {
        try {
            if (animalRef instanceof IsoAnimal animal && animal.container != null) {
                animal.container = null;
            }
        } catch (Throwable t) {
            if (!loggedFailure) {
                loggedFailure = true;
                LOGGER.error("AnimalHolderDetach: clearing the holder failed", t);
            }
        }
    }
}
