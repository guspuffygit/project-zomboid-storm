package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.client.StormChecksumGuard.TotalReply;
import io.pzstorm.storm.connection.StormChecksumGate;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * The guard's entry points read game statics that only exist in a running client, so tests cover
 * the decision it makes from the server's answer and the decoding of the totals reply.
 */
class StormChecksumGuardTest {

    private static final TotalReply ALL_OK = new TotalReply(true, true, true);
    private static final TotalReply LUA_DIFFERS = new TotalReply(false, true, true);

    private static final Supplier<TotalReply> NO_RESEND =
            () -> {
                throw new AssertionError("must not resend");
            };

    @Test
    void acceptedOutcomesProceedEvenAfterAGroupWalk() {
        assertNull(
                StormChecksumGuard.decide(StormChecksumGate.PASSED, true, false, null, NO_RESEND));
        assertNull(
                StormChecksumGuard.decide(
                        StormChecksumGate.BYPASSED, false, false, null, NO_RESEND));
    }

    @Test
    void serverMismatchFailsAClientThatReportedSuccess() {
        String message =
                StormChecksumGuard.decide(
                        StormChecksumGate.MISMATCH, false, false, LUA_DIFFERS, NO_RESEND);

        assertNotNull(message);
        assertTrue(message.startsWith(StormChecksumGuard.REFUSAL_HEAD + " (Lua files)"));
        assertTrue(message.contains("invalid-checksum"));
    }

    @Test
    void withoutAnAnswerOnlyAGroupWalkFails() {
        assertNull(StormChecksumGuard.decide(null, false, false, null, NO_RESEND));
        assertNotNull(StormChecksumGuard.decide(null, true, false, null, NO_RESEND));
    }

    @Test
    void missingTotalIsResentOnce() {
        int[] sends = new int[1];
        Supplier<TotalReply> accepted =
                () -> {
                    sends[0]++;
                    return ALL_OK;
                };

        assertNull(
                StormChecksumGuard.decide(
                        StormChecksumGate.NO_TOTAL, false, false, null, accepted));
        assertEquals(1, sends[0]);
    }

    @Test
    void resendThatTheServerRejectsFailsWithTheKindsItNamed() {
        String message =
                StormChecksumGuard.decide(
                        StormChecksumGate.NO_TOTAL,
                        false,
                        false,
                        null,
                        () -> new TotalReply(true, false, false));

        assertNotNull(message);
        assertTrue(message.contains("(script, animation files)"));
    }

    @Test
    void resendWithoutAnAnswerFailsSoft() {
        assertNull(
                StormChecksumGuard.decide(
                        StormChecksumGate.NO_TOTAL, false, false, null, () -> null));
    }

    @Test
    void unknownOutcomeFromANewerServerProceeds() {
        assertNull(StormChecksumGuard.decide("something-new", true, false, null, NO_RESEND));
    }

    @Test
    void fastPathJoinGetsTheQuickJoinMessage() {
        String message =
                StormChecksumGuard.decide(
                        StormChecksumGate.MISMATCH, false, true, LUA_DIFFERS, NO_RESEND);

        assertNotNull(message);
        assertTrue(message.contains("quick join"));
        assertFalse(message.contains("resubscribe"));
    }

    @Test
    void messagesAreNotMistakenForAFileKick() {
        assertNull(StormChecksumKickNotice.parse(StormChecksumGuard.mismatchMessage(null, false)));
        assertNull(StormChecksumKickNotice.parse(StormChecksumGuard.fastPathMessage(null)));
    }

    @Test
    void messageWithoutTotalsNamesNoKind() {
        assertTrue(
                StormChecksumGuard.mismatchMessage(null, false)
                        .startsWith(StormChecksumGuard.REFUSAL_HEAD + "."));
        assertTrue(
                StormChecksumGuard.mismatchMessage(ALL_OK, false)
                        .startsWith(StormChecksumGuard.REFUSAL_HEAD + "."));
    }

    @Test
    void decodeReadsTheTotalsReply() {
        assertEquals(new TotalReply(true, false, true), TotalReply.decode(bytes(0, 1, 1, 0, 1)));
        assertTrue(TotalReply.decode(bytes(0, 1, 1, 1, 1)).accepted());
    }

    @Test
    void decodeIgnoresEveryOtherPacketAndShortReplies() {
        assertNull(TotalReply.decode(bytes(0, 2, 0, 0, 1)));
        assertNull(TotalReply.decode(bytes(0, 4, 0, 3, 'e', 'r', 'r')));
        assertNull(TotalReply.decode(bytes(0, 1, 1, 1)));
        assertNull(TotalReply.decode(null));
    }

    @Test
    void differingListsEachRejectedKind() {
        assertEquals("Lua files", LUA_DIFFERS.differing());
        assertEquals(
                "Lua, script, animation files", new TotalReply(false, false, false).differing());
    }

    @Test
    void markerNeverCollidesWithAGroupIndex() {
        assertTrue(StormChecksumGuard.NO_GROUP_WALK < 0);
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }
}
