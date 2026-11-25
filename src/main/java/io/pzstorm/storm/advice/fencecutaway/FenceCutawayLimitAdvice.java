package io.pzstorm.storm.advice.fencecutaway;

import net.bytebuddy.asm.Advice;

/**
 * Exit advice on {@code CutawayWall.shouldCutawayFence(IsoGridSquare, int)}.
 *
 * <p>Re-validate on each game update: the list in {@code FenceCutawayLimitPatch}.
 */
public class FenceCutawayLimitAdvice {

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Argument(0) Object square,
            @Advice.FieldValue("x1") int x1,
            @Advice.FieldValue("y1") int y1,
            @Advice.FieldValue("x2") int x2,
            @Advice.FieldValue("y2") int y2,
            @Advice.Return(readOnly = false) boolean cutaway) {
        if (cutaway && FenceCutawayLimit.active()) {
            cutaway = FenceCutawayLimit.within(square, x1, y1, x2, y2);
        }
    }
}
