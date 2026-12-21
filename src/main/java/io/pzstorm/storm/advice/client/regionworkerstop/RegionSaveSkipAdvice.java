package io.pzstorm.storm.advice.client.regionworkerstop;

import net.bytebuddy.asm.Advice;

/** Hook on {@code JobApplyChanges.isSaveToDisk()}. A client world never saves region data. */
public class RegionSaveSkipAdvice {

    @Advice.OnMethodExit
    public static void onExit(@Advice.Return(readOnly = false) boolean saveToDisk) {
        if (RegionWorkerShutdown.clientWorld) {
            saveToDisk = false;
        }
    }
}
