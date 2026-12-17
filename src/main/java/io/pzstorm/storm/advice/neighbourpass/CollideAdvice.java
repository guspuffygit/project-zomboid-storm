package io.pzstorm.storm.advice.neighbourpass;

import net.bytebuddy.asm.Advice;

/**
 * Skips a repeat of {@code IsoGridSquare.ReCalculateCollide(IsoGridSquare, GetSquare)} within a
 * pass.
 */
public class CollideAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(@Advice.This Object self, @Advice.Argument(0) Object other) {
        return NeighbourPass.owner != null && NeighbourPass.skipCollide(self, other);
    }
}
