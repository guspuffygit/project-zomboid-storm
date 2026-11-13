package io.pzstorm.launcher;

import java.util.ArrayList;
import java.util.List;

/**
 * Times the launcher's pre-launch phases of one join and hands them to the game JVM, where Storm's
 * {@code io.pzstorm.storm.client.JoinTimeline} prints them in the same table as its own marks. Each
 * entry is the wall-clock time a phase finished, so a phase's cost is the gap to the entry before
 * it.
 */
final class JoinTiming {

    /** Keep in sync with Storm's {@code JoinTimeline.LAUNCHER_TIMELINE_PROPERTY}. */
    static final String TIMELINE_PROPERTY = "storm.join.launcherTimeline";

    private static final List<String> entries = new ArrayList<>();
    private static long lastMs;

    private JoinTiming() {}

    static synchronized void begin() {
        entries.clear();
        ProcessHandle.current()
                .info()
                .startInstant()
                .ifPresent(start -> entries.add("processStart:" + start.toEpochMilli()));
        lastMs = System.currentTimeMillis();
        entries.add("joinStart:" + lastMs);
    }

    /** No-op outside a join, so shared steps can mark unconditionally. */
    static synchronized void mark(String phase) {
        if (entries.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Log.info("Join timing: " + phase + " took " + (now - lastMs) + " ms");
        lastMs = now;
        entries.add(phase + ":" + now);
    }

    /** Null outside a join. Phase names carry no spaces, commas or colons. */
    static synchronized String encoded() {
        return entries.isEmpty() ? null : String.join(",", entries);
    }

    static synchronized void end() {
        entries.clear();
    }
}
