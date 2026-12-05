package io.pzstorm.storm.advice.animalheldadopt;

import io.pzstorm.storm.patch.fixes.AnimalHeldInventory;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code GameServer.sendPlayerConnected(IsoPlayer, IConnection)}. */
public class AnimalHeldAdoptAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.Argument(0) Object player) {
        AnimalHeldInventory.adoptHeld(player);
    }
}
