package io.pzstorm.storm.advice.retainedtrees;

import net.bytebuddy.asm.Advice;

/** Brackets {@code FBORenderCell.renderTranslucentObjects}, the per-frame translucent pass. */
public class RetainedTreesPassAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        RetainedTrees.beginPass();
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        RetainedTrees.endPass();
    }
}
