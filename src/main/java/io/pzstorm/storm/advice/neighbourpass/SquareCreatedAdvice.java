package io.pzstorm.storm.advice.neighbourpass;

import net.bytebuddy.asm.Advice;

/** Exit advice on {@code IsoChunk.EnsureSurroundNotNull(int, int, int)}. */
public class SquareCreatedAdvice {

    @Advice.OnMethodExit
    public static void onExit() {
        NeighbourPass.squareCreated();
    }
}
