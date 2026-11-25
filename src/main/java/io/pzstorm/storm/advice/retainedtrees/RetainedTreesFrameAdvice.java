package io.pzstorm.storm.advice.retainedtrees;

import net.bytebuddy.asm.Advice;

/** Exit advice for {@code FBORenderTrees.startFrame()}, which runs once a frame. */
public class RetainedTreesFrameAdvice {

    @Advice.OnMethodExit
    public static void onExit() {
        RetainedTrees.frame();
    }
}
