package io.pzstorm.storm.advice.ondeath;

import net.bytebuddy.asm.Advice;

/**
 * Wraps {@code IsoAnimal.setHealth(float)} and {@code IsoGameCharacter.applyDamage(float)}, the two
 * calls that drain an animal's health. The exit records the caller when the call was fatal. Zombies
 * and players pass through {@code applyDamage} too and fall out of the helper's instanceof gate.
 */
public class AnimalHealthDropAdvice {

    @Advice.OnMethodEnter
    public static float onEnter(@Advice.This Object self) {
        return AnimalFatalDrops.healthBefore(self);
    }

    @Advice.OnMethodExit
    public static void onExit(@Advice.This Object self, @Advice.Enter float before) {
        AnimalFatalDrops.afterChange(self, before);
    }
}
