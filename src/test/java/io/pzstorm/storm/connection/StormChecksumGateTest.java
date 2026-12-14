package io.pzstorm.storm.connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;
import zombie.core.raknet.UdpConnection.ChecksumState;

/**
 * Covers the outcome names {@link StormChecksumGate} reports for vanilla's player-connect gate. The
 * gate itself reads a live {@code UdpConnection}, so tests drive the pure classification.
 */
class StormChecksumGateTest implements UnitTest {

    private static final long STAMPED = 1_700_000_000_000L;

    @Test
    void doneStatePasses() {
        assertEquals(
                StormChecksumGate.PASSED,
                StormChecksumGate.classify(true, false, ChecksumState.Done, STAMPED));
    }

    @Test
    void optionOffOrBypassRoleNeverNeedsAChecksum() {
        for (ChecksumState state : ChecksumState.values()) {
            assertEquals(
                    StormChecksumGate.BYPASSED,
                    StormChecksumGate.classify(false, false, state, 0L));
            assertEquals(
                    StormChecksumGate.BYPASSED, StormChecksumGate.classify(true, true, state, 0L));
        }
    }

    @Test
    void unstampedConnectionNeverSentATotal() {
        assertEquals(
                StormChecksumGate.NO_TOTAL,
                StormChecksumGate.classify(true, false, ChecksumState.Init, 0L));
    }

    @Test
    void stampedConnectionWithoutDoneIsAMismatch() {
        assertEquals(
                StormChecksumGate.MISMATCH,
                StormChecksumGate.classify(true, false, ChecksumState.Different, STAMPED));
    }

    /** {@code AntiCheatChecksumUpdate} puts a 60 s old {@code Different} back to {@code Init}. */
    @Test
    void mismatchSurvivesTheAntiCheatResetToInit() {
        assertEquals(
                StormChecksumGate.MISMATCH,
                StormChecksumGate.classify(true, false, ChecksumState.Init, STAMPED));
    }

    @Test
    void onlyPassedAndBypassedSpawn() {
        assertTrue(StormChecksumGate.accepted(StormChecksumGate.PASSED));
        assertTrue(StormChecksumGate.accepted(StormChecksumGate.BYPASSED));
        assertFalse(StormChecksumGate.accepted(StormChecksumGate.NO_TOTAL));
        assertFalse(StormChecksumGate.accepted(StormChecksumGate.MISMATCH));
        assertFalse(StormChecksumGate.accepted("server busy"));
    }

    @Test
    void everyOutcomeHasAMetricSeries() {
        assertEquals(4, StormChecksumGate.OUTCOMES.length);
        for (ChecksumState state : ChecksumState.values()) {
            for (long stamp : new long[] {0L, STAMPED}) {
                String outcome = StormChecksumGate.classify(true, false, state, stamp);
                assertTrue(
                        java.util.Arrays.asList(StormChecksumGate.OUTCOMES).contains(outcome),
                        outcome + " must be listed in OUTCOMES");
            }
        }
    }

    @Test
    void ageNamesAConnectionThatWasNeverStamped() {
        assertEquals("never", StormChecksumGate.describeAge(0L, STAMPED));
        assertEquals("1500ms ago", StormChecksumGate.describeAge(STAMPED - 1500L, STAMPED));
    }
}
