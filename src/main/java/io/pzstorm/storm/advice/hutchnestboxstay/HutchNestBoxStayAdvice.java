package io.pzstorm.storm.advice.hutchnestboxstay;

import io.pzstorm.storm.patch.fixes.HutchNestBoxStay;
import net.bytebuddy.asm.Advice;

/** Inlined at the top of {@code IsoHutch.addEgg(IsoAnimal)}. */
public class HutchNestBoxStayAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(@Advice.This Object self, @Advice.Argument(0) Object animal) {
        return HutchNestBoxStay.holdInNest(self, animal);
    }
}
