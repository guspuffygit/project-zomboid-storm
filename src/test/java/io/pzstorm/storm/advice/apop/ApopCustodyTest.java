package io.pzstorm.storm.advice.apop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.apop.ApopCustody.Fate;
import io.pzstorm.storm.advice.apop.ApopCustody.Spot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Simulates cell saves as the worker runs them, one cell at a time, and checks that every animal
 * stays in at least one committed file.
 */
class ApopCustodyTest implements UnitTest {

    private static final long A = 1;
    private static final long B = 2;

    private final ApopCustody<Object> custody = new ApopCustody<>();

    /** What each cell's live file holds. */
    private final Map<Long, Set<Object>> disk = new HashMap<>();

    /** Which cell each animal currently stands in; absent means gone from the world. */
    private final Map<Object, Long> world = new IdentityHashMap<>();

    @Test
    void fateKeepsOnlyAnimalsNoOtherSaveOwns() {
        assertEquals(Fate.DROP, ApopCustody.fate(true, true, true, true));
        assertEquals(Fate.KEEP, ApopCustody.fate(false, true, true, false));
        assertEquals(Fate.DROP, ApopCustody.fate(false, true, false, false));
        assertEquals(Fate.KEEP, ApopCustody.fate(false, false, false, true));
        assertEquals(Fate.DROP, ApopCustody.fate(false, false, false, false));
    }

    @Test
    void crossingStaysInTheOldFileUntilTheNewOneCommits() {
        Object hen = load(A);
        world.put(hen, B);

        assertTrue(save(A, true).isEmpty());
        assertEquals(Set.of(hen), disk.get(A));

        Set<Long> stale = save(B, true);
        assertEquals(Set.of(A), stale);
        assertTrue(disk.get(B).contains(hen));

        save(A, true);
        assertFalse(disk.get(A).contains(hen));
        assertTrue(custody.isMember(B, hen));
    }

    @Test
    void failedReceiverSaveKeepsTheOldFileHoldingTheAnimal() {
        Object hen = load(A);
        world.put(hen, B);

        save(B, false);
        save(A, true);
        save(A, true);

        assertEquals(Set.of(hen), disk.get(A));
        assertTrue(custody.isMember(A, hen));
    }

    @Test
    void twoWayCrossingNeverLeavesAnAnimalOnNoFile() {
        Object north = load(A);
        Object south = load(B);
        world.put(north, B);
        world.put(south, A);

        for (int pass = 0; pass < 3; pass++) {
            for (long cell : List.of(A, B)) {
                save(cell, true);
                assertOnDisk(north);
                assertOnDisk(south);
            }
        }
        assertEquals(Set.of(south), disk.get(A));
        assertEquals(Set.of(north), disk.get(B));
    }

    @Test
    void goneAnimalLeavesItsFileAtTheNextSave() {
        Object hen = load(A);
        world.remove(hen);

        save(A, true);

        assertTrue(disk.get(A).isEmpty());
        assertFalse(custody.isMember(A, hen));
    }

    private Object load(long cell) {
        Object animal = new Object();
        world.put(animal, cell);
        disk.computeIfAbsent(cell, k -> new HashSet<>()).add(animal);
        custody.loaded(cell, Map.of(animal, spot(cell)));
        return animal;
    }

    /** One cell save. Live animals in the cell are written; departed members get their fate. */
    private Set<Long> save(long cell, boolean durable) {
        Map<Object, Spot> written = new IdentityHashMap<>();
        for (Map.Entry<Object, Long> entry : world.entrySet()) {
            if (entry.getValue() == cell) {
                written.put(entry.getKey(), spot(cell));
            }
        }
        Set<Object> file = new HashSet<>(written.keySet());
        List<Object> dropped = new ArrayList<>();
        for (Object animal : custody.departed(cell, written.keySet())) {
            if (ApopCustody.fate(false, world.containsKey(animal), true, false) == Fate.KEEP) {
                file.add(animal);
            } else {
                dropped.add(animal);
            }
        }
        if (!durable) {
            return Set.of();
        }
        disk.put(cell, file);
        return custody.committed(cell, written, dropped);
    }

    private void assertOnDisk(Object animal) {
        assertTrue(
                disk.values().stream().anyMatch(file -> file.contains(animal)),
                "an animal is missing from every file");
    }

    private static Spot spot(long cell) {
        return new Spot(cell, 1, 1, 0);
    }
}
