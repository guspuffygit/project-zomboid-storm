package io.pzstorm.storm.advice.worldmap;

import gnu.trove.list.array.TIntArrayList;
import net.bytebuddy.asm.Advice;
import zombie.worldMap.WorldMapRenderer;

/**
 * Skips {@code WorldMapRenderer$Drawer.filterFeatures()} while {@link StormWorldMapFilterKeep}
 * finds the inputs of the drawer's last filter unchanged.
 */
public class WorldMapFilterKeepAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.This WorldMapRenderer.Drawer drawer,
            @Advice.FieldValue("rasterizeXy") TIntArrayList rasterizeXy,
            @Advice.FieldValue("rasterizeXyInts") int[] rasterizeXyInts) {
        return StormWorldMapFilterKeep.keep(drawer, rasterizeXy, rasterizeXyInts);
    }
}
