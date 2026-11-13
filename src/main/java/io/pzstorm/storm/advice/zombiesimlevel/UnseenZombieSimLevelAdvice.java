package io.pzstorm.storm.advice.zombiesimlevel;

import net.bytebuddy.asm.Advice;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.iso.IsoMovingObject;

/**
 * Advice for {@code MovingObjectUpdateScheduler.getUpdateSchedulerSimulationLevelForObject}. A
 * non-null enter value skips the vanilla body and becomes the return value.
 */
public class UnseenZombieSimLevelAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static UpdateSchedulerSimulationLevel onEnter(
            @Advice.Argument(0) IsoMovingObject object,
            @Advice.FieldValue("isEnabled") boolean schedulerEnabled) {
        if (!schedulerEnabled) {
            return null;
        }
        return UnseenZombieSimLevel.levelFor(object);
    }

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Enter UpdateSchedulerSimulationLevel level,
            @Advice.Return(readOnly = false) UpdateSchedulerSimulationLevel ret) {
        if (level != null) {
            ret = level;
        }
    }
}
