package io.pzstorm.storm.advice.animaltrailergrow;

import io.pzstorm.storm.patch.fixes.AnimalTrailerGrowRelease;
import net.bytebuddy.asm.Advice;

/** Inlined at the exits of {@code AnimalData.grow(String)}. */
public class AnimalTrailerGrowAdvice {

    @Advice.OnMethodExit
    public static void onExit(@Advice.FieldValue("parent") Object parent) {
        AnimalTrailerGrowRelease.releaseReplacedParent(parent);
    }
}
