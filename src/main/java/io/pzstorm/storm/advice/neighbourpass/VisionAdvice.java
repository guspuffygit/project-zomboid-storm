package io.pzstorm.storm.advice.neighbourpass;

import net.bytebuddy.asm.Advice;

/**
 * Skips a repeat of {@code IsoGridSquare.ReCalculateVisionBlocked(IsoGridSquare, GetSquare)} within
 * a pass.
 */
public class VisionAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(@Advice.This Object self, @Advice.Argument(0) Object other) {
        return NeighbourPass.owner != null && NeighbourPass.skipVision(self, other);
    }
}
