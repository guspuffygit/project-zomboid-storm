package io.pzstorm.storm.advice.animalitemoid;

import io.pzstorm.storm.patch.fixes.AnimalOidContinuity;
import java.nio.ByteBuffer;
import net.bytebuddy.asm.Advice;

/** Inlined after {@code AnimalInventoryItem.load(ByteBuffer, int)} returns normally. */
public class AnimalItemLoadAdvice {

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.This Object self,
            @Advice.Argument(0) ByteBuffer input,
            @Advice.Argument(1) int worldVersion) {
        AnimalOidContinuity.recordSaved(self, input, worldVersion);
    }
}
