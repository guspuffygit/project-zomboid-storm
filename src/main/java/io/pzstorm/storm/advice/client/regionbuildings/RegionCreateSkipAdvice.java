package io.pzstorm.storm.advice.client.regionbuildings;

import net.bytebuddy.asm.Advice;

/** Advice for {@code WorldRegionToMetaGrid.createBuildingsFromRegions}. */
public class RegionCreateSkipAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter() {
        return StormRebuildSpread.skipCreate();
    }
}
