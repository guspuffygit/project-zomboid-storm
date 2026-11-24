package io.pzstorm.storm.advice.treebatch;

import net.bytebuddy.asm.Advice;

/** Opens a tree batch scope at the start of {@code FBORenderTrees.render()}. */
public class TreeBatchRenderAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        StormTreeBatch.beginRender();
    }
}
