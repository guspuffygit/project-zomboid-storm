package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.metrics.AnimalSyncMetrics;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Keeps animal updates that miss the 150-per-packet cap for the client's next frame, and rotates
 * where each frame's scan starts, so no block of animals loses the cap every frame.
 *
 * <p>Vanilla {@code AnimalSynchronizationManager.sendUpdateToClient} walks the frame's animals in
 * {@code HashSet} order and sends at most 150 due updates to each client. The rest go to the
 * packet's pending set with their timers unreset. In 42.22.2 vanilla then calls itself with that
 * same set, which clears it at the top of the call, so the overflow is dropped. An animal that
 * ticks in the world is offered again next frame, but at the same place in the walk, so a block
 * late in hash order loses every frame. An animal offered only now and then, like a coop hen every
 * 3.5 s, is gone until its next offer, and loses again.
 *
 * <p>{@link #enter} runs before every call. On the overflow call it copies the overflow into the
 * client's carry set and moves the client's cursor to the first animal that lost. {@link #exit}
 * keeps the carry only when vanilla emptied the set, so a game version that serves the overflow
 * itself (42.23 passes a copy) gets no duplicates. On the client's next outer call, {@link #enter}
 * hands vanilla the frame's animals plus the carry, in ascending oid order from the cursor,
 * wrapping. A client with no overflow last frame keeps vanilla order and pays nothing. While the
 * client stays over the cap, every due animal gets its update within {@code 1 + ceil(due / 150)}
 * frames. Server main thread only, like the vanilla fields.
 */
public final class AnimalSyncFairScan {

    static final int MAX_PER_PACKET = 150;

    private static final Map<Object, Short> CURSORS = new WeakHashMap<>();
    private static final Map<Object, HashSet<Short>> CARRY = new WeakHashMap<>();
    private static final LinkedHashSet<Short> ROTATED = new LinkedHashSet<>();
    private static short[] sorted = new short[256];
    private static Object activeConnection;
    private static Short activeCursor;

    private AnimalSyncFairScan() {}

    /**
     * Enter advice of {@code sendUpdateToClient}. Returns the list vanilla should walk: the rotated
     * list on an outer call for a client with a cursor, the argument itself otherwise.
     */
    public static Object enter(Object receivedToSend, Object connection, Object toSendList) {
        if (connection == null || !(toSendList instanceof Collection<?> list)) {
            return toSendList;
        }
        try {
            if (toSendList == receivedToSend) {
                Short cursor = CURSORS.remove(connection);
                HashSet<Short> carry = CARRY.get(connection);
                activeConnection = connection;
                activeCursor = cursor;
                if (cursor == null) {
                    if (carry != null) {
                        carry.clear();
                    }
                    return toSendList;
                }
                rotate(cast(list), carry, cursor, ROTATED);
                if (carry != null) {
                    carry.clear();
                }
                return ROTATED;
            }
            if (connection == activeConnection && !list.isEmpty()) {
                Collection<Short> overflow = cast(list);
                CURSORS.put(connection, nextCursor(overflow, activeCursor));
                HashSet<Short> carry = CARRY.computeIfAbsent(connection, k -> new HashSet<>());
                if (carry.isEmpty()) {
                    AnimalSyncMetrics.recordUpdateOverflow(overflow.size());
                }
                carry.clear();
                carry.addAll(overflow);
            }
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-fair-scan", "AnimalSyncFairScan: rotating the update scan failed", t);
        }
        return toSendList;
    }

    /**
     * Exit advice of {@code sendUpdateToClient}. Drops the carry when vanilla left the overflow
     * call's list intact, because that call served the overflow itself.
     */
    public static void exit(Object receivedToSend, Object connection, Object toSendList) {
        if (connection == null
                || connection != activeConnection
                || toSendList == receivedToSend
                || toSendList == ROTATED
                || !(toSendList instanceof Collection<?> list)
                || list.isEmpty()) {
            return;
        }
        HashSet<Short> carry = CARRY.get(connection);
        if (carry != null) {
            carry.clear();
        }
    }

    /**
     * Fills {@code out} with {@code ids} and {@code extra} in ascending order, starting at {@code
     * cursor} and wrapping.
     */
    static void rotate(
            Collection<Short> ids,
            Collection<Short> extra,
            short cursor,
            LinkedHashSet<Short> out) {
        out.clear();
        int n = ids.size() + (extra == null ? 0 : extra.size());
        if (sorted.length < n) {
            sorted = new short[Math.max(n, sorted.length * 2)];
        }
        int i = 0;
        for (Short id : ids) {
            sorted[i++] = id;
        }
        if (extra != null) {
            for (Short id : extra) {
                sorted[i++] = id;
            }
        }
        Arrays.sort(sorted, 0, n);
        int start = Arrays.binarySearch(sorted, 0, n, cursor);
        if (start < 0) {
            start = -start - 1;
        }
        for (int k = 0; k < n; k++) {
            out.add(sorted[(start + k) % n]);
        }
    }

    /**
     * Returns the first id that lost the cap, walking up from {@code cursor} and wrapping: the
     * smallest overflow id at or above it, or the smallest overall.
     */
    static Short nextCursor(Collection<Short> overflow, Short cursor) {
        Short atOrAbove = null;
        Short lowest = null;
        for (Short id : overflow) {
            if (lowest == null || id < lowest) {
                lowest = id;
            }
            if (cursor != null && id >= cursor && (atOrAbove == null || id < atOrAbove)) {
                atOrAbove = id;
            }
        }
        return atOrAbove != null ? atOrAbove : lowest;
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object o) {
        return (T) o;
    }
}
