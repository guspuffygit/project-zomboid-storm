package io.pzstorm.storm.advice.client.regionworkerstop;

import net.bytebuddy.asm.Advice;

/** Hook on {@code IsoRegionWorker.create()}. */
public class RegionWorkerCreateAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        RegionWorkerShutdown.onCreate();
    }
}
