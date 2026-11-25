package io.pzstorm.storm.advice.client.regionbuildings;

import net.bytebuddy.asm.Advice;

/** Advice for {@code WorldRegionToMetaGrid.clientProcessBuildings}. */
public class RegionRebuildScopeAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        StormRegionScan.begin();
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        StormRegionScan.end();
    }
}
