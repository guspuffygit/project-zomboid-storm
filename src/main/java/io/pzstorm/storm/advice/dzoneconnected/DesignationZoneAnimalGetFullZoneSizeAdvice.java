package io.pzstorm.storm.advice.dzoneconnected;

import io.pzstorm.storm.patch.performance.DesignationZoneAnimalConnectedZones;
import net.bytebuddy.asm.Advice;
import zombie.iso.areas.DesignationZoneAnimal;

/**
 * Serves {@code DesignationZoneAnimal.getFullZoneSize()} from {@link
 * DesignationZoneAnimalConnectedZones#getFullZoneSize}. A non-zero result skips the vanilla body;
 * {@code 0} leaves it to run.
 */
public class DesignationZoneAnimalGetFullZoneSizeAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static int onEnter(@Advice.This DesignationZoneAnimal zone) {
        return DesignationZoneAnimalConnectedZones.getFullZoneSize(zone);
    }

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Enter int computed, @Advice.Return(readOnly = false) int ret) {
        if (computed != 0) {
            ret = computed;
        }
    }
}
