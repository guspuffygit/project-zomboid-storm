package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.metrics.AnimalSyncMetrics;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import zombie.core.raknet.UdpConnection;
import zombie.network.PacketTypes;
import zombie.network.packets.character.AnimalUpdatePacket;

/**
 * Makes sure an animal update that misses the 150-per-packet cap is sent in a following frame, and
 * rotates where each frame's scan starts, so no block of animals loses the cap every frame.
 *
 * <p>Vanilla {@code AnimalSynchronizationManager.sendUpdateToClient} walks the frame's animals in
 * {@code HashSet} order and sends at most 150 due updates to each client. An animal is due when its
 * extra-update flag is set or its {@code UpdateLimit.Check()} passes, and {@code Check()} moves the
 * timer on even for an animal that then loses the cap. The losers go to the packet's pending set.
 * In 42.22.2 vanilla then calls itself with that same set, which clears it at the top of the call,
 * so the overflow is dropped, and the losers' timers say they are not due for another 800-1000 ms.
 *
 * <p>On the overflow call, {@link #enter} sets the extra-update flag of every loser, which vanilla
 * keeps until the animal is sent, copies the losers into the client's carry set, and moves the
 * client's cursor past the last animal sent this frame. On the client's next outer call it hands
 * vanilla the frame's animals plus the carry, in ascending oid order from the cursor, wrapping. The
 * cursor sweeps the oid space and stays put through frames without overflow, so every owed animal
 * is sent within one sweep. A client without overflow last frame keeps vanilla order and pays
 * nothing. Server main thread only, like the vanilla fields.
 *
 * <p>Runs only while {@code Storm.AnimalSyncFairness} is on. With it off, {@link #enter} leaves
 * vanilla's list alone and sets no active client, so {@link #exit} does nothing.
 */
public final class AnimalSyncFairScan {

    static final int MAX_PER_PACKET = 150;

    private static final Map<Object, ClientState> STATES = new WeakHashMap<>();
    private static final LinkedHashSet<Short> ROTATED = new LinkedHashSet<>();
    private static short[] sorted = new short[256];
    private static Object activeConnection;
    private static ClientState activeState;
    private static boolean activeRotated;
    private static boolean overflowSeen;

    private AnimalSyncFairScan() {}

    /**
     * Forgets every client's carry, cursor and owed updates. Runs when {@code
     * Storm.AnimalSyncFairness} goes off. Main thread.
     */
    static void reset() {
        STATES.clear();
        ROTATED.clear();
        activeConnection = null;
        activeState = null;
        activeRotated = false;
        overflowSeen = false;
    }

    static final class ClientState {
        Short cursor;
        final HashSet<Short> carry = new HashSet<>();
        final HashMap<Short, Long> owedSince = new HashMap<>();
    }

    /**
     * Enter advice of {@code sendUpdateToClient}. Returns the list vanilla should walk: the rotated
     * list on an outer call for a client that overflowed last frame, the argument itself otherwise.
     */
    public static Object enter(
            Object receivedToSend,
            Object extraUpdate,
            Object connection,
            boolean isReliable,
            Object toSendList) {
        AnimalUpdatePacket packet =
                isOverflowCall(receivedToSend, connection, toSendList)
                        ? packet(connection, isReliable)
                        : null;
        return enter(
                receivedToSend,
                extraUpdate,
                connection,
                toSendList,
                packet == null ? null : packet.getPending(),
                packet == null ? null : packet.getUpdated(),
                System.currentTimeMillis());
    }

    /** Exit advice of {@code sendUpdateToClient}. */
    public static void exit(
            Object receivedToSend,
            Object extraUpdate,
            Object connection,
            boolean isReliable,
            Object toSendList) {
        AnimalUpdatePacket packet =
                isCalmOuterExit(receivedToSend, connection, toSendList)
                        ? packet(connection, isReliable)
                        : null;
        exit(
                receivedToSend,
                extraUpdate,
                connection,
                toSendList,
                packet == null ? null : packet.getUpdated(),
                System.currentTimeMillis());
    }

    static Object enter(
            Object receivedToSend,
            Object extraUpdate,
            Object connection,
            Object toSendList,
            Object packetPending,
            Object packetUpdated,
            long now) {
        if (connection == null
                || !(toSendList instanceof Collection<?> list)
                || !AnimalFixOptions.syncFairness()) {
            return toSendList;
        }
        try {
            if (toSendList == receivedToSend) {
                ClientState state = STATES.get(connection);
                activeConnection = connection;
                activeState = state;
                overflowSeen = false;
                activeRotated = state != null && !state.carry.isEmpty() && state.cursor != null;
                if (!activeRotated) {
                    return toSendList;
                }
                rotate(cast(list), state.carry, state.cursor, ROTATED);
                state.carry.clear();
                return ROTATED;
            }
            if (isOverflowCall(receivedToSend, connection, toSendList)) {
                overflowSeen = true;
                Collection<Short> overflow = cast(list);
                AnimalSyncMetrics.recordUpdateOverflow(overflow.size());
                if (toSendList != packetPending
                        || !(packetUpdated instanceof Collection<?> served)) {
                    return toSendList;
                }
                ClientState state = STATES.computeIfAbsent(connection, k -> new ClientState());
                activeState = state;
                state.cursor = nextCursor(cast(served), overflow, state.cursor, activeRotated);
                settleOwed(state, cast(served), overflow, extraUpdate, connection, now);
                state.carry.clear();
                state.carry.addAll(overflow);
                flags(extraUpdate, connection).addAll(overflow);
            }
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-fair-scan", "AnimalSyncFairScan: rotating the update scan failed", t);
        }
        return toSendList;
    }

    /**
     * On a frame without overflow, every owed animal still in range was sent, so this times them
     * and clears the flags of the rest.
     */
    static void exit(
            Object receivedToSend,
            Object extraUpdate,
            Object connection,
            Object toSendList,
            Object packetUpdated,
            long now) {
        if (!isCalmOuterExit(receivedToSend, connection, toSendList)) {
            return;
        }
        try {
            ClientState state = activeState;
            settleOwed(
                    state,
                    packetUpdated instanceof Collection<?> served ? cast(served) : List.of(),
                    List.of(),
                    extraUpdate,
                    connection,
                    now);
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-fair-scan-exit", "AnimalSyncFairScan: timing owed updates failed", t);
        }
    }

    private static boolean isOverflowCall(
            Object receivedToSend, Object connection, Object toSendList) {
        return connection != null
                && connection == activeConnection
                && !overflowSeen
                && toSendList != receivedToSend
                && toSendList != ROTATED
                && toSendList instanceof Collection<?> list
                && !list.isEmpty();
    }

    private static boolean isCalmOuterExit(
            Object receivedToSend, Object connection, Object toSendList) {
        return connection != null
                && connection == activeConnection
                && !overflowSeen
                && (toSendList == receivedToSend || toSendList == ROTATED)
                && activeState != null
                && !activeState.owedSince.isEmpty();
    }

    private static AnimalUpdatePacket packet(Object connection, boolean isReliable) {
        try {
            return (AnimalUpdatePacket)
                    ((UdpConnection) connection)
                            .getPacket(
                                    isReliable
                                            ? PacketTypes.PacketType.AnimalUpdateReliable
                                            : PacketTypes.PacketType.AnimalUpdateUnreliable);
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "sync-fair-scan-packet", "AnimalSyncFairScan: reading the packet failed", t);
            return null;
        }
    }

    private static HashSet<Short> flags(Object extraUpdate, Object connection) {
        Map<Object, HashSet<Short>> byConnection = cast(extraUpdate);
        return byConnection.computeIfAbsent(connection, k -> new HashSet<>());
    }

    /**
     * Times the owed updates sent this frame, starts the clock on new losers, and forgets owed
     * animals that were neither sent nor lost again, because they left the client's range.
     */
    private static void settleOwed(
            ClientState state,
            Collection<Short> served,
            Collection<Short> overflow,
            Object extraUpdate,
            Object connection,
            long now) {
        for (Short id : served) {
            Long since = state.owedSince.remove(id);
            if (since != null) {
                AnimalSyncMetrics.recordUpdateWait(now - since);
            }
        }
        Iterator<Short> it = state.owedSince.keySet().iterator();
        HashSet<Short> flags = null;
        while (it.hasNext()) {
            Short id = it.next();
            if (!overflow.contains(id)) {
                it.remove();
                if (flags == null) {
                    flags = flags(extraUpdate, connection);
                }
                flags.remove(id);
            }
        }
        for (Short id : overflow) {
            state.owedSince.putIfAbsent(id, now);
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
     * Returns where the next frame's scan starts. After a rotated walk that is just past the last
     * animal sent, so the next frame picks up where this one stopped; with nothing sent the cursor
     * stays. After a walk in vanilla order the sent animals say nothing about oid order, so an
     * existing cursor stays and a new one starts at the lowest loser.
     */
    static Short nextCursor(
            Collection<Short> served, Collection<Short> overflow, Short cursor, boolean rotated) {
        if (rotated && cursor != null) {
            int furthest = -1;
            for (Short id : served) {
                furthest = Math.max(furthest, (id - cursor) & 0xFFFF);
            }
            return furthest < 0 ? cursor : (short) (cursor + furthest + 1);
        }
        if (cursor != null) {
            return cursor;
        }
        Short lowest = null;
        for (Short id : overflow) {
            if (lowest == null || id < lowest) {
                lowest = id;
            }
        }
        return lowest;
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object o) {
        return (T) o;
    }
}
