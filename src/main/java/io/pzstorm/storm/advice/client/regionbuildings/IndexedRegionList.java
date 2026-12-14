package io.pzstorm.storm.advice.client.regionbuildings;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.NoSuchElementException;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * An {@code ArrayList} whose {@code contains} and {@code remove(Object)} use a hash index.
 *
 * <p>{@code WorldRegionToMetaGrid.allWorldRegions} is searched once per region of every discarded
 * building. {@code remove(Object)} moves the last element into the freed slot, so the list does not
 * keep insertion order. The rebuild only walks the list to mark chunks dirty, which does not depend
 * on order. Every other mutator drops the index, and the next lookup rebuilds it.
 */
public final class IndexedRegionList<E> extends ArrayList<E> {

    private final HashMap<Object, Integer> index = new HashMap<>();
    private boolean stale;

    private HashMap<Object, Integer> index() {
        if (stale) {
            index.clear();
            for (int i = 0; i < size(); i++) {
                index.put(get(i), i);
            }
            stale = false;
        }
        return index;
    }

    @Override
    public boolean contains(Object o) {
        return index().containsKey(o);
    }

    @Override
    public boolean add(E e) {
        if (!stale) {
            index.put(e, size());
        }
        return super.add(e);
    }

    @Override
    public boolean remove(Object o) {
        Integer at = index().remove(o);
        if (at == null) {
            return false;
        }
        int last = size() - 1;
        E moved = super.remove(last);
        if (at != last) {
            super.set(at, moved);
            index.put(moved, at);
        }
        if (index.size() != size()) {
            stale = true;
        }
        return true;
    }

    @Override
    public void clear() {
        index.clear();
        stale = false;
        super.clear();
    }

    @Override
    public E set(int i, E e) {
        stale = true;
        return super.set(i, e);
    }

    @Override
    public void add(int i, E e) {
        stale = true;
        super.add(i, e);
    }

    @Override
    public E remove(int i) {
        stale = true;
        return super.remove(i);
    }

    @Override
    public E removeFirst() {
        if (isEmpty()) {
            throw new NoSuchElementException();
        }
        return remove(0);
    }

    @Override
    public E removeLast() {
        if (isEmpty()) {
            throw new NoSuchElementException();
        }
        return remove(size() - 1);
    }

    @Override
    public boolean addAll(Collection<? extends E> c) {
        stale = true;
        return super.addAll(c);
    }

    @Override
    public boolean addAll(int i, Collection<? extends E> c) {
        stale = true;
        return super.addAll(i, c);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        stale = true;
        return super.removeAll(c);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        stale = true;
        return super.retainAll(c);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        stale = true;
        return super.removeIf(filter);
    }

    @Override
    public void replaceAll(UnaryOperator<E> operator) {
        stale = true;
        super.replaceAll(operator);
    }

    @Override
    public void sort(Comparator<? super E> c) {
        stale = true;
        super.sort(c);
    }

    @Override
    protected void removeRange(int from, int to) {
        stale = true;
        super.removeRange(from, to);
    }
}
