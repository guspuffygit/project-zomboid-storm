package io.pzstorm.storm.advice.chunkslice;

import net.bytebuddy.asm.Advice;

/** Brackets {@code IsoChunk.doLoadGridsquare()}. */
public class LoadAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.This Object self) {
        ChunkLoadSlicer.beginChunk(self);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(@Advice.This Object self) {
        ChunkLoadSlicer.endChunk(self);
    }
}
