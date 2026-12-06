package io.pzstorm.storm.advice.hutchnestboxclientsync;

import io.pzstorm.storm.patch.fixes.HutchNestBoxClientSync;
import net.bytebuddy.asm.Advice;

/** Inlined at the start of {@code NetworkPlayerAI.parse(AnimalPacket)}. */
public class NestBoxParseAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(
            @Advice.FieldValue("player") Object player, @Advice.Argument(0) Object packet) {
        HutchNestBoxClientSync.releaseStaleSlots(player, packet);
    }
}
