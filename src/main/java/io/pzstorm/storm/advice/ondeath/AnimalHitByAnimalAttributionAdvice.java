package io.pzstorm.storm.advice.ondeath;

import net.bytebuddy.asm.Advice;

/**
 * Wraps {@code IsoAnimal.HitByAnimal(IsoAnimal, boolean)}. Animal fights ({@code
 * AnimalAttackState}) drain health through this method without recording the opponent. When the
 * blow is fatal, the exit stamps the opponent into {@code attackedBy} and names it as the killer of
 * the fatal drop, so {@code die()} → {@code Kill(getAttackedBy())} and the death cause both carry
 * it. No event is fired here; the normal {@code OnDeath} path handles that.
 */
public class AnimalHitByAnimalAttributionAdvice {

    @Advice.OnMethodEnter
    public static float onEnter(@Advice.This Object self) {
        return AnimalFatalDrops.healthBefore(self);
    }

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.This Object self,
            @Advice.Argument(0) Object attacker,
            @Advice.Enter float before) {
        AnimalDeathEvents.attributeAnimalBlow(self, attacker, before);
    }
}
