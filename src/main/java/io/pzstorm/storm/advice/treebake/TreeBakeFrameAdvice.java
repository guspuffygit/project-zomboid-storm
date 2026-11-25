package io.pzstorm.storm.advice.treebake;

import net.bytebuddy.asm.Advice;

/** Entry advice for {@code FBORenderCell.checkChunksWithTrees(int)}, which runs once a frame. */
public class TreeBakeFrameAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.Argument(0) int playerIndex) {
        TreeBake.frame(playerIndex);
    }
}
