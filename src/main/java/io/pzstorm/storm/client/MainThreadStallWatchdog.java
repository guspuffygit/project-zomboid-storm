package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.HashSet;
import java.util.Set;
import zombie.GameWindow;
import zombie.core.opengl.RenderThread;
import zombie.debug.DebugLog;
import zombie.gameStates.GameState;
import zombie.iso.IsoCamera;

/**
 * Names the frame a frozen client is stuck in. {@code GameWindow.frameStep} bumps {@code
 * IsoCamera.frameState.frameCount} once per main-thread frame in every game state, so a count that
 * stops moving means the main thread is wedged inside one frame. A state change runs inside a
 * frame, which is where {@link ClientLoadingWatchdog} and {@link HitchMonitor} both stop looking.
 *
 * <p>A daemon thread reads the count every {@link #POLL_MS}. After {@link #STALL_AFTER_MS} without
 * a frame it dumps the main and render threads, every blocked thread, the owners of the locks they
 * wait on and the workers in {@link #JOINED_WORKER_NAMES}, and repeats every {@link
 * #STALL_REDUMP_MS} while the stall lasts. A long state change on a heavily modded client can trip
 * the dump, so the next frame logs how long the stall lasted. Lines go to Storm's log and to {@link
 * DebugLog}, which the launcher's "Send Logs" bundle ships.
 *
 * <p>The watchdog reads one public field and thread stacks. It takes no game locks, and every poll
 * is fenced. Registered by {@code StormLauncher} on client JVMs.
 */
public final class MainThreadStallWatchdog {

    static final long POLL_MS = 5_000L;

    static final long STALL_AFTER_MS = 30_000L;

    static final long STALL_REDUMP_MS = 60_000L;

    private static final int MAX_STACK_FRAMES = 40;

    private static final String TAG = "[StormStallWatchdog] ";

    static final String GAME_THREAD_NAME = "MainThread";

    /** Workers the main thread waits for without a lock, so no lock owner would name them. */
    static final Set<String> JOINED_WORKER_NAMES = Set.of("IsoRegionWorker");

    private static Thread watchdog;

    private MainThreadStallWatchdog() {}

    enum Action {
        NONE,
        DUMP,
        RESUMED
    }

    /** The stall clock. It arms on the first frame, so the boot before the game loop is exempt. */
    static final class Tracker {

        private boolean seeded;
        private boolean armed;
        private boolean stalled;
        private int lastFrame;
        private long lastFrameMs;
        private long lastDumpMs;
        private long resumedAfterMs;

        Action poll(int frameCount, long nowMs) {
            if (!seeded) {
                seeded = true;
                lastFrame = frameCount;
                lastFrameMs = nowMs;
                return Action.NONE;
            }
            if (frameCount != lastFrame) {
                boolean wasStalled = stalled;
                resumedAfterMs = nowMs - lastFrameMs;
                armed = true;
                stalled = false;
                lastFrame = frameCount;
                lastFrameMs = nowMs;
                return wasStalled ? Action.RESUMED : Action.NONE;
            }
            if (!armed || nowMs - lastFrameMs < STALL_AFTER_MS) {
                return Action.NONE;
            }
            if (stalled && nowMs - lastDumpMs < STALL_REDUMP_MS) {
                return Action.NONE;
            }
            stalled = true;
            lastDumpMs = nowMs;
            return Action.DUMP;
        }

        long stalledMs(long nowMs) {
            return nowMs - lastFrameMs;
        }

        long resumedAfterMs() {
            return resumedAfterMs;
        }
    }

    /** Idempotent; called reflectively by {@code StormLauncher} on client JVMs. */
    public static synchronized void start() {
        if (watchdog != null) {
            return;
        }
        watchdog = new Thread(MainThreadStallWatchdog::run, "StormStallWatchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        LOGGER.info("Main thread stall watchdog armed");
    }

    private static void run() {
        Tracker tracker = new Tracker();
        boolean warnedPollFailure = false;
        boolean gameLoopSeen = false;
        while (true) {
            sleep(POLL_MS);
            try {
                if (!gameLoopSeen) {
                    gameLoopSeen = gameLoopStarted(Thread.getAllStackTraces().keySet());
                    if (!gameLoopSeen) {
                        continue;
                    }
                }
                Thread gameThread = GameWindow.gameThread;
                if (gameThread == null || !gameThread.isAlive() || GameWindow.gameThreadExited) {
                    continue;
                }
                long now = System.currentTimeMillis();
                switch (tracker.poll(IsoCamera.frameState.frameCount, now)) {
                    case DUMP -> dumpStall(gameThread, tracker.stalledMs(now));
                    case RESUMED ->
                            emit(
                                    "main thread resumed after "
                                            + tracker.resumedAfterMs() / 1000L
                                            + "s, state="
                                            + stateName());
                    case NONE -> {}
                }
                warnedPollFailure = false;
            } catch (Throwable t) {
                if (!warnedPollFailure) {
                    warnedPollFailure = true;
                    LOGGER.warn("Main thread stall watchdog poll failed", t);
                }
            }
        }
    }

    /**
     * Touching a game class before the game does would run its static initializer on this thread.
     * Vanilla names its loop thread {@value #GAME_THREAD_NAME}, so that thread proves the classes
     * read here are already loaded.
     */
    static boolean gameLoopStarted(Iterable<Thread> threads) {
        for (Thread thread : threads) {
            if (GAME_THREAD_NAME.equals(thread.getName())) {
                return true;
            }
        }
        return false;
    }

    private static void dumpStall(Thread gameThread, long stalledMs) {
        emit(
                "STALL: main thread has run no frame for "
                        + stalledMs / 1000L
                        + "s, state="
                        + stateName());
        Thread renderThread = RenderThread.renderThread;
        try {
            emitWithLocks(gameThread, renderThread);
        } catch (Throwable t) {
            // java.management can be missing from a trimmed runtime
            emit("lock details unavailable: " + t);
            emitPlain(gameThread);
            if (renderThread != null && renderThread != gameThread) {
                emitPlain(renderThread);
            }
        }
        emit("STALL dump end");
    }

    private static void emitWithLocks(Thread gameThread, Thread renderThread) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        ThreadInfo[] infos = threads.dumpAllThreads(true, true, MAX_STACK_FRAMES);
        Set<Long> wanted = new HashSet<>();
        wanted.add(gameThread.threadId());
        if (renderThread != null) {
            wanted.add(renderThread.threadId());
        }
        long[] deadlocked = threads.findDeadlockedThreads();
        if (deadlocked != null) {
            emit("DEADLOCK between " + deadlocked.length + " threads");
            for (long id : deadlocked) {
                wanted.add(id);
            }
        }
        for (ThreadInfo info : infos) {
            if (info != null
                    && (info.getThreadState() == Thread.State.BLOCKED
                            || JOINED_WORKER_NAMES.contains(info.getThreadName()))) {
                wanted.add(info.getThreadId());
            }
        }
        for (ThreadInfo info : infos) {
            if (info != null && wanted.contains(info.getThreadId()) && info.getLockOwnerId() >= 0) {
                wanted.add(info.getLockOwnerId());
            }
        }
        for (ThreadInfo info : infos) {
            if (info != null && wanted.contains(info.getThreadId())) {
                emit(describe(info, info.getThreadId() == gameThread.threadId()));
            }
        }
    }

    static String describe(ThreadInfo info, boolean main) {
        StringBuilder text = new StringBuilder(info.getThreadName());
        if (main) {
            text.append(" (main)");
        }
        text.append(" [").append(info.getThreadState()).append(']');
        if (info.getLockName() != null) {
            text.append(" waiting on ").append(info.getLockName());
        }
        if (info.getLockOwnerName() != null) {
            text.append(" held by ").append(info.getLockOwnerName());
        }
        StackTraceElement[] stack = info.getStackTrace();
        MonitorInfo[] monitors = info.getLockedMonitors();
        for (int depth = 0; depth < stack.length; depth++) {
            text.append("\n    at ").append(stack[depth]);
            for (MonitorInfo monitor : monitors) {
                if (monitor.getLockedStackDepth() == depth) {
                    text.append("\n    - locked ").append(monitor);
                }
            }
        }
        return text.toString();
    }

    private static void emitPlain(Thread thread) {
        StringBuilder text =
                new StringBuilder(thread.getName())
                        .append(" [")
                        .append(thread.getState())
                        .append(']');
        StackTraceElement[] stack = thread.getStackTrace();
        for (int i = 0; i < Math.min(stack.length, MAX_STACK_FRAMES); i++) {
            text.append("\n    at ").append(stack[i]);
        }
        emit(text.toString());
    }

    private static String stateName() {
        try {
            GameState current = GameWindow.states.current;
            return current == null ? "none" : current.getClass().getSimpleName();
        } catch (Throwable t) {
            return "?";
        }
    }

    private static void emit(String message) {
        LOGGER.info(TAG + message);
        try {
            DebugLog.log(TAG + message);
        } catch (Throwable ignored) {
            // vanilla logger not ready or changed; the Storm log line above already landed
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
