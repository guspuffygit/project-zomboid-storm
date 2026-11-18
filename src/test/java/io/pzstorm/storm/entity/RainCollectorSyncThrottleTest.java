package io.pzstorm.storm.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RainCollectorSyncThrottleTest {

    private static final long T0 = 1_000_000L;

    /** First sync lands within one changed-amount window, wherever the stagger put it. */
    private static long firstSync(Object container, float amount) {
        for (long t = T0; t <= T0 + RainCollectorSyncThrottle.CHANGED_MS; t += 500) {
            if (RainCollectorSyncThrottle.due(container, amount, true, t)) {
                return t;
            }
        }
        throw new AssertionError("no sync within the first window");
    }

    @Test
    void untrackedContainerThatDidNotMutateNeverSyncs() {
        assertFalse(RainCollectorSyncThrottle.due(new Object(), 5f, false, T0));
    }

    @Test
    void fillingContainerSyncsOncePerWindow() {
        Object c = new Object();
        long first = firstSync(c, 1f);
        assertFalse(RainCollectorSyncThrottle.due(c, 2f, true, first + 500));
        assertFalse(
                RainCollectorSyncThrottle.due(
                        c, 3f, true, first + RainCollectorSyncThrottle.CHANGED_MS - 1));
        assertTrue(
                RainCollectorSyncThrottle.due(
                        c, 4f, true, first + RainCollectorSyncThrottle.CHANGED_MS));
    }

    @Test
    void lastFillBeforeRainStopsStillReachesClients() {
        Object c = new Object();
        long first = firstSync(c, 1f);
        assertFalse(RainCollectorSyncThrottle.due(c, 2f, true, first + 500));
        assertTrue(
                RainCollectorSyncThrottle.due(
                        c, 2f, false, first + RainCollectorSyncThrottle.CHANGED_MS));
        assertFalse(
                RainCollectorSyncThrottle.due(
                        c, 2f, false, first + 10 * RainCollectorSyncThrottle.UNCHANGED_MS));
    }

    @Test
    void fullContainerInRainSyncsOnTheSlowWindow() {
        Object c = new Object();
        long first = firstSync(c, 100f);
        assertFalse(
                RainCollectorSyncThrottle.due(
                        c, 100f, true, first + RainCollectorSyncThrottle.CHANGED_MS));
        assertTrue(
                RainCollectorSyncThrottle.due(
                        c, 100f, true, first + RainCollectorSyncThrottle.UNCHANGED_MS));
    }
}
