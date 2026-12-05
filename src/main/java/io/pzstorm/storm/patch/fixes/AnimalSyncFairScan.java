package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.metrics.AnimalSyncMetrics;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Rotates where each frame's animal update scan starts for a client, so no block of animals loses
 * the 150-per-packet cap every frame.
 *
 * <p>Vanilla {@code AnimalSynchronizationManager.sendUpdateToClient} walks the frame's animals in
 * {@code HashSet} order and sends at most 150 due updates to each client. The rest go to the
 * packet's pending set, stay due, and lose again next frame, because the walk starts at the same
 * place. Next to a dense pen with moving animals, more than 150 are due every frame and the animals
 * late in hash order never reach that client.
 *
 * <p>{@link #enter} runs before every call. On the frame's outer call it hands vanilla the animals
 * in ascending oid order, starting at the client's cursor and wrapping. On the pending call that
 * vanilla makes after an overflow, it moves the cursor to the first animal that lost. A client with
 * no overflow last frame keeps vanilla order and pays nothing. While the client stays over the cap,
 * every due animal gets its update within {@code 1 + ceil(due / 150)} frames. Server main thread
 * only, like the vanilla fields.
 */
public final class AnimalSyncFairScan {

    static final int MAX_PER_PACKET = 150;

    private static final Map<Object, Short> CURSORS = new WeakHashMap<>();
    private static final LinkedHashSet<Short> ROTATED = new LinkedHashSet<>();
    private static short[] sorted = new short[256];
    private static Object activeConnection;
    private static Short activeCursor;

    private AnimalSyncFairScan() {}

    /**
     * Enter advice of {@code sendUpdateToClient}. Returns the list vanilla should walk: the rotated
     * copy on an outer call for a client with a cursor, the argument itself otherwise.
     */
    public static Object enter(Object receivedToSend, Object connection, Object toSendList) {
        if (connection == null || !(toSendList instanceof Collection<?> list)) {
            return toSendList;
        }
        try {
            if (toSendList == receivedToSend) {
                Short cursor = CURSORS.remove(connection);
                activeConnection = connection;
                activeCursor = cursor;
                if (cursor == null) {
                    return toSendList;
                }
                rotate(cast(list), cursor, ROTATED);
                return ROTATED;
            }
            if (connection == activeConnection && !list.isEmpty()) {
                Collection<Short> overflow = cast(list);
                CURSORS.put(connection, nextCursor(overflow, activeCursor));
                AnimalSyncMetrics.recordUpdateOverflow(overflow.size());
            }
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-fair-scan", "AnimalSyncFairScan: rotating the update scan failed", t);
        }
        return toSendList;
    }

    /** Fills {@code out} with {@code ids} in ascending order, starting at {@code cursor}. */
    static void rotate(Collection<Short> ids, short cursor, LinkedHashSet<Short> out) {
        out.clear();
        int n = ids.size();
        if (sorted.length < n) {
            sorted = new short[Math.max(n, sorted.length * 2)];
        }
        int i = 0;
        for (Short id : ids) {
            sorted[i++] = id;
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
