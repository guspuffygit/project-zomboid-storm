package io.pzstorm.storm.advice.worldmap;

import net.bytebuddy.asm.Advice;

/**
 * Enter advice for {@code WorldMapVisited.renderGridLinesHorizontal}, which draws one line from
 * {@code minX} to {@code maxX} at every {@code mult} step of {@code [minY, maxY)}. Skips the body
 * when the lines have no length and narrows the step range to the visible cells otherwise.
 */
public class WorldMapGridLinesHorizontalAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.Argument(2) int minX,
            @Advice.Argument(value = 3, readOnly = false) int minY,
            @Advice.Argument(4) int maxX,
            @Advice.Argument(value = 5, readOnly = false) int maxY,
            @Advice.Argument(7) int mult) {
        if (!StormWorldMapGridClamp.active()) {
            return false;
        }
        if (StormWorldMapGridClamp.emptySpan(minX, maxX)) {
            return true;
        }
        minY = StormWorldMapGridClamp.startY(minY, mult);
        maxY = StormWorldMapGridClamp.endY(maxY);
        return StormWorldMapGridClamp.emptyRange(minY, maxY);
    }
}
