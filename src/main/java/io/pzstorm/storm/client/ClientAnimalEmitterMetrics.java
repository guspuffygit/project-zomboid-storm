package io.pzstorm.storm.client;

import io.prometheus.metrics.core.metrics.CounterWithCallback;
import io.prometheus.metrics.core.metrics.GaugeWithCallback;
import io.pzstorm.storm.metrics.StormPrometheus;

/** Exposes {@link AnimalEmitterSweep}'s counts on a client launched with a Prometheus port. */
public final class ClientAnimalEmitterMetrics {

    @SuppressWarnings("unused")
    private static final CounterWithCallback MOVES =
            CounterWithCallback.builder()
                    .name("storm_client_animal_emitters_total")
                    .help(
                            "Animal sound emitters the client sweep took out of"
                                    + " SoundManager.emitters (released) or put back when the"
                                    + " animal returned to the cell (restored).")
                    .labelNames("op")
                    .callback(
                            callback -> {
                                callback.call((double) AnimalEmitterSweep.released, "released");
                                callback.call((double) AnimalEmitterSweep.restored, "restored");
                            })
                    .register(StormPrometheus.registry());

    @SuppressWarnings("unused")
    private static final GaugeWithCallback PARKED =
            GaugeWithCallback.builder()
                    .name("storm_client_animal_emitters_parked")
                    .help(
                            "Released animal emitters whose animal is still reachable, as of the"
                                    + " last sweep.")
                    .callback(callback -> callback.call(AnimalEmitterSweep.parked))
                    .register(StormPrometheus.registry());

    private ClientAnimalEmitterMetrics() {}
}
