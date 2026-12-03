package io.pzstorm.storm.advice.publicserverutil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.net.URI;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import zombie.network.ServerOptions;

class PublicServerListCallsTest implements UnitTest {

    private static final long INTERVAL = 600_000L;

    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void drain() throws Exception {
        release.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (PublicServerListCalls.isRunning() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertFalse(PublicServerListCalls.isRunning(), "a round outlived its test");
    }

    @Test
    void connectAddsAReadTimeoutBeforeConnecting() throws Exception {
        RecordingConnection connection = new RecordingConnection();

        PublicServerListCalls.connect(connection);

        assertTrue(connection.connected);
        assertEquals(PublicServerListCalls.READ_TIMEOUT_MS, connection.readTimeoutAtConnect);
    }

    @Test
    void connectKeepsAReadTimeoutTheCallerSet() throws Exception {
        RecordingConnection connection = new RecordingConnection();
        connection.setReadTimeout(1234);

        PublicServerListCalls.connect(connection);

        assertEquals(1234, connection.readTimeoutAtConnect);
    }

    @Test
    void changeOptionIsSkippedWhenTheValueIsUnchanged() {
        RecordingOptions options = new RecordingOptions();
        options.getOptionByName("PublicName").asConfigOption().parse("Storm Server");

        assertNull(
                PublicServerListCalls.changeOptionIfDifferent(
                        options, "PublicName", "Storm Server"));
        assertTrue(options.changed.isEmpty());
    }

    @Test
    void changeOptionRunsWhenSanitizingChangedTheValue() {
        RecordingOptions options = new RecordingOptions();
        options.getOptionByName("PublicName").asConfigOption().parse("PvP -- Hardcore");

        assertNotEquals(
                null,
                PublicServerListCalls.changeOptionIfDifferent(
                        options, "PublicName", "PvP  Hardcore"));
        assertEquals(List.of("PublicName=PvP  Hardcore"), options.changed);
    }

    @Test
    void notDueRunsTheVanillaBodyInline() {
        AtomicInteger runs = new AtomicInteger();

        assertFalse(
                PublicServerListCalls.offload(
                        System.currentTimeMillis(), INTERVAL, runs::incrementAndGet));
        assertEquals(0, runs.get());
        assertFalse(PublicServerListCalls.isRunning());
    }

    @Test
    void dueRoundRunsOnItsOwnThreadAndTheCallerReturnsAtOnce() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<Thread> roundThread = new AtomicReference<>();
        AtomicBoolean innerOffload = new AtomicBoolean(true);
        AtomicBoolean innerIsRound = new AtomicBoolean();

        boolean skipped =
                PublicServerListCalls.offload(
                        0L,
                        INTERVAL,
                        () -> {
                            roundThread.set(Thread.currentThread());
                            innerIsRound.set(PublicServerListCalls.isRoundThread());
                            innerOffload.set(PublicServerListCalls.offload(0L, INTERVAL, () -> {}));
                            started.countDown();
                            await(release);
                        });

        assertTrue(skipped, "the caller must skip the vanilla body");
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertNotEquals(Thread.currentThread(), roundThread.get());
        assertEquals(PublicServerListCalls.THREAD_NAME, roundThread.get().getName());
        assertTrue(roundThread.get().isDaemon());
        assertTrue(innerIsRound.get());
        assertFalse(innerOffload.get(), "the round itself runs the vanilla body");
        assertFalse(PublicServerListCalls.isRoundThread());
    }

    @Test
    void aSecondDueCallSkipsWhileARoundIsRunning() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger secondRuns = new AtomicInteger();
        PublicServerListCalls.offload(
                0L,
                INTERVAL,
                () -> {
                    started.countDown();
                    await(release);
                });
        assertTrue(started.await(5, TimeUnit.SECONDS));

        assertTrue(PublicServerListCalls.offload(0L, INTERVAL, secondRuns::incrementAndGet));

        release.countDown();
        drain();
        assertEquals(0, secondRuns.get());
    }

    @Test
    void aFailedRoundFreesTheNextOne() throws Exception {
        PublicServerListCalls.offload(
                0L,
                INTERVAL,
                () -> {
                    throw new IllegalStateException("boom");
                });
        drain();

        CountDownLatch ran = new CountDownLatch(1);
        assertTrue(PublicServerListCalls.offload(0L, INTERVAL, ran::countDown));
        assertTrue(ran.await(5, TimeUnit.SECONDS));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class RecordingConnection extends URLConnection {

        boolean connected;
        int readTimeoutAtConnect = -1;

        RecordingConnection() throws Exception {
            super(URI.create("https://example.invalid/").toURL());
        }

        @Override
        public void connect() {
            readTimeoutAtConnect = getReadTimeout();
            connected = true;
        }
    }

    private static final class RecordingOptions extends ServerOptions {

        final List<String> changed = new ArrayList<>();

        @Override
        public String changeOption(String key, String value) {
            changed.add(key + "=" + value);
            return "changed";
        }
    }
}
