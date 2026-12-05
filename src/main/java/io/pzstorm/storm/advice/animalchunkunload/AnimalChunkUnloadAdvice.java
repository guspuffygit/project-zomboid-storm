package io.pzstorm.storm.advice.animalchunkunload;

import io.pzstorm.storm.patch.fixes.AnimalOidContinuity;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code IsoChunk.removeFromWorld()}, while its squares still exist. */
public class AnimalChunkUnloadAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.This Object self) {
        AnimalOidContinuity.releaseContainedAnimals(self);
    }
}
