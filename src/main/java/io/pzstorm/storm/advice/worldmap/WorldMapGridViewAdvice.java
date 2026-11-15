package io.pzstorm.storm.advice.worldmap;

import net.bytebuddy.asm.Advice;

/**
 * Brackets {@code WorldMapVisited.renderGrid(float, float, int, int, int, int, float, float)} with
 * the visible cell range the grid-line advice clamps to.
 */
public class WorldMapGridViewAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(
            @Advice.Argument(2) int minX,
            @Advice.Argument(3) int minY,
            @Advice.Argument(4) int maxX,
            @Advice.Argument(5) int maxY) {
        StormWorldMapGridClamp.begin(minX, minY, maxX, maxY);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        StormWorldMapGridClamp.end();
    }
}
