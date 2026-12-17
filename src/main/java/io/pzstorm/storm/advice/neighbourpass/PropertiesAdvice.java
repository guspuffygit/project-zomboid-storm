package io.pzstorm.storm.advice.neighbourpass;

import net.bytebuddy.asm.Advice;

/** Skips a repeat of {@code IsoGridSquare.RecalcPropertiesIfNeeded()} within a pass. */
public class PropertiesAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(@Advice.This Object self) {
        return NeighbourPass.owner != null && NeighbourPass.skipProperties(self);
    }
}
