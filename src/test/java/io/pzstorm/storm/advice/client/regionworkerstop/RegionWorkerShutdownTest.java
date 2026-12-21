package io.pzstorm.storm.advice.client.regionworkerstop;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RegionWorkerShutdownTest implements UnitTest {

    @AfterEach
    void resetFlags() {
        RegionWorkerShutdown.stopping = false;
        RegionWorkerShutdown.clientWorld = false;
    }

    /** The worker raises its swap request after the stop began, which hangs vanilla forever. */
    @Test
    void awaitStopReleasesAWorkerThatAsksForASwapLate() throws Exception {
        AtomicBoolean swapRequest = new AtomicBoolean(false);
        CountDownLatch release = new CountDownLatch(1);
        Thread worker =
                new Thread(
                        () -> {
                            try {
                                release.await();
                                swapRequest.set(true);
                                while (swapRequest.get()) {
                                    Thread.sleep(5L);
                                }
                            } catch (InterruptedException ignored) {
                                // test worker ends either way
                            }
                        });
        worker.setDaemon(true);
        worker.start();
        Thread late =
                new Thread(
                        () -> {
                            try {
                                Thread.sleep(100L);
                            } catch (InterruptedException ignored) {
                                // release at once
                            }
                            release.countDown();
                        });
        late.setDaemon(true);
        late.start();

        assertTimeoutPreemptively(
                Duration.ofSeconds(10), () -> RegionWorkerShutdown.awaitStop(worker, swapRequest));

        assertFalse(worker.isAlive());
        assertTrue(RegionWorkerShutdown.stopping);
    }

    @Test
    void createClearsTheStoppingFlag() {
        RegionWorkerShutdown.stopping = true;
        RegionWorkerShutdown.onCreate();
        assertFalse(RegionWorkerShutdown.stopping);
    }
}
