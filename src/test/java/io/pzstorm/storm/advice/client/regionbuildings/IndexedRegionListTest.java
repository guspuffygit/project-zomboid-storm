package io.pzstorm.storm.advice.client.regionbuildings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.NoSuchElementException;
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

    /** Java 21 {@code ArrayList} implements both without calling {@code remove(int)}. */
    @Test
    void sequencedRemovalDropsTheIndex() {
        IndexedRegionList<Object> indexed = new IndexedRegionList<>();
        Object first = new Object();
        Object middle = new Object();
        Object last = new Object();
        indexed.add(first);
        indexed.add(middle);
        indexed.add(last);
        assertTrue(indexed.contains(first));

        assertEquals(first, indexed.removeFirst());
        assertFalse(indexed.contains(first));
        assertTrue(indexed.contains(last));

        assertEquals(last, indexed.removeLast());
        assertFalse(indexed.contains(last));
        assertTrue(indexed.remove(middle));
        assertTrue(indexed.isEmpty());
        assertThrows(NoSuchElementException.class, indexed::removeFirst);
        assertThrows(NoSuchElementException.class, indexed::removeLast);
    }

    @Test
    void freeSquareMaskMatchesTheListSearch() {
        Random random = new Random(5);
        gnu.trove.list.array.TShortArrayList plain = new gnu.trove.list.array.TShortArrayList();
        FreeSquareList masked = new FreeSquareList();
        for (int step = 0; step < 40000; step++) {
            short v = (short) (random.nextInt(70) - 3);
            switch (random.nextInt(40)) {
                case 0 -> {
                    plain.resetQuick();
                    masked.resetQuick();
                }
                case 1 -> {
                    if (!plain.isEmpty()) {
                        int at = random.nextInt(plain.size());
                        assertEquals(plain.removeAt(at), masked.removeAt(at));
                    }
                }
                case 2 -> {
                    if (!plain.isEmpty()) {
                        int at = random.nextInt(plain.size());
                        plain.set(at, v);
                        masked.set(at, v);
                    }
                }
                case 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 -> {
                    boolean fresh = random.nextInt(30) != 0;
                    if (!fresh || (v >= 0 && v < 64 && !plain.contains(v))) {
                        plain.add(v);
                        masked.add(v);
                    }
                }
                case 13, 14, 15, 16, 17, 18, 19, 20 ->
                        assertEquals(plain.remove(v), masked.remove(v));
                default -> assertEquals(plain.contains(v), masked.contains(v));
            }
            assertEquals(plain.size(), masked.size());
        }
        for (short v = -3; v < 70; v++) {
            assertEquals(plain.contains(v), masked.contains(v));
        }
    }

    @Test
    void rebuildServesARepeatedCellScanFromMemory() {
        ArrayList<Object> scanned = new ArrayList<>();
        Object a = new Object();
        scanned.add(a);
        scanned.add(null);
        ArrayList<Object> out = new ArrayList<>();
        StormRegionScan.store("root", 3, -4, scanned);
        assertFalse(
                StormRegionScan.serve("root", 3, -4, out),
                "nothing is remembered outside a rebuild");
        StormRegionScan.begin();
        try {
            assertFalse(StormRegionScan.serve("root", 3, -4, out));
            StormRegionScan.store("root", 3, -4, scanned);
            scanned.clear();
            out.add(new Object());
            assertTrue(StormRegionScan.serve("root", 3, -4, out));
            assertEquals(java.util.Arrays.asList(a, null), out);
            assertFalse(StormRegionScan.serve("root", -4, 3, out));
        } finally {
            StormRegionScan.end();
        }
        assertFalse(StormRegionScan.serve("root", 3, -4, out));
    }
}
