package io.pzstorm.storm.advice.animalsyncfairscan;

import io.pzstorm.storm.patch.fixes.AnimalSyncFairScan;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;

/** Inlined around {@code AnimalSynchronizationManager.sendUpdateToClient}. */
public class SendUpdateToClientFairAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(
            @Advice.FieldValue("receivedToSend") Object receivedToSend,
            @Advice.FieldValue("extraUpdate") Object extraUpdate,
            @Advice.Argument(0) Object connection,
            @Advice.Argument(1) boolean isReliable,
            @Advice.Argument(value = 2, readOnly = false, typing = Assigner.Typing.DYNAMIC)
                    Object toSendList) {
        toSendList =
                AnimalSyncFairScan.enter(
                        receivedToSend, extraUpdate, connection, isReliable, toSendList);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(
            @Advice.FieldValue("receivedToSend") Object receivedToSend,
            @Advice.FieldValue("extraUpdate") Object extraUpdate,
            @Advice.Argument(0) Object connection,
            @Advice.Argument(1) boolean isReliable,
            @Advice.Argument(2) Object toSendList) {
        AnimalSyncFairScan.exit(receivedToSend, extraUpdate, connection, isReliable, toSendList);
    }
}
