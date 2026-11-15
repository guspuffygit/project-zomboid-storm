package io.pzstorm.storm.advice.worldmap;

import net.bytebuddy.asm.Advice;

/**
 * Enter advice for {@code WorldMapVisited.renderGridLinesVertical}, which draws one line from
 * {@code minY} to {@code maxY} at every {@code mult} step of {@code [minX, maxX)}. Skips the body
 * when the lines have no length and narrows the step range to the visible cells otherwise.
 */
public class WorldMapGridLinesVerticalAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.Argument(value = 2, readOnly = false) int minX,
            @Advice.Argument(3) int minY,
            @Advice.Argument(value = 4, readOnly = false) int maxX,
            @Advice.Argument(5) int maxY,
            @Advice.Argument(7) int mult) {
        if (!StormWorldMapGridClamp.active()) {
            return false;
        }
        if (StormWorldMapGridClamp.emptySpan(minY, maxY)) {
            return true;
        }
        minX = StormWorldMapGridClamp.startX(minX, mult);
        maxX = StormWorldMapGridClamp.endX(maxX);
        return StormWorldMapGridClamp.emptyRange(minX, maxX);
    }
}
