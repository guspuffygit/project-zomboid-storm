package io.pzstorm.storm.advice.client.regionbuildings;

import gnu.trove.TShortCollection;
import gnu.trove.function.TShortFunction;
import gnu.trove.list.array.TShortArrayList;
import java.util.Collection;

/**
 * A {@code TShortArrayList} that answers {@code contains} from a 64-bit mask.
 *
 * <p>{@code WorldRegionToMetaGrid.freeSquares} holds the unclaimed squares of one 8x8 chunk level
 * as indexes 0 to 63, and {@code getSpan} searches it once per square it steps over. The mask
 * tracks the list while it is only reset, appended to and removed from by value, which is all the
 * rebuild does. Any other edit, a duplicate or an index outside 0 to 63 sends {@code contains} back
 * to the vanilla search until the next reset.
 */
public final class FreeSquareList extends TShortArrayList {

    private long mask;
    private boolean exact = true;
    private boolean removingByValue;

    private void restart() {
        mask = 0L;
        exact = true;
    }

    @Override
    public boolean contains(short value) {
        if (!exact) {
            return super.contains(value);
        }
        return value >= 0 && value < 64 && (mask & (1L << value)) != 0L;
    }

    @Override
    public boolean add(short value) {
        if (value < 0 || value >= 64 || (mask & (1L << value)) != 0L) {
            exact = false;
        } else {
            mask |= 1L << value;
        }
        return super.add(value);
    }

    @Override
    public boolean remove(short value) {
        boolean removed;
        removingByValue = true;
        try {
            removed = super.remove(value);
        } finally {
            removingByValue = false;
        }
        if (removed && exact) {
            mask &= ~(1L << value);
        }
        return removed;
    }

    @Override
    public void remove(int offset, int length) {
        if (!removingByValue) {
            exact = false;
        }
        super.remove(offset, length);
    }

    @Override
    public void resetQuick() {
        super.resetQuick();
        restart();
    }

    @Override
    public void reset() {
        super.reset();
        restart();
    }

    @Override
    public void clear() {
        super.clear();
        restart();
    }

    @Override
    public void clear(int capacity) {
        super.clear(capacity);
        restart();
    }

    @Override
    public short removeAt(int offset) {
        exact = false;
        return super.removeAt(offset);
    }

    @Override
    public void add(short[] values, int offset, int length) {
        exact = false;
        super.add(values, offset, length);
    }

    @Override
    public void insert(int offset, short value) {
        exact = false;
        super.insert(offset, value);
    }

    @Override
    public void insert(int offset, short[] values, int valOffset, int length) {
        exact = false;
        super.insert(offset, values, valOffset, length);
    }

    @Override
    public short set(int offset, short value) {
        exact = false;
        return super.set(offset, value);
    }

    @Override
    public short replace(int offset, short value) {
        exact = false;
        return super.replace(offset, value);
    }

    @Override
    public void set(int offset, short[] values, int valOffset, int length) {
        exact = false;
        super.set(offset, values, valOffset, length);
    }

    @Override
    public void setQuick(int offset, short value) {
        exact = false;
        super.setQuick(offset, value);
    }

    @Override
    public boolean addAll(Collection<? extends Short> collection) {
        exact = false;
        return super.addAll(collection);
    }

    @Override
    public boolean addAll(TShortCollection collection) {
        exact = false;
        return super.addAll(collection);
    }

    @Override
    public boolean addAll(short[] array) {
        exact = false;
        return super.addAll(array);
    }

    @Override
    public boolean retainAll(Collection<?> collection) {
        exact = false;
        return super.retainAll(collection);
    }

    @Override
    public boolean retainAll(TShortCollection collection) {
        exact = false;
        return super.retainAll(collection);
    }

    @Override
    public boolean retainAll(short[] array) {
        exact = false;
        return super.retainAll(array);
    }

    @Override
    public boolean removeAll(Collection<?> collection) {
        exact = false;
        return super.removeAll(collection);
    }

    @Override
    public boolean removeAll(TShortCollection collection) {
        exact = false;
        return super.removeAll(collection);
    }

    @Override
    public boolean removeAll(short[] array) {
        exact = false;
        return super.removeAll(array);
    }

    @Override
    public void transformValues(TShortFunction function) {
        exact = false;
        super.transformValues(function);
    }

    @Override
    public void fill(short value) {
        exact = false;
        super.fill(value);
    }

    @Override
    public void fill(int fromIndex, int toIndex, short value) {
        exact = false;
        super.fill(fromIndex, toIndex, value);
    }
}
