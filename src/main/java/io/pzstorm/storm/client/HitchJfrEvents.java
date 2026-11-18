package io.pzstorm.storm.client;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingStream;
import org.jetbrains.annotations.Nullable;

/**
 * Streams the JVM events that stall a frame without showing up in a stack sample, and keeps the
 * last {@link #KEEP_NANOS} of them for {@link HitchMonitor}. Lives in its own class so a runtime
 * without the {@code jdk.jfr} module costs the monitor only this part.
 */
final class HitchJfrEvents {

    private static final long KEEP_NANOS = 60_000_000_000L;

    /** Waits on other threads are normal for pool threads, so only these two are kept. */
    private static final Set<String> FRAME_THREADS = Set.of("MainThread", "main");

    record Event(long startEpochNanos, long durationNanos, long padNanos, String text) {}

    private final ConcurrentLinkedDeque<Event> recent = new ConcurrentLinkedDeque<>();

    private HitchJfrEvents() {}

    static HitchJfrEvents start() {
        HitchJfrEvents events = new HitchJfrEvents();
        RecordingStream stream = new RecordingStream();
        stream.setMaxAge(Duration.ofSeconds(30));
        stream.setMaxSize(32L << 20);

        events.listen(stream, "jdk.GarbageCollection", null, false, "name", "cause");
        events.listen(stream, "jdk.GCPhasePause", Duration.ofMillis(2), false, "name");
        events.listen(stream, "jdk.ZAllocationStall", null, false, "type", "size");
        events.listen(stream, "jdk.ExecuteVMOperation", Duration.ofMillis(5), false, "operation");
        events.listen(
                stream,
                "jdk.JavaMonitorEnter",
                Duration.ofMillis(5),
                false,
                "monitorClass",
                "previousOwner");
        events.listen(stream, "jdk.JavaMonitorWait", Duration.ofMillis(20), true, "monitorClass");
        events.listen(stream, "jdk.ThreadPark", Duration.ofMillis(20), true, "parkedClass");
        events.listen(stream, "jdk.ThreadSleep", Duration.ofMillis(5), true);
        events.listen(stream, "jdk.FileRead", Duration.ofMillis(5), false, "path", "bytesRead");
        events.listen(stream, "jdk.FileWrite", Duration.ofMillis(5), false, "path", "bytesWritten");
        events.listen(stream, "jdk.Compilation", Duration.ofMillis(100), false, "method");

        stream.enable("jdk.CPULoad").withPeriod(Duration.ofSeconds(1));
        stream.onEvent(
                "jdk.CPULoad",
                event ->
                        events.add(
                                event,
                                1_000_000_000L,
                                String.format(
                                        Locale.ROOT,
                                        "CPULoad jvm=%.0f%% machine=%.0f%%",
                                        100
                                                * (event.getFloat("jvmUser")
                                                        + event.getFloat("jvmSystem")),
                                        100 * event.getFloat("machineTotal"))));
        stream.startAsync();
        return events;
    }

    private void listen(
            RecordingStream stream,
            String name,
            @Nullable Duration threshold,
            boolean frameThreadsOnly,
            String... fields) {
        var settings = stream.enable(name).withoutStackTrace();
        if (threshold != null) {
            settings.withThreshold(threshold);
        }
        String label = name.substring(name.indexOf('.') + 1);
        stream.onEvent(
                name,
                event -> {
                    String thread = threadName(event);
                    if (frameThreadsOnly && !FRAME_THREADS.contains(thread)) {
                        return;
                    }
                    StringBuilder text = new StringBuilder(label);
                    text.append(
                            String.format(
                                    Locale.ROOT, " %.1f ms", event.getDuration().toNanos() / 1e6));
                    if (!thread.isEmpty()) {
                        text.append(" thread=").append(thread);
                    }
                    for (String field : fields) {
                        if (event.hasField(field)) {
                            text.append(' ').append(field).append('=').append(value(event, field));
                        }
                    }
                    add(event, 0L, text.toString());
                });
    }

    private static String threadName(RecordedEvent event) {
        if (!event.hasField("eventThread")) {
            return "";
        }
        RecordedThread thread = event.getThread();
        String name = thread == null ? null : thread.getJavaName();
        return name == null ? "" : name;
    }

    private static String value(RecordedEvent event, String field) {
        Object value = event.getValue(field);
        if (value instanceof jdk.jfr.consumer.RecordedClass cls) {
            return cls.getName();
        }
        if (value instanceof RecordedThread thread) {
            return String.valueOf(thread.getJavaName());
        }
        if (value instanceof jdk.jfr.consumer.RecordedMethod method) {
            return method.getType().getName() + "." + method.getName();
        }
        return String.valueOf(value);
    }

    private void add(RecordedEvent event, long padNanos, String text) {
        Instant start = event.getStartTime();
        long startNanos = start.getEpochSecond() * 1_000_000_000L + start.getNano();
        recent.addLast(new Event(startNanos, event.getDuration().toNanos(), padNanos, text));
        Event oldest;
        while ((oldest = recent.peekFirst()) != null
                && oldest.startEpochNanos() < startNanos - KEEP_NANOS) {
            recent.pollFirst();
        }
    }

    List<Event> overlapping(long fromEpochNanos, long toEpochNanos, long padNanos) {
        List<Event> hits = new ArrayList<>();
        for (Event event : recent) {
            long pad = padNanos + event.padNanos();
            if (event.startEpochNanos() <= toEpochNanos + pad
                    && event.startEpochNanos() + event.durationNanos() >= fromEpochNanos - pad) {
                hits.add(event);
            }
        }
        hits.sort((a, b) -> Long.compare(a.startEpochNanos(), b.startEpochNanos()));
        return hits;
    }
}
