package io.pzstorm.storm.advice.client.regionbuildings;

import net.bytebuddy.asm.Advice;

/**
 * Advice for {@code WorldRegionToMetaGrid.isAdjacentToOrOverlappingAPredefinedBuilding} and {@code
 * combineBuildingLevels}. A skipped map-building test answers false.
 */
public class RegionPreparedSkipAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter() {
        return StormRebuildSpread.finishing();
    }
}
