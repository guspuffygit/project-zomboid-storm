package io.pzstorm.storm.advice.client.microphoneguard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.jna.pulse.PulseSources;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class MicrophoneGuardTest implements UnitTest {

    private static final PulseSources GOOD =
            new PulseSources("mic", List.of("speakers.monitor", "mic"));

    private static final PulseSources MISSING =
            new PulseSources("mic", List.of("speakers.monitor"));

    @Test
    void listedDefaultIsNotMissing() {
        assertFalse(GOOD.isDefaultMissing());
    }

    @Test
    void unlistedDefaultIsMissing() {
        assertTrue(MISSING.isDefaultMissing());
        assertTrue(new PulseSources("@DEFAULT_SOURCE@", List.of("mic")).isDefaultMissing());
        assertTrue(new PulseSources("mic", List.of()).isDefaultMissing());
    }

    @Test
    void serverWithoutDefaultIsNotMissing() {
        assertFalse(new PulseSources(null, List.of()).isDefaultMissing());
        assertFalse(new PulseSources("", List.of("mic")).isDefaultMissing());
    }

    @Test
    void blocksWhenDefaultWasMissingBeforeAudioStart() {
        MicrophoneGuard guard = new MicrophoneGuard(answers(MISSING, GOOD));
        guard.check();
        assertTrue(guard.decide());
    }

    @Test
    void blocksWhenDefaultVanishedAfterAudioStart() {
        MicrophoneGuard guard = new MicrophoneGuard(answers(GOOD, MISSING));
        guard.check();
        assertTrue(guard.decide());
    }

    @Test
    void decisionHoldsForTheProcess() {
        AtomicInteger calls = new AtomicInteger();
        MicrophoneGuard guard =
                new MicrophoneGuard(
                        () -> {
                            calls.incrementAndGet();
                            return GOOD;
                        });
        guard.check();
        assertFalse(guard.decide());
        assertFalse(guard.decide());
        assertEquals(2, calls.get());
    }

    @Test
    void unreachableAudioServerLeavesRecordingVanilla() {
        MicrophoneGuard guard =
                new MicrophoneGuard(
                        () -> {
                            throw new UnsatisfiedLinkError("libpulse.so.0");
                        });
        guard.check();
        assertFalse(guard.decide());
    }

    private static Supplier<PulseSources> answers(PulseSources... answers) {
        AtomicInteger next = new AtomicInteger();
        return () -> answers[next.getAndIncrement()];
    }
}
