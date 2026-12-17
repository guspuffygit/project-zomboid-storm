package io.pzstorm.storm.advice.neighbourpass;

import net.bytebuddy.asm.Advice;

/** Exit advice on {@code IsoChunk.RecalcAllWithNeighbour(IsoGridSquare, IsoDirections, int)}. */
public class LinkAdvice {

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Argument(0) Object square,
            @Advice.Argument(1) Object direction,
            @Advice.Argument(2) int dz) {
        if (NeighbourPass.owner != null && dz == 0) {
            NeighbourPass.linkWritten(square, direction);
        }
    }
}
