package io.pzstorm.storm.advice.client.checksumovertcp;

import io.pzstorm.storm.client.StormChecksumGuard;
import net.bytebuddy.asm.Advice;

/**
 * Entry hook on {@code NetChecksum.Comparer.update()} (loader thread). {@link StormChecksumGuard}
 * may turn a settled {@code Success} into {@code Failed} before the vanilla body reads the state,
 * so vanilla's own failure branch disconnects and shows the message.
 */
public class UpdateAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        StormChecksumGuard.beforeUpdate();
    }
}
