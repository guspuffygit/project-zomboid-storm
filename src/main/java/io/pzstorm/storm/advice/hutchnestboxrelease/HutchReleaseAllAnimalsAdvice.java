package io.pzstorm.storm.advice.hutchnestboxrelease;

import io.pzstorm.storm.patch.fixes.HutchNestBoxRelease;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code IsoHutch.releaseAllAnimals()}. */
public class HutchReleaseAllAnimalsAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.This Object self) {
        HutchNestBoxRelease.releaseOnDestroy(self);
    }
}
