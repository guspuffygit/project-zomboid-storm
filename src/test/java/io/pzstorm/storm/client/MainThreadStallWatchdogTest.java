package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.client.MainThreadStallWatchdog.Action;
import io.pzstorm.storm.client.MainThreadStallWatchdog.Tracker;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.List;
import org.junit.jupiter.api.Test;

class MainThreadStallWatchdogTest {

    private static final long STALL = MainThreadStallWatchdog.STALL_AFTER_MS;
    private static final long REDUMP = MainThreadStallWatchdog.STALL_REDUMP_MS;

    @Test
    void bootBeforeTheFirstFrameNeverCountsAsAStall() {
        Tracker tracker = new Tracker();

        assertEquals(Action.NONE, tracker.poll(0, 0L));
        assertEquals(Action.NONE, tracker.poll(0, STALL * 10));
    }

    @Test
    void movingFramesNeverDump() {
        Tracker tracker = new Tracker();

        for (int poll = 0; poll < 100; poll++) {
            assertEquals(Action.NONE, tracker.poll(poll, poll * STALL));
        }
    }

    @Test
    void stalledFrameDumpsOnceThenAtTheRedumpInterval() {
        Tracker tracker = new Tracker();
        tracker.poll(0, 0L);
        tracker.poll(1, 1_000L);

        assertEquals(Action.NONE, tracker.poll(1, 1_000L + STALL - 1));
        assertEquals(Action.DUMP, tracker.poll(1, 1_000L + STALL));
        assertEquals(STALL, tracker.stalledMs(1_000L + STALL));
        assertEquals(Action.NONE, tracker.poll(1, 1_000L + STALL + REDUMP - 1));
        assertEquals(Action.DUMP, tracker.poll(1, 1_000L + STALL + REDUMP));
    }

    @Test
    void firstFrameAfterAStallReportsHowLongItLasted() {
        Tracker tracker = new Tracker();
        tracker.poll(0, 0L);
        tracker.poll(1, 1_000L);
        tracker.poll(1, 1_000L + STALL);

        assertEquals(Action.RESUMED, tracker.poll(2, 1_000L + STALL + 5_000L));
        assertEquals(STALL + 5_000L, tracker.resumedAfterMs());
        assertEquals(Action.NONE, tracker.poll(3, 1_000L + STALL + 10_000L));
        assertEquals(Action.DUMP, tracker.poll(3, 1_000L + STALL + 10_000L + STALL));
    }

    @Test
    void describeNamesTheThreadItsStateAndItsFrames() {
        Thread current = Thread.currentThread();
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(current.threadId(), 40);

        String text = MainThreadStallWatchdog.describe(info, true);

        assertTrue(text.startsWith(current.getName() + " (main) [RUNNABLE]"), text);
        assertTrue(text.contains("\n    at "), text);
    }

    @Test
    void gameLoopCountsAsStartedOnlyOnceItsThreadExists() {
        Thread other = new Thread(() -> {}, "pool-1-thread-1");
        Thread game = new Thread(() -> {}, MainThreadStallWatchdog.GAME_THREAD_NAME);

        assertFalse(MainThreadStallWatchdog.gameLoopStarted(List.of(other)));
        assertTrue(MainThreadStallWatchdog.gameLoopStarted(List.of(other, game)));
    }

    @Test
    void regionWorkerIsAlwaysDumped() {
        assertTrue(MainThreadStallWatchdog.JOINED_WORKER_NAMES.contains("IsoRegionWorker"));
    }
}
