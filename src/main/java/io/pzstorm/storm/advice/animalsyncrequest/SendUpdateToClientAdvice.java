package io.pzstorm.storm.advice.animalsyncrequest;

import io.pzstorm.storm.patch.fixes.AnimalSyncRequestQueue;
import net.bytebuddy.asm.Advice;

/** Inlined around {@code AnimalSynchronizationManager.sendUpdateToClient}. */
public class SendUpdateToClientAdvice {

    @Advice.OnMethodEnter
    public static Object onEnter(
            @Advice.FieldValue("requests") Object requests, @Advice.Argument(0) Object connection) {
        return AnimalSyncRequestQueue.takeBatch(requests, connection);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(
            @Advice.FieldValue("requests") Object requests,
            @Advice.Argument(0) Object connection,
            @Advice.Enter Object leftover) {
        AnimalSyncRequestQueue.keepLeftover(requests, connection, leftover);
    }
}
