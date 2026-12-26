package io.pzstorm.storm.advice.animalmetafreeze;

import io.pzstorm.storm.patch.fixes.AnimalMetaFreezeRelease;
import net.bytebuddy.asm.Advice;

/**
 * Inlined at the exit of the private {@code zombie.iso.areas.DesignationZone.checkStreamed()}. See
 * {@link io.pzstorm.storm.patch.fixes.AnimalMetaFreezeReleasePatch}.
 */
public class ZoneCheckStreamedAdvice {

    @Advice.OnMethodExit
    public static void onExit(@Advice.This Object zone) {
        AnimalMetaFreezeRelease.afterStreamCheck(zone);
    }
}
