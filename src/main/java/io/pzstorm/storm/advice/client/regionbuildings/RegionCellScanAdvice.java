package io.pzstorm.storm.advice.client.regionbuildings;

import java.util.ArrayList;
import net.bytebuddy.asm.Advice;

/** Advice for {@code DataRoot.getIsoWorldRegionsInCell}. */
public class RegionCellScanAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.Argument(0) int cellX,
            @Advice.Argument(1) int cellY,
            @Advice.Argument(2) ArrayList worldRegions) {
        return StormRegionScan.serve(cellX, cellY, worldRegions);
    }

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Enter boolean served,
            @Advice.Argument(0) int cellX,
            @Advice.Argument(1) int cellY,
            @Advice.Argument(2) ArrayList worldRegions,
            @Advice.Return(readOnly = false) ArrayList result) {
        if (served) {
            result = worldRegions;
        } else {
            StormRegionScan.store(cellX, cellY, result);
        }
    }
}
