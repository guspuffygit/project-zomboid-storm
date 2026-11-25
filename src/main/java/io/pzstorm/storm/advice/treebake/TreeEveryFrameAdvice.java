package io.pzstorm.storm.advice.treebake;

import net.bytebuddy.asm.Advice;

/** Exit advice for {@code FBORenderCell.isTreeRenderedEveryFrame(IsoObject)}. */
public class TreeEveryFrameAdvice {

    @Advice.OnMethodExit
    public static void onExit(@Advice.Return(readOnly = false) boolean everyFrame) {
        if (everyFrame && TreeBake.baking) {
            everyFrame = false;
        }
    }
}
