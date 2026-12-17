package io.pzstorm.storm.advice.chunkslice;

import net.bytebuddy.asm.Advice;

/** Enter advice on {@code IsoChunk.removeFromWorld()}. */
public class RemoveAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.This Object self) {
        ChunkLoadSlicer.beforeRemove(self);
    }
}
