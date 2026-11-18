package io.pzstorm.storm.entity;

import java.util.WeakHashMap;

/**
 * Per-container send throttle for the rain-fill and petrol-evaporation sync in {@link
 * StormFluidContainerUpdate}.
 *
 * <p>Vanilla sends a container's full state once a second for as long as it rains, to every client
 * in range, including for a full collector whose amount no longer moves. Each packet makes the
 * client rebuild the object. This sends a changed amount at most every {@value #CHANGED_MS} ms and
 * an unchanged one every {@value #UNCHANGED_MS} ms, which still carries the slow clean-to-tainted
 * drift of a full collector. Player actions sync through their own paths and are not delayed.
 *
 * <p>Main-thread only, like the pass that calls it.
 */
final class RainCollectorSyncThrottle {

    static final long CHANGED_MS = 10_000L;
    static final long UNCHANGED_MS = 60_000L;

    private static final WeakHashMap<Object, State> STATES = new WeakHashMap<>();

    private RainCollectorSyncThrottle() {}

    /**
     * True when the container should sync now. {@code mutated} says this pass changed the fluid; a
     * container the throttle has never seen is only tracked once it mutates.
     */
    static boolean due(Object container, float amount, boolean mutated, long nowMs) {
        State state = STATES.get(container);
        if (state == null) {
            if (!mutated) {
                return false;
            }
            state = new State();
            // staggers containers so they do not all send on the same pass
            state.lastSyncMs =
                    nowMs - Math.floorMod(System.identityHashCode(container), CHANGED_MS);
            state.lastAmount = Float.NaN;
            STATES.put(container, state);
        }
        if (!isDue(nowMs - state.lastSyncMs, amount != state.lastAmount, mutated)) {
            return false;
        }
        state.lastSyncMs = nowMs;
        state.lastAmount = amount;
        return true;
    }

    static boolean isDue(long elapsedMs, boolean amountChanged, boolean mutated) {
        if (amountChanged) {
            return elapsedMs >= CHANGED_MS;
        }
        return mutated && elapsedMs >= UNCHANGED_MS;
    }

    private static final class State {
        long lastSyncMs;
        float lastAmount;
    }
}
