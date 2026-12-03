package io.pzstorm.storm.advice.publicserverutil;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.io.IOException;
import java.net.URLConnection;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import zombie.network.ServerOptions;
import zombie.util.PublicServerUtil;

/**
 * Call-site replacements and the worker hand-off for {@code PublicServerUtilOffMainThreadPatch}.
 *
 * <p>A round is one due {@code PublicServerUtil.update()}: the {@code serverVar.php} fetch in
 * {@code init()} plus the {@code write.php} registration. Rounds run on their own daemon thread, at
 * most one at a time, so the server main thread never waits on PZ.com.
 */
public final class PublicServerListCalls {

    public static final int READ_TIMEOUT_MS = 5000;
    public static final String THREAD_NAME = "Storm-PublicServerList";

    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static volatile Thread round;
    private static volatile boolean disabled;

    private PublicServerListCalls() {}

    public static void connect(URLConnection connection) throws IOException {
        if (connection.getReadTimeout() == 0) {
            connection.setReadTimeout(READ_TIMEOUT_MS);
        }
        connection.connect();
    }

    public static String changeOptionIfDifferent(ServerOptions options, String key, String value) {
        if (Objects.equals(options.getOption(key), value)) {
            return null;
        }
        return options.changeOption(key, value);
    }

    /**
     * @return {@code true} when the caller must skip the vanilla {@code update()} body
     */
    public static boolean offloadUpdate(long lastUpdateMillis, long intervalMillis) {
        return offload(lastUpdateMillis, intervalMillis, PublicServerUtil::update);
    }

    public static boolean isRoundThread() {
        return Thread.currentThread() == round;
    }

    static boolean offload(long lastUpdateMillis, long intervalMillis, Runnable body) {
        if (disabled || isRoundThread()) {
            return false;
        }
        if (System.currentTimeMillis() - lastUpdateMillis <= intervalMillis) {
            return false;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            return true;
        }
        try {
            Thread thread = new Thread(() -> runRound(body), THREAD_NAME);
            thread.setDaemon(true);
            round = thread;
            thread.start();
            return true;
        } catch (Throwable t) {
            round = null;
            RUNNING.set(false);
            disabled = true;
            LOGGER.error(
                    "Storm: could not start the public server list thread; PublicServerUtil.update"
                            + " runs on the main thread for the rest of the run",
                    t);
            return false;
        }
    }

    private static void runRound(Runnable body) {
        try {
            body.run();
        } catch (Throwable t) {
            LOGGER.warn("Storm: public server list round failed", t);
        } finally {
            round = null;
            RUNNING.set(false);
        }
    }

    static boolean isRunning() {
        return RUNNING.get();
    }
}
