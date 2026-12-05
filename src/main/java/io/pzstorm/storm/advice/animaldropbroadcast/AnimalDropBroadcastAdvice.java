package io.pzstorm.storm.advice.animaldropbroadcast;

import io.pzstorm.storm.patch.fixes.AnimalDropBroadcast;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code IsoGridSquare.AddWorldInventoryItem(InventoryItem, ...6 args)}. */
public class AnimalDropBroadcastAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(
            @Advice.Argument(0) Object item,
            @Advice.Argument(value = 4, readOnly = false) boolean transmit) {
        if (!transmit && AnimalDropBroadcast.shouldForce(item)) {
            transmit = true;
        }
    }
}
