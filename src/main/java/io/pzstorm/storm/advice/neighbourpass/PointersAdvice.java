package io.pzstorm.storm.advice.neighbourpass;

import net.bytebuddy.asm.Advice;

/** Skips a repeat of {@code IsoGridSquare.setBlockedGridPointers(GetSquare)} within a pass. */
public class PointersAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(@Advice.This Object self) {
        return NeighbourPass.owner != null && NeighbourPass.skipPointers(self);
    }
}
