package io.pzstorm.storm.metrics;

import io.prometheus.metrics.core.datapoints.CounterDataPoint;
import io.prometheus.metrics.core.metrics.Counter;
import io.prometheus.metrics.core.metrics.Histogram;

public final class AnimalSyncMetrics {

    private static final Histogram CALL_DURATION =
            Histogram.builder()
                    .name("pz_animal_sync_call_duration_seconds")
                    .help("Duration of AnimalSync advice invocations.")
                    .nativeOnly()
                    .register(StormPrometheus.registry());

    private static final Counter REQUESTS =
            Counter.builder()
                    .name("storm_animal_sync_requests_total")
                    .help(
                            "Animal ids clients asked the server to send in full. received = ids in"
                                    + " client request packets; answered = ids put in a reply; deferred"
                                    + " = ids past the per-packet cap kept for the next frame;"
                                    + " skipped_recent = ids answered to that client within the last"
                                    + " 1.5 s; skipped_gone = ids no longer in the animal map.")
                    .labelNames("outcome")
                    .register(StormPrometheus.registry());

    private static final Counter UPDATE_OVERFLOW =
            Counter.builder()
                    .name("storm_animal_sync_update_overflow_total")
                    .help(
                            "Animal updates due for a client but past the 150-per-packet cap in a"
                                    + " frame. They stay owed, and that client's next frames scan on from"
                                    + " the last update sent until each one is sent.")
                    .register(StormPrometheus.registry());

    private static final Histogram UPDATE_WAIT =
            Histogram.builder()
                    .name("storm_animal_sync_update_wait_seconds")
                    .help(
                            "Time from an animal update first missing the 150-per-packet cap to"
                                    + " the frame that sent it to the client.")
                    .nativeOnly()
                    .register(StormPrometheus.registry());

    private static final CounterDataPoint RECEIVED = REQUESTS.labelValues("received");
    private static final CounterDataPoint ANSWERED = REQUESTS.labelValues("answered");
    private static final CounterDataPoint DEFERRED = REQUESTS.labelValues("deferred");
    private static final CounterDataPoint SKIPPED_RECENT = REQUESTS.labelValues("skipped_recent");
    private static final CounterDataPoint SKIPPED_GONE = REQUESTS.labelValues("skipped_gone");

    private AnimalSyncMetrics() {}

    public static void recordNanos(long nanos) {
        CALL_DURATION.observe(nanos / 1e9);
    }

    public static void recordRequestsReceived(int count) {
        RECEIVED.inc(count);
    }

    public static void recordRequestBatch(int answered, int deferred, int recent, int gone) {
        ANSWERED.inc(answered);
        DEFERRED.inc(deferred);
        SKIPPED_RECENT.inc(recent);
        SKIPPED_GONE.inc(gone);
    }

    public static void recordUpdateOverflow(int count) {
        UPDATE_OVERFLOW.inc(count);
    }

    public static void recordUpdateWait(long millis) {
        UPDATE_WAIT.observe(millis / 1e3);
    }
}
