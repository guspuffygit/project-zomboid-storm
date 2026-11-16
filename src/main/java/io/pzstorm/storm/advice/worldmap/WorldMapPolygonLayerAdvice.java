package io.pzstorm.storm.advice.worldmap;

import net.bytebuddy.asm.Advice;

/**
 * Brackets {@code WorldMapRenderer$Drawer.renderVisibleCells(WorldMapStyleLayer)} so polygon fills
 * of one style layer share a run. See {@link StormWorldMapPolygonBatch}.
 */
public class WorldMapPolygonLayerAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.Argument(0) Object styleLayer) {
        StormWorldMapPolygonBatch.begin(styleLayer);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        StormWorldMapPolygonBatch.end();
    }
}
