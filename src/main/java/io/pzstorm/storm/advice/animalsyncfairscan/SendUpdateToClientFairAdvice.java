package io.pzstorm.storm.advice.animalsyncfairscan;

import io.pzstorm.storm.patch.fixes.AnimalSyncFairScan;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;

/** Inlined at the start of {@code AnimalSynchronizationManager.sendUpdateToClient}. */
public class SendUpdateToClientFairAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(
            @Advice.FieldValue("receivedToSend") Object receivedToSend,
            @Advice.Argument(0) Object connection,
            @Advice.Argument(value = 2, readOnly = false, typing = Assigner.Typing.DYNAMIC)
                    Object toSendList) {
        toSendList = AnimalSyncFairScan.enter(receivedToSend, connection, toSendList);
    }
}
