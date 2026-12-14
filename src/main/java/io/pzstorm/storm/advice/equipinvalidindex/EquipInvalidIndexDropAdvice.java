package io.pzstorm.storm.advice.equipinvalidindex;

import net.bytebuddy.asm.Advice;

/**
 * Entry hook on {@code PacketTypes.PacketType.onServerPacket}. Skips the vanilla body for an {@code
 * Equip} packet with an invalid player index; every other packet runs untouched.
 */
public class EquipInvalidIndexDropAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(@Advice.This Object type, @Advice.Argument(0) Object reader) {
        return EquipInvalidIndexDrop.shouldDrop(type, reader);
    }
}
