package io.pzstorm.storm.advice.client.regionworkerstop;

import net.bytebuddy.asm.Advice;

/**
 * Hook on {@code JobChunkUpdate.readChunksPacket} and {@code DataRoot.processDirtyChunks}. {@code
 * IsoRegions.reset} discards both data roots after the stop, so the work has no reader.
 */
public class RegionWorkSkipAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter() {
        return RegionWorkerShutdown.stopping;
    }
}
