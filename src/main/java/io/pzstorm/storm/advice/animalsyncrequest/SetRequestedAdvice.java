package io.pzstorm.storm.advice.animalsyncrequest;

import io.pzstorm.storm.patch.fixes.AnimalSyncRequestQueue;
import net.bytebuddy.asm.Advice;

/** Inlined at the start of {@code AnimalSynchronizationManager.setRequested}. */
public class SetRequestedAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.FieldValue("requests") Object requests,
            @Advice.Argument(0) Object connection,
            @Advice.Argument(1) Object request) {
        return AnimalSyncRequestQueue.merge(requests, connection, request);
    }
}
