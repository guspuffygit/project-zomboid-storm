package io.pzstorm.storm.event.lua;

import io.pzstorm.storm.animal.AnimalDeathCause;
import io.pzstorm.storm.animal.AnimalDeathCauses;
import io.pzstorm.storm.animal.AnimalFatalDrop;
import io.pzstorm.storm.event.core.LuaEvent;
import org.jetbrains.annotations.Nullable;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.IsoAnimal;

/**
 * Triggered when an {@link IsoAnimal} dies. Storm-added, server-only: fired from the {@link
 * OnDeathEvent} trigger, so on the client (vanilla bytecode) animals still arrive as {@link
 * OnCharacterDeathEvent}. Tested before zombies and players in the split because {@code IsoAnimal}
 * extends {@code IsoPlayer}.
 *
 * <p>The cause comes from the call that first took the animal's health to zero; see {@link
 * AnimalDeathCauses}.
 */
@SuppressWarnings({"WeakerAccess", "unused"})
public class OnAnimalDeathEvent implements LuaEvent {

    /** Animal that just died. */
    public final IsoAnimal animal;

    /** Why it died. */
    public final AnimalDeathCause cause;

    /**
     * Who killed it, for {@code PLAYER}, {@code ZOMBIE}, {@code ANIMAL} and {@code VEHICLE} (the
     * driver); {@code null} otherwise or when unknown.
     */
    @Nullable public final IsoGameCharacter killer;

    /** The fatal health drop the cause came from, or {@code null} when none was recorded. */
    @Nullable public final AnimalFatalDrop fatalDrop;

    public OnAnimalDeathEvent(IsoAnimal animal) {
        this.animal = animal;
        AnimalDeathCauses.Verdict verdict = AnimalDeathCauses.of(animal);
        this.cause = verdict.cause();
        this.killer = verdict.killer();
        this.fatalDrop = verdict.fatalDrop();
    }

    /**
     * Whether the animal died while the server caught up on hours its chunk spent unloaded, so
     * nobody saw it die.
     */
    public boolean duringMetaCatchUp() {
        return fatalDrop != null && fatalDrop.duringMetaCatchUp();
    }
}
