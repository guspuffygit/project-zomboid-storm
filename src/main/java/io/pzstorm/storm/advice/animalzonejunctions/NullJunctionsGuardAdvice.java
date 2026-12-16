package io.pzstorm.storm.advice.animalzonejunctions;

import java.util.ArrayList;
import net.bytebuddy.asm.Advice;

/**
 * Inlined into {@code zombie.characters.animals.AnimalZone.getJunctionsBetween}. A path without
 * junctions has a null {@code junctions} field, so the advice empties the caller's result list and
 * skips the body. See {@link io.pzstorm.storm.patch.fixes.AnimalZoneNullJunctionsGuardPatch}.
 */
public class NullJunctionsGuardAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.FieldValue("junctions") ArrayList<?> junctions,
            @Advice.Argument(2) ArrayList<?> result) {
        if (junctions != null) {
            return false;
        }
        result.clear();
        return true;
    }
}
