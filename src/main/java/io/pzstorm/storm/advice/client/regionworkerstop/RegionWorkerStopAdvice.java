package io.pzstorm.storm.advice.client.regionworkerstop;

import java.util.concurrent.atomic.AtomicBoolean;
import net.bytebuddy.asm.Advice;

/**
 * Hook on {@code IsoRegionWorker.stop()}. The worker is dead when vanilla's body starts, so its
 * spin loop ends at once.
 */
public class RegionWorkerStopAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(
            @Advice.FieldValue("thread") Thread thread,
            @Advice.FieldValue(value = "finished", readOnly = false) boolean finished,
            @Advice.FieldValue("isRequestingBufferSwap") AtomicBoolean swapRequest) {
        if (!RegionWorkerShutdown.clientWorld || thread == null) {
            return;
        }
        finished = true;
        RegionWorkerShutdown.awaitStop(thread, swapRequest);
    }
}
