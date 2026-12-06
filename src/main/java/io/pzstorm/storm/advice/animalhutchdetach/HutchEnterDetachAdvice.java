package io.pzstorm.storm.advice.animalhutchdetach;

import io.pzstorm.storm.patch.fixes.AnimalHolderDetach;
import net.bytebuddy.asm.Advice;

/**
 * Inlined after {@code zombie.iso.objects.IsoHutch.addAnimalInside(IsoAnimal, boolean)}. The animal
 * is {@code Object} so the inlined call site casts no game class.
 */
public class HutchEnterDetachAdvice {

    @Advice.OnMethodExit
    public static void onExit(@Advice.Return boolean added, @Advice.Argument(0) Object animal) {
        if (added) {
            AnimalHolderDetach.detachOnHutchEnter(animal);
        }
    }
}
