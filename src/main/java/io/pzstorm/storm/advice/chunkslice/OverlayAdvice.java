package io.pzstorm.storm.advice.chunkslice;

import net.bytebuddy.asm.Advice;

/** Defers {@code IsoChunk.loadGridSquareIfNeeded(IsoGridSquare)} for a sliced chunk. */
public class OverlayAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter() {
        return ChunkLoadSlicer.deferOverlay();
    }
}
