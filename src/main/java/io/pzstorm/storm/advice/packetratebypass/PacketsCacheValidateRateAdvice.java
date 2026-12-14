package io.pzstorm.storm.advice.packetratebypass;

import net.bytebuddy.asm.Advice;
import zombie.network.GameServer;
import zombie.network.anticheats.Result;

public class PacketsCacheValidateRateAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter() {
        return GameServer.server;
    }

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Enter boolean skipped, @Advice.Return(readOnly = false) Result result) {
        if (skipped) {
            result = Result.ACCEPT;
        }
    }
}
