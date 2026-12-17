package io.pzstorm.storm.advice.chunkslice;

import net.bytebuddy.asm.Advice;

/** Brackets {@code IsoChunkMap.updateInternal()}. */
public class DrainAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        ChunkLoadSlicer.beginDrain();
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        ChunkLoadSlicer.endDrain();
    }
}
