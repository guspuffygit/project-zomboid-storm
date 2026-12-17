package io.pzstorm.storm.advice.chunkslice;

import net.bytebuddy.asm.Advice;

/** Enter advice on {@code IsoChunkMap.processAllLoadGridSquare()}. */
public class DrainAllAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        ChunkLoadSlicer.finishPending();
    }
}
