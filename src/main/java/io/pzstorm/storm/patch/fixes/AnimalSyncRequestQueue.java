package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.metrics.AnimalSyncMetrics;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;

/**
 * Keeps a client's requests for animals it doesn't know until the server answers them.
 *
 * <p>A client that gets an update for an unknown animal asks the server for the whole animal.
 * Vanilla {@code AnimalSynchronizationManager} loses many of those requests next to a dense pen.
 * {@code setRequested} replaces the client's pending set, so a request packet that lands in the
 * same frame as an earlier one wipes the earlier one. {@code sendUpdateToClient} answers at most
 * 150 ids and then clears the whole set. The rest wait until the client sees each animal again and
 * asks again.
 *
 * <p>{@link #merge} adds each request packet to the pending set. {@link #takeBatch} runs before
 * each send and leaves at most 150 ids for vanilla to answer. It drops ids answered to the same
 * client within {@link #ANSWERED_WINDOW_MS}, because that reply is still on its way, and ids no
 * longer in the animal map. {@link #keepLeftover} puts the rest back after vanilla clears the set,
 * so the next frame answers them. Server main thread only, like the vanilla fields.
 *
 * <p>Runs only while {@code Storm.AnimalSyncFairness} is on. {@link #keepLeftover} acts only on
 * what {@link #takeBatch} held back in the same call, so it needs no check of its own.
 */
public final class AnimalSyncRequestQueue {

    static final int MAX_PER_PACKET = 150;
    static final long ANSWERED_WINDOW_MS = 1_500L;
    private static final long SWEEP_INTERVAL_MS = 10_000L;

    private static final HashMap<Long, HashMap<Short, Long>> ANSWERED = new HashMap<>();
    private static long lastSweep;

    private AnimalSyncRequestQueue() {}

    /** Forgets recent answers. Runs when {@code Storm.AnimalSyncFairness} goes off. Main thread. */
    static void reset() {
        ANSWERED.clear();
        lastSweep = 0L;
    }

    static final class Batch {
        final HashSet<Short> leftover = new HashSet<>();
        int answered;
        int recent;
        int gone;
    }

    /** Enter advice of {@code setRequested}. Returns true when it merged, so vanilla is skipped. */
    public static boolean merge(Object requestsRef, Object connectionRef, Object requestRef) {
        if (!(requestsRef instanceof HashMap<?, ?> requests)
                || !(connectionRef instanceof UdpConnection connection)
                || !(requestRef instanceof HashSet<?> request)
                || !AnimalFixOptions.syncFairness()) {
            return false;
        }
        try {
            mergeInto(cast(requests), connection.getConnectedGUID(), cast(request));
            AnimalSyncMetrics.recordRequestsReceived(request.size());
            return true;
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-request-merge", "AnimalSyncRequestQueue: merging a request failed", t);
            return false;
        }
    }

    /** Enter advice of {@code sendUpdateToClient}. Returns the ids held back, or null. */
    public static Object takeBatch(Object requestsRef, Object connectionRef) {
        if (!(requestsRef instanceof HashMap<?, ?> requests)
                || !(connectionRef instanceof UdpConnection connection)
                || !AnimalFixOptions.syncFairness()) {
            return null;
        }
        try {
            HashMap<Long, HashSet<Short>> byGuid = cast(requests);
            long now = System.currentTimeMillis();
            if (now - lastSweep >= SWEEP_INTERVAL_MS) {
                lastSweep = now;
                prune(byGuid, ANSWERED, connectedGuids(), now);
            }
            long guid = connection.getConnectedGUID();
            HashSet<Short> pending = byGuid.get(guid);
            if (pending == null || pending.isEmpty()) {
                return null;
            }
            AnimalInstanceManager manager = AnimalInstanceManager.getInstance();
            Batch batch =
                    trim(
                            pending,
                            ANSWERED.computeIfAbsent(guid, k -> new HashMap<>()),
                            now,
                            id -> manager.get(id) != null);
            AnimalSyncMetrics.recordRequestBatch(
                    batch.answered, batch.leftover.size(), batch.recent, batch.gone);
            return batch.leftover.isEmpty() ? null : batch.leftover;
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-request-batch", "AnimalSyncRequestQueue: trimming requests failed", t);
            return null;
        }
    }

    /** Exit advice of {@code sendUpdateToClient}. */
    public static void keepLeftover(Object requestsRef, Object connectionRef, Object leftoverRef) {
        if (!(leftoverRef instanceof HashSet<?> leftover)
                || !(requestsRef instanceof HashMap<?, ?> requests)
                || !(connectionRef instanceof UdpConnection connection)) {
            return;
        }
        try {
            mergeInto(cast(requests), connection.getConnectedGUID(), cast(leftover));
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-request-keep", "AnimalSyncRequestQueue: keeping requests failed", t);
        }
    }

    static void mergeInto(
            HashMap<Long, HashSet<Short>> requests, long guid, Collection<Short> request) {
        requests.computeIfAbsent(guid, k -> new HashSet<>()).addAll(request);
    }

    /** Leaves at most {@link #MAX_PER_PACKET} ids in {@code pending} and stamps them answered. */
    static Batch trim(
            HashSet<Short> pending,
            HashMap<Short, Long> answered,
            long now,
            Predicate<Short> exists) {
        Batch batch = new Batch();
        Iterator<Short> it = pending.iterator();
        while (it.hasNext()) {
            Short id = it.next();
            Long last = answered.get(id);
            if (last != null && now - last < ANSWERED_WINDOW_MS) {
                it.remove();
                batch.recent++;
            } else if (!exists.test(id)) {
                it.remove();
                batch.gone++;
            } else if (batch.answered < MAX_PER_PACKET) {
                answered.put(id, now);
                batch.answered++;
            } else {
                it.remove();
                batch.leftover.add(id);
            }
        }
        return batch;
    }

    /** Drops expired stamps and, when {@code connected} is known, every gone client's state. */
    static void prune(
            Map<Long, ?> requests,
            Map<Long, HashMap<Short, Long>> answered,
            Set<Long> connected,
            long now) {
        if (connected != null) {
            requests.keySet().retainAll(connected);
            answered.keySet().retainAll(connected);
        }
        Iterator<HashMap<Short, Long>> it = answered.values().iterator();
        while (it.hasNext()) {
            HashMap<Short, Long> stamps = it.next();
            stamps.values().removeIf(t -> now - t >= ANSWERED_WINDOW_MS);
            if (stamps.isEmpty()) {
                it.remove();
            }
        }
    }

    private static Set<Long> connectedGuids() {
        if (GameServer.udpEngine == null) {
            return null;
        }
        HashSet<Long> guids = new HashSet<>();
        for (UdpConnection connection : GameServer.udpEngine.connections) {
            if (connection != null) {
                guids.add(connection.getConnectedGUID());
            }
        }
        return guids;
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object value) {
        return (T) value;
    }
}
