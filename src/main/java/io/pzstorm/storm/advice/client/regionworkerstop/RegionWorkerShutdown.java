package io.pzstorm.storm.advice.client.regionworkerstop;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.util.concurrent.atomic.AtomicBoolean;
import zombie.network.GameClient;

/**
 * State and wait loop for stopping the client's {@code IsoRegionWorker} thread.
 *
 * <p>Vanilla clears {@code GameClient.client} before {@code IngameState.exit}, and the worker reads
 * that flag live. A batch still running then saves every region chunk to the client's save folder,
 * one file each, while {@code IsoRegionWorker.stop()} spins on the main thread. {@link
 * #clientWorld} remembers how the world was joined, so the hooks keep treating it as a client world
 * after the disconnect.
 */
public final class RegionWorkerShutdown {

    static final long JOIN_MS = 5L;

    static final long SLOW_STOP_MS = 1_000L;

    static final long REPORT_EVERY_MS = 10_000L;

    /** True while the current region worker belongs to a world joined as a multiplayer client. */
    public static volatile boolean clientWorld;

    /** True from the start of a client world's {@code stop()} until the next worker is created. */
    public static volatile boolean stopping;

    private RegionWorkerShutdown() {}

    public static void onCreate() {
        stopping = false;
        try {
            clientWorld = GameClient.client;
        } catch (Throwable t) {
            clientWorld = false;
            LOGGER.warn("Region worker shutdown hooks are off for this world", t);
        }
    }

    /**
     * Waits for the worker to end and clears its swap request on every pass. The worker can raise
     * the request after vanilla's single clear, and only the main thread, which is waiting here,
     * ever answers it.
     */
    public static void awaitStop(Thread worker, AtomicBoolean swapRequest) {
        long startMs = System.currentTimeMillis();
        long nextReportMs = startMs + REPORT_EVERY_MS;
        try {
            stopping = true;
            while (worker.isAlive()) {
                swapRequest.set(false);
                worker.join(JOIN_MS);
                long nowMs = System.currentTimeMillis();
                if (nowMs >= nextReportMs) {
                    nextReportMs = nowMs + REPORT_EVERY_MS;
                    LOGGER.warn(
                            "Region worker still running {} s after stop was asked",
                            (nowMs - startMs) / 1000L);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            LOGGER.warn("Region worker stop wait failed, vanilla wait takes over", t);
        }
        long tookMs = System.currentTimeMillis() - startMs;
        if (tookMs >= SLOW_STOP_MS) {
            LOGGER.info("Region worker stopped after {} ms", tookMs);
        }
    }
}
