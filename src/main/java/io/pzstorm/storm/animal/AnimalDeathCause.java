package io.pzstorm.storm.animal;

/**
 * Why an animal died, decided by {@link AnimalDeathCauses} from the call site that first took the
 * animal's health to zero. Carried by {@code OnAnimalDeathEvent}.
 */
public enum AnimalDeathCause {

    /** A player killed it: weapon hit, the slaughter action, or the carried-animal kill. */
    PLAYER,

    /** A zombie killed it. */
    ZOMBIE,

    /** Another animal killed it in a fight. */
    ANIMAL,

    /** A vehicle ran it over. The killer is the driver when the server knows one. */
    VEHICLE,

    /** It died in a crashing trailer ({@code IsoAnimal.carCrash}). */
    VEHICLE_CRASH,

    /** It burned. */
    FIRE,

    /** The off-screen predator roll killed it, inside or outside a hutch. */
    META_PREDATOR,

    /** Milk overfill drained its health ({@code AnimalData.updateMilk}). */
    NOT_MILKED,

    /** Hunger drained its health ({@code AnimalData.updateHealth}). */
    STARVATION,

    /** Thirst drained its health ({@code AnimalData.updateHealth}). */
    THIRST,

    /** Old age drained its health ({@code AnimalData.checkOld} or the geriatric drain). */
    OLD_AGE,

    /** Hutch dirt drained its health ({@code IsoHutch.updateAnimalHealthInside}). */
    DIRTY_COOP,

    /** A wild animal ran out its drop-dead timer after being wounded. */
    WILD_WOUNDED,

    /** It was born with the {@code dieatbirth} genetic disorder. */
    DIED_AT_BIRTH,

    /** A Lua script set its health to zero without naming a killer (admin kill, mods). */
    LUA_SCRIPT,

    /** World generation spawned it dead (ranches, road kill, hunter camps). */
    SPAWNED_DEAD,

    /** It loaded from the save already dead. */
    LOADED_DEAD,

    /** A dead animal was rebuilt from its corpse (corpse item, trailer, copy). */
    CORPSE_REMATERIALIZED,

    /** No fatal health drop was recorded, or its site is not one Storm knows. */
    UNKNOWN
}
