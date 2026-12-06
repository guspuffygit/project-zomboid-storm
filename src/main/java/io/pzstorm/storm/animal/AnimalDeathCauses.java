package io.pzstorm.storm.animal;

import io.pzstorm.storm.advice.ondeath.AnimalFatalDrops;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import org.jetbrains.annotations.Nullable;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.datas.AnimalData;

/**
 * Decides why an animal died. The site of its recorded fatal health drop decides the cause; {@code
 * attackedBy} only names the killer when that site is a hit, so a stale attacker never claims a
 * later starvation or old-age death.
 *
 * <p>Server-only: the fatal drop is recorded by Storm's server patches.
 */
public final class AnimalDeathCauses {

    /** Hunger or thirst above this drains health in {@code AnimalData.updateHealth}. */
    public static final float NEGLECT_THRESHOLD = 0.8F;

    private static final String META_PREDATOR_FRAME = "IsoAnimal.checkKilledByMetaPredator";

    private static final Map<IsoAnimal, Verdict> SETTLED =
            Collections.synchronizedMap(new WeakHashMap<>());

    private AnimalDeathCauses() {}

    /**
     * @param cause why the animal died
     * @param killer who killed it, for {@code PLAYER}, {@code ZOMBIE}, {@code ANIMAL} and {@code
     *     VEHICLE}; {@code null} otherwise or when unknown
     * @param fatalDrop the recorded fatal health drop, or {@code null} when none was seen
     */
    public record Verdict(
            AnimalDeathCause cause,
            @Nullable IsoGameCharacter killer,
            @Nullable AnimalFatalDrop fatalDrop) {

        /** Whether the animal died while the server caught up on its unloaded hours. */
        public boolean duringMetaCatchUp() {
            return fatalDrop != null && fatalDrop.duringMetaCatchUp();
        }
    }

    /** The verdict settled when the death fired, or a fresh one before that. */
    public static Verdict of(IsoAnimal animal) {
        Verdict settled = SETTLED.get(animal);
        return settled != null ? settled : decide(animal);
    }

    /** Fixes the animal's verdict so every death handler sees the same one. */
    public static Verdict settle(IsoAnimal animal) {
        Verdict verdict = decide(animal);
        SETTLED.put(animal, verdict);
        return verdict;
    }

    private static Verdict decide(IsoAnimal animal) {
        AnimalData data = animal.getData();
        float healthLossUnit = data == null ? Float.NaN : data.getHealthLoss(1.0F);
        return classify(
                AnimalFatalDrops.get(animal),
                AnimalFatalDrops.namedKiller(animal),
                animal.getAttackedBy(),
                healthLossUnit);
    }

    /**
     * Maps a fatal drop to a verdict.
     *
     * @param drop the recorded fatal drop
     * @param namedKiller the killer a Storm seam named for this drop
     * @param attackedBy the animal's current {@code attackedBy}; read only for hit sites
     * @param healthLossUnit {@code AnimalData.getHealthLoss(1)}, which splits a geriatric drain
     *     from a hunger drain when both ran in the same {@code updateHealth}
     */
    public static Verdict classify(
            @Nullable AnimalFatalDrop drop,
            @Nullable IsoGameCharacter namedKiller,
            @Nullable IsoGameCharacter attackedBy,
            float healthLossUnit) {
        if (drop == null) {
            return new Verdict(AnimalDeathCause.UNKNOWN, null, null);
        }
        if (drop.path().contains(META_PREDATOR_FRAME)) {
            return new Verdict(AnimalDeathCause.META_PREDATOR, null, drop);
        }
        String site = drop.site();
        String siteClass = drop.siteClass();
        IsoGameCharacter hitter = namedKiller != null ? namedKiller : attackedBy;
        switch (site) {
            case "AnimalData.updateMilk":
                return new Verdict(AnimalDeathCause.NOT_MILKED, null, drop);
            case "AnimalData.checkOld":
                return new Verdict(AnimalDeathCause.OLD_AGE, null, drop);
            case "AnimalData.updateHealth":
                return new Verdict(neglect(drop, healthLossUnit), null, drop);
            case "IsoHutch.updateAnimalHealthInside":
                return new Verdict(AnimalDeathCause.DIRTY_COOP, null, drop);
            case "IsoAnimal.HitByAnimal":
                return new Verdict(
                        AnimalDeathCause.ANIMAL, hitter instanceof IsoAnimal ? hitter : null, drop);
            case "IsoAnimal.hitConsequences", "IsoGameCharacter.Kill":
                return byKiller(hitter, drop);
            case "VehicleDamage.process",
            "IsoAnimal.Hit",
            "IsoGameCharacter.applyDamageFromVehicleHit",
            "IsoGameCharacter.onHitByVehicleApplyDamage":
                return new Verdict(
                        AnimalDeathCause.VEHICLE,
                        attackedBy instanceof IsoPlayer && !(attackedBy instanceof IsoAnimal)
                                ? attackedBy
                                : null,
                        drop);
            case "IsoAnimal.carCrash":
                return new Verdict(AnimalDeathCause.VEHICLE_CRASH, null, drop);
            case "IsoGameCharacter.ReduceHealthWhenBurning":
                return new Verdict(AnimalDeathCause.FIRE, null, drop);
            case "IsoAnimal.addBaby":
                return new Verdict(AnimalDeathCause.DIED_AT_BIRTH, null, drop);
            case "IsoAnimal.load":
                return new Verdict(AnimalDeathCause.LOADED_DEAD, null, drop);
            case "IsoAnimal.copyFrom", "InventoryItem.createDefaultDeadBody":
                return new Verdict(AnimalDeathCause.CORPSE_REMATERIALIZED, null, drop);
            default:
                break;
        }
        if (siteClass.equals("zombie.vehicles.BaseVehicle")) {
            return new Verdict(AnimalDeathCause.CORPSE_REMATERIALIZED, null, drop);
        }
        if (siteClass.startsWith("zombie.randomizedWorld.")) {
            return new Verdict(AnimalDeathCause.SPAWNED_DEAD, null, drop);
        }
        if (siteClass.equals("zombie.characters.animals.behavior.BaseAnimalBehavior")) {
            return new Verdict(AnimalDeathCause.WILD_WOUNDED, null, drop);
        }
        if (drop.luaDriven()) {
            return namedKiller != null
                    ? byKiller(namedKiller, drop)
                    : new Verdict(AnimalDeathCause.LUA_SCRIPT, null, drop);
        }
        return new Verdict(AnimalDeathCause.UNKNOWN, null, drop);
    }

    /**
     * {@code updateHealth} drains for hunger or thirst first, then for old age. A hunger drain
     * costs {@code unit / 3} and a geriatric drain {@code unit / 30}, so the size of the fatal step
     * tells them apart when both ran.
     */
    private static AnimalDeathCause neglect(AnimalFatalDrop drop, float healthLossUnit) {
        boolean starving = drop.hunger() > NEGLECT_THRESHOLD;
        boolean parched = drop.thirst() > NEGLECT_THRESHOLD;
        boolean neglected = starving || parched;
        float step = drop.healthBefore() - drop.healthAfter();
        if (!neglected || (drop.geriatric() && !(step > healthLossUnit / 10.0F))) {
            return AnimalDeathCause.OLD_AGE;
        }
        if (starving && (!parched || drop.hunger() >= drop.thirst())) {
            return AnimalDeathCause.STARVATION;
        }
        return AnimalDeathCause.THIRST;
    }

    /** {@code IsoAnimal} extends {@code IsoPlayer}, so animals are tested first. */
    private static Verdict byKiller(@Nullable IsoGameCharacter killer, AnimalFatalDrop drop) {
        if (killer instanceof IsoAnimal) {
            return new Verdict(AnimalDeathCause.ANIMAL, killer, drop);
        }
        if (killer instanceof IsoZombie) {
            return new Verdict(AnimalDeathCause.ZOMBIE, killer, drop);
        }
        if (killer instanceof IsoPlayer) {
            return new Verdict(AnimalDeathCause.PLAYER, killer, drop);
        }
        if (killer == null && drop.luaDriven()) {
            return new Verdict(AnimalDeathCause.LUA_SCRIPT, null, drop);
        }
        return new Verdict(AnimalDeathCause.UNKNOWN, killer, drop);
    }
}
