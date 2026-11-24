package io.pzstorm.storm.advice.client.regionbuildings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

class IndexedRegionListTest implements UnitTest {

    @Test
    void holdsTheSameElementsAsAnArrayListUnderRandomEdits() {
        Random random = new Random(11);
        ArrayList<Object> plain = new ArrayList<>();
        IndexedRegionList<Object> indexed = new IndexedRegionList<>();
        Object[] pool = new Object[40];
        for (int i = 0; i < pool.length; i++) {
            pool[i] = new Object();
        }
        for (int step = 0; step < 20000; step++) {
            Object o = pool[random.nextInt(pool.length)];
            switch (random.nextInt(12)) {
                case 0, 1, 2, 3 -> {
                    if (!plain.contains(o)) {
                        plain.add(o);
                        indexed.add(o);
                    }
                }
                case 4, 5, 6, 7 -> assertEquals(plain.remove(o), indexed.remove(o));
                case 8 -> {
                    if (!plain.isEmpty()) {
                        int at = random.nextInt(plain.size());
                        Object gone = indexed.remove(at);
                        plain.remove(gone);
                    }
                }
                case 9 -> {
                    if (random.nextInt(50) == 0) {
                        plain.clear();
                        indexed.clear();
                    }
                }
                case 10 -> {
                    plain.add(o);
                    indexed.add(o);
                    assertTrue(plain.remove(o));
                    assertTrue(indexed.remove(o));
                }
                default -> assertEquals(plain.contains(o), indexed.contains(o));
            }
            assertEquals(plain.size(), indexed.size());
        }
        assertEquals(new HashSet<>(plain), new HashSet<>(indexed));
    }

    @Test
    void scanCheckMatchesAListSearchAndRestartsOnAnEmptyList() {
        ArrayList<Object> list = new ArrayList<>();
        Object a = new Object();
        Object b = new Object();
        for (int round = 0; round < 2; round++) {
            list.clear();
            for (Object o : new Object[] {a, b, a, null, null, b}) {
                boolean expected = list.contains(o);
                assertEquals(expected, StormRegionScan.contains(list, o));
                if (!expected) {
                    list.add(o);
                }
            }
            assertEquals(3, list.size());
        }
        ArrayList<Object> other = new ArrayList<>();
        assertFalse(StormRegionScan.contains(other, a));
    }
}
