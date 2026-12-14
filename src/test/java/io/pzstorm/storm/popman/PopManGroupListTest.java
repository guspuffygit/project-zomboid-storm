package io.pzstorm.storm.popman;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;

/**
 * Java 21 {@code ArrayList} implements {@code removeFirst}/{@code removeLast} without calling
 * {@code remove(int)}, so both need their own route to the {@code changed} flag.
 */
class PopManGroupListTest implements UnitTest {

    @Test
    void sequencedRemovalRaisesChanged() {
        PopManGroupList list = new PopManGroupList();
        list.add(null);
        list.add(null);
        list.changed = false;

        assertSame(null, list.removeFirst());
        assertTrue(list.changed);

        list.changed = false;
        assertSame(null, list.removeLast());
        assertTrue(list.changed);
    }

    @Test
    void sequencedRemovalFromAnEmptyListThrowsWithoutRaisingChanged() {
        PopManGroupList list = new PopManGroupList();

        assertThrows(NoSuchElementException.class, list::removeFirst);
        assertThrows(NoSuchElementException.class, list::removeLast);
        assertFalse(list.changed);
    }
}
