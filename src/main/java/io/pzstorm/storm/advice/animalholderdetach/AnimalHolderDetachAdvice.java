package io.pzstorm.storm.advice.animalholderdetach;

import io.pzstorm.storm.patch.fixes.AnimalHolderDetach;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code IsoAnimal.removeFromWorld()}. */
public class AnimalHolderDetachAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.This Object self) {
        AnimalHolderDetach.detachOnRemove(self);
    }
}
