package io.pzstorm.storm.advice.client.mainthread;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Answers {@code ZLogger.checkSizeUnsafe} with a file length a worker thread read, so a log write
 * on the game thread never waits on the file system. The length is at most {@link #REFRESH_NANOS}
 * old, which only delays the 10 MB log rollover by that long.
 */
public final class StormLogSize {

    static final long REFRESH_NANOS = 2_000_000_000L;
    static final long ROLLOVER_KB = 10000L;

    private static final ConcurrentHashMap<String, Entry> SIZES = new ConcurrentHashMap<>();
    private static volatile boolean broken;
    private static volatile long statsSkipped;

    private StormLogSize() {}

    public static long length(File file) {
        if (broken) {
            return file.length();
        }
        try {
            Entry entry = SIZES.computeIfAbsent(file.getPath(), key -> new Entry());
            long now = System.nanoTime();
            if (now - entry.checked >= REFRESH_NANOS && entry.pending.compareAndSet(false, true)) {
                entry.checked = now;
                int epoch = entry.epoch;
                StormWorker.run(() -> refresh(entry, file, epoch));
            }
            statsSkipped++;
            long length = entry.length;
            if (length / 1024L > ROLLOVER_KB) {

                // The caller truncates the file now, so a stat already in flight is stale.
                entry.epoch++;
                entry.length = 0L;
            }
            return length;
        } catch (Throwable t) {
            broken = true;
            return file.length();
        }
    }

    private static void refresh(Entry entry, File file, int epoch) {
        try {
            long length = file.length();
            if (entry.epoch == epoch) {
                entry.length = length;
            }
        } finally {
            entry.pending.set(false);
        }
    }

    public static String stats() {
        return "files=" + SIZES.size() + " statsSkipped=" + statsSkipped + " broken=" + broken;
    }

    private static final class Entry {
        final AtomicBoolean pending = new AtomicBoolean();
        volatile long length;
        volatile long checked = System.nanoTime() - REFRESH_NANOS;
        volatile int epoch;
    }
}
