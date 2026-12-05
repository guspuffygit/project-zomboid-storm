package io.pzstorm.storm.advice.hutchnestboxrelease;

import io.pzstorm.storm.patch.fixes.HutchNestBoxRelease;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code IsoHutch.removeFromWorld()}. */
public class HutchRemoveFromWorldAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.This Object self) {
        HutchNestBoxRelease.releaseOnRemove(self);
    }
}
