package io.pzstorm.storm.advice.publicserverutil;

import net.bytebuddy.asm.Advice;

public class PublicServerUtilOffloadAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.FieldValue("timestampForUpdate") long timestampForUpdate,
            @Advice.FieldValue("updateTick") long updateTick) {
        return PublicServerListCalls.offloadUpdate(timestampForUpdate, updateTick);
    }
}
