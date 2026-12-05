package io.pzstorm.storm.advice.animalcellload;

import io.pzstorm.storm.patch.fixes.AnimalOidContinuity;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code ServerMap.ServerCell.Load2()}, before any chunk can be served. */
public class AnimalCellLoadAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.This Object self) {
        AnimalOidContinuity.adoptCellAnimals(self);
    }
}
