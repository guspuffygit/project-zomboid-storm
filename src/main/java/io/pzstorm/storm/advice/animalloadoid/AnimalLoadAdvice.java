package io.pzstorm.storm.advice.animalloadoid;

import io.pzstorm.storm.patch.fixes.AnimalOidContinuity;
import java.nio.ByteBuffer;
import net.bytebuddy.asm.Advice;

/** Inlined after {@code IsoAnimal.load(ByteBuffer, int, boolean)} returns normally. */
public class AnimalLoadAdvice {

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.This Object self,
            @Advice.Argument(0) ByteBuffer input,
            @Advice.Argument(1) int worldVersion) {
        AnimalOidContinuity.recordSaved(self, input, worldVersion);
    }
}
