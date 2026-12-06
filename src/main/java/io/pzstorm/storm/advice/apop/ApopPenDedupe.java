package io.pzstorm.storm.advice.apop;

import io.pzstorm.storm.patch.fixes.IsoAnimalMapInvariant;
import java.util.Map;
import java.util.Objects;

/**
 * Decisions for a loaded pen animal whose animalId another animal already holds, either live or
 * loaded from another cell this session.
 */
final class ApopPenDedupe {

    enum Action {
        /** A different animal shares the id; give the incoming one a fresh id. */
        REID,
        /** Same animal; the existing copy is staler, so remove it and keep the incoming one. */
        DROP_EXISTING,
        /** Same animal; drop the incoming copy. */
        DROP_INCOMING
    }

    private ApopPenDedupe() {}

    static boolean sameAnimal(
            String incomingType, String existingType, boolean oidMatch, boolean genomeMatch) {
        return incomingType != null
                && incomingType.equals(existingType)
                && (oidMatch || genomeMatch);
    }

    /**
     * @param existingSaved the onlineID read from the existing copy's file
     * @param existingCurrent the existing copy's onlineID if the animal map holds it
     */
    static boolean oidMatches(short incomingSaved, short existingSaved, short existingCurrent) {
        if (incomingSaved == IsoAnimalMapInvariant.ID_INVALID
                || incomingSaved == IsoAnimalMapInvariant.ID_UNASSIGNED) {
            return false;
        }
        return incomingSaved == existingSaved || incomingSaved == existingCurrent;
    }

    /** Gene ids are random per animal and survive save and load, so equal maps mean one animal. */
    static boolean genomeMatches(Map<String, Integer> incoming, Map<String, Integer> existing) {
        return !incoming.isEmpty() && Objects.equals(incoming, existing);
    }

    /**
     * Keeps the copy with more hours survived. A tie, or an existing copy Storm cannot remove from
     * here, keeps the existing copy.
     */
    static Action decide(
            boolean same, double incomingHours, double existingHours, boolean existingRemovable) {
        if (!same) {
            return Action.REID;
        }
        return incomingHours > existingHours && existingRemovable
                ? Action.DROP_EXISTING
                : Action.DROP_INCOMING;
    }
}
