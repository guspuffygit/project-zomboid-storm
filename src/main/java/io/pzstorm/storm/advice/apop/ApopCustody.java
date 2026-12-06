package io.pzstorm.storm.advice.apop;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Remembers which apop cell file last durably held each animal, so no save drops an animal from
 * every file on disk.
 *
 * <p>A cell's members are the animals its live file held after its last load or durable save. When
 * the cell saves again, a member missing from what it is about to write has departed. A departed
 * animal that still exists in the world, or virtually in another cell, is written into the old file
 * again at its last saved position. It stays there until the file of the cell it moved to holds it,
 * and that old cell is then marked dirty so its next save writes it out. A crash between those two
 * saves leaves the animal in both files, and the load dedupe keeps one.
 *
 * <p>Animals are compared by identity, so {@code A} must not override {@code equals}.
 *
 * @param <A> the animal type
 */
final class ApopCustody<A> {

    record Spot(long cell, float x, float y, float z) {}

    enum Fate {
        /** Write the animal into its old cell again. */
        KEEP,
        /** The animal is gone or another save owns it; let the old cell forget it. */
        DROP
    }

    private final Map<A, Spot> home = new WeakHashMap<>();
    private final Map<Long, Set<A>> members = new HashMap<>();

    /**
     * Decides what an old cell does with a departed member.
     *
     * @param registered the animal map holds this animal
     * @param inWorld the animal stands on a square; a registered animal without one is held or in a
     *     coop or trailer, which save it themselves
     * @param virtualElsewhere another loaded cell holds the animal as a virtual animal
     */
    static Fate fate(boolean dead, boolean registered, boolean inWorld, boolean virtualElsewhere) {
        if (dead) {
            return Fate.DROP;
        }
        if (registered) {
            return inWorld ? Fate.KEEP : Fate.DROP;
        }
        return virtualElsewhere ? Fate.KEEP : Fate.DROP;
    }

    /** Records the animals a cell file held when it loaded. */
    synchronized void loaded(long cell, Map<A, Spot> animals) {
        for (Map.Entry<A, Spot> entry : animals.entrySet()) {
            place(entry.getKey(), entry.getValue());
        }
    }

    /** Members of {@code cell} that are not in {@code written}. */
    synchronized List<A> departed(long cell, Set<A> written) {
        Set<A> current = members.get(cell);
        if (current == null || current.isEmpty()) {
            return List.of();
        }
        List<A> out = new ArrayList<>();
        for (A animal : current) {
            if (!written.contains(animal)) {
                out.add(animal);
            }
        }
        return out;
    }

    synchronized Spot home(A animal) {
        return home.get(animal);
    }

    /**
     * Runs after {@code cell}'s live file durably holds {@code written} plus the departed members
     * it kept.
     *
     * @return the other cells whose files still hold an animal that moved here
     */
    synchronized Set<Long> committed(long cell, Map<A, Spot> written, Collection<A> dropped) {
        for (A animal : dropped) {
            Spot spot = home.get(animal);
            if (spot != null && spot.cell() == cell) {
                forget(animal);
            }
        }
        Set<Long> stale = new HashSet<>();
        for (Map.Entry<A, Spot> entry : written.entrySet()) {
            Spot old = place(entry.getKey(), entry.getValue());
            if (old != null && old.cell() != cell) {
                stale.add(old.cell());
            }
        }
        return stale;
    }

    synchronized void forget(A animal) {
        Spot old = home.remove(animal);
        if (old != null) {
            Set<A> set = members.get(old.cell());
            if (set != null) {
                set.remove(animal);
            }
        }
    }

    synchronized void clear() {
        home.clear();
        members.clear();
    }

    synchronized boolean isMember(long cell, A animal) {
        Set<A> set = members.get(cell);
        return set != null && set.contains(animal);
    }

    private Spot place(A animal, Spot spot) {
        Spot old = home.put(animal, spot);
        if (old != null && old.cell() != spot.cell()) {
            Set<A> set = members.get(old.cell());
            if (set != null) {
                set.remove(animal);
            }
        }
        members.computeIfAbsent(spot.cell(), k -> Collections.newSetFromMap(new WeakHashMap<>()))
                .add(animal);
        return old;
    }
}
