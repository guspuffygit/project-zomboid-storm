package io.pzstorm.storm.metrics;

import io.prometheus.metrics.core.datapoints.CounterDataPoint;
import io.prometheus.metrics.core.metrics.Counter;
import io.prometheus.metrics.core.metrics.GaugeWithCallback;
import zombie.network.ServerMap;
import zombie.popman.animal.AnimalInstanceManager;

/**
 * Exports occupancy of the two {@code zombie.network.IsoObjectID} pools that back server-side
 * networked entity IDs:
 *
 * <ul>
 *   <li>{@code storm_zombie_id_pool_size} — live entries in {@code ServerMap.instance.zombieMap}.
 *   <li>{@code storm_animal_id_pool_size} — live entries in {@code
 *       AnimalInstanceManager.AnimalMap}.
 * </ul>
 *
 * <p>Both pools share the 16-bit short address space (65 535 usable slots after the {@code -1}
 * sentinel). The probe-for-free patch installed by {@code IsoObjectIDAllocateFixPatch} prevents
 * silent overwrites once the pool is full, but the upstream symptom — pool nearing exhaustion — is
 * still operationally interesting. Watch these gauges to know when {@code allocateID()} is about to
 * start returning {@code -1} and callers begin aborting spawns.
 *
 * <p>Loaded indirectly via {@code IsoObjectIDAllocateFixPatch}'s static initializer (which calls
 * {@link #ensureStarted()}), so registration is gated server-only along with the patch itself.
 * Callbacks are pulled at scrape time, so referencing {@link ServerMap} / {@link
 * AnimalInstanceManager} here does not force-load them at patch-registration time.
 */
public final class IsoObjectIdPoolMetrics {

    private static final GaugeWithCallback ZOMBIE_POOL_SIZE =
            GaugeWithCallback.builder()
                    .name("storm_zombie_id_pool_size")
                    .help(
                            "Number of live entries in ServerMap.zombieMap (zombie.network.IsoObjectID)."
                                    + " 65535 usable slots — exhaustion causes allocateID to return -1.")
                    .callback(cb -> cb.call(zombiePoolSize()))
                    .register(StormPrometheus.registry());

    private static final GaugeWithCallback ANIMAL_POOL_SIZE =
            GaugeWithCallback.builder()
                    .name("storm_animal_id_pool_size")
                    .help(
                            "Number of live entries in AnimalInstanceManager.AnimalMap (zombie.network.IsoObjectID)."
                                    + " 65535 usable slots — exhaustion causes allocateID to return -1.")
                    .callback(cb -> cb.call(animalPoolSize()))
                    .register(StormPrometheus.registry());

    private static final Counter ZOMBIE_MAP_ORPHAN_FIXES =
            Counter.builder()
                    .name("storm_zombie_map_orphan_fixes_total")
                    .help(
                            "Times the IsoZombie.update() exit advice put a zombie back into ServerMap.zombieMap"
                                    + " because it held an onlineId but the map slot was empty"
                                    + " (the IsoZombie.updateInternal re-allocate-without-put path,"
                                    + " plus any pre-fix orphans inherited from a session without the patch).")
                    .register(StormPrometheus.registry());

    private static final Counter ZOMBIE_MAP_COLLISIONS =
            Counter.builder()
                    .name("storm_zombie_map_collision_total")
                    .help(
                            "Times the IsoZombie.update() exit advice cleared onlineId because another zombie"
                                    + " already occupied the slot. Expected to stay near zero once the probe-for-free"
                                    + " allocate is also in effect — non-zero indicates recovery from prior bad state.")
                    .register(StormPrometheus.registry());

    private static final Counter ANIMAL_MAP_ORPHAN_FIXES =
            Counter.builder()
                    .name("storm_animal_map_orphan_fixes_total")
                    .help(
                            "Times the IsoAnimal.update() exit advice put an animal back into"
                                    + " AnimalInstanceManager.AnimalMap under its existing onlineID because the slot"
                                    + " was empty. Dominant source is AnimalPopulationManager.virtualizeAnimal ->"
                                    + " IsoAnimal.delete() followed by AnimalManagerMain.fromWorker re-realizing the"
                                    + " same instance without re-registering it; an unregistered animal is skipped"
                                    + " by AnimalSynchronizationManager and is invisible to every client.")
                    .register(StormPrometheus.registry());

    private static final Counter ANIMAL_MAP_COLLISIONS =
            Counter.builder()
                    .name("storm_animal_map_collision_total")
                    .help(
                            "Times the IsoAnimal.update() exit advice had to allocate a fresh onlineID because the"
                                    + " animal's slot was held by a different animal, or because it still carried the"
                                    + " IsoPlayer.onlineId default of 1 and had never been registered.")
                    .register(StormPrometheus.registry());

    private static final Counter ANIMAL_CLIENT_SYNC_FIXES =
            Counter.builder()
                    .name("storm_animal_client_sync_fix_total")
                    .help(
                            "Server-side repairs that keep clients' view of animals in step with the"
                                    + " server. drop_broadcast = a put-down sent DropAnimal that vanilla"
                                    + " skipped; oid_restored = an item-held animal got its saved onlineID"
                                    + " back; oid_evicted = same, after moving a world animal off the slot;"
                                    + " oid_kept_new = the saved onlineID was taken by an animal that cannot"
                                    + " move; superseded = a stale copy of an animal was left unregistered;"
                                    + " collision_moved = an animal moved to a fresh onlineID and clients were"
                                    + " told to drop the old one; unload_released = a crated animal's"
                                    + " onlineID was freed when its chunk unloaded; held_ticking = a held"
                                    + " animal loaded at login was put on the server's item tick;"
                                    + " offline_released = an item of a leaving player was taken off the item"
                                    + " tick; orphan_dropped = the animal of a gone player's item was kept out"
                                    + " of the animal map; adopted_at_load = an item-held or coop animal got its saved"
                                    + " onlineID back before its chunk or player could be sent to a client"
                                    + " (also counted as oid_restored or oid_evicted); nest_unload_released ="
                                    + " a nest-box hen's onlineID was freed when her coop left the world;"
                                    + " nest_destroy_released = a nest-box hen was set loose when her coop was"
                                    + " destroyed; gone_not_readded = an animal deleted during its own tick"
                                    + " (grow, death) was kept out of the animal map; trailer_grow_released"
                                    + " = the parent of an animal that grew up in a trailer was unregistered;"
                                    + " nest_relinked = a loaded nest-box hen was linked to her coop so she"
                                    + " syncs as a coop animal.")
                    .labelNames("action")
                    .register(StormPrometheus.registry());

    private static final CounterDataPoint DROP_BROADCAST =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("drop_broadcast");
    private static final CounterDataPoint OID_RESTORED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("oid_restored");
    private static final CounterDataPoint OID_EVICTED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("oid_evicted");
    private static final CounterDataPoint OID_KEPT_NEW =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("oid_kept_new");
    private static final CounterDataPoint SUPERSEDED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("superseded");
    private static final CounterDataPoint COLLISION_MOVED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("collision_moved");
    private static final CounterDataPoint UNLOAD_RELEASED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("unload_released");

    private static final CounterDataPoint HELD_TICKING =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("held_ticking");
    private static final CounterDataPoint OFFLINE_RELEASED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("offline_released");
    private static final CounterDataPoint ORPHAN_DROPPED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("orphan_dropped");

    private static final CounterDataPoint ADOPTED_AT_LOAD =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("adopted_at_load");

    private static final CounterDataPoint NEST_UNLOAD_RELEASED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("nest_unload_released");
    private static final CounterDataPoint NEST_DESTROY_RELEASED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("nest_destroy_released");

    private static final CounterDataPoint GONE_NOT_READDED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("gone_not_readded");
    private static final CounterDataPoint TRAILER_GROW_RELEASED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("trailer_grow_released");
    private static final CounterDataPoint NEST_RELINKED =
            ANIMAL_CLIENT_SYNC_FIXES.labelValues("nest_relinked");

    private IsoObjectIdPoolMetrics() {}

    /** No-op; calling forces class load so the static initializer fires. */
    public static void ensureStarted() {}

    /** Increments the orphan-fix counter (zombie had id, map slot was empty, we put it back). */
    public static void recordZombieOrphanFix() {
        ZOMBIE_MAP_ORPHAN_FIXES.inc();
    }

    /** Increments the collision counter (zombie's id was held by a different zombie). */
    public static void recordZombieMapCollision() {
        ZOMBIE_MAP_COLLISIONS.inc();
    }

    /**
     * Increments the animal orphan-fix counter (animal had id, map slot was empty, we put it back).
     */
    public static void recordAnimalOrphanFix() {
        ANIMAL_MAP_ORPHAN_FIXES.inc();
    }

    /**
     * Increments the animal collision counter (slot held by another animal, or no id ever
     * assigned).
     */
    public static void recordAnimalMapCollision() {
        ANIMAL_MAP_COLLISIONS.inc();
    }

    public static void recordAnimalDropBroadcast() {
        DROP_BROADCAST.inc();
    }

    public static void recordAnimalOidRestored() {
        OID_RESTORED.inc();
    }

    public static void recordAnimalOidEvicted() {
        OID_EVICTED.inc();
    }

    public static void recordAnimalOidKeptNew() {
        OID_KEPT_NEW.inc();
    }

    public static void recordAnimalSuperseded() {
        SUPERSEDED.inc();
    }

    public static void recordAnimalCollisionMoved() {
        COLLISION_MOVED.inc();
    }

    public static void recordAnimalUnloadReleased(int count) {
        UNLOAD_RELEASED.inc(count);
    }

    public static void recordAnimalHeldTicking(int count) {
        HELD_TICKING.inc(count);
    }

    public static void recordAnimalOfflineReleased(int count) {
        OFFLINE_RELEASED.inc(count);
    }

    public static void recordAnimalOrphanDropped() {
        ORPHAN_DROPPED.inc();
    }

    public static void recordAnimalAdoptedAtLoad(int count) {
        ADOPTED_AT_LOAD.inc(count);
    }

    public static void recordAnimalNestUnloadReleased(int count) {
        NEST_UNLOAD_RELEASED.inc(count);
    }

    public static void recordAnimalNestReleasedOnDestroy(int count) {
        NEST_DESTROY_RELEASED.inc(count);
    }

    public static void recordAnimalGoneNotReadded() {
        GONE_NOT_READDED.inc();
    }

    public static void recordAnimalTrailerGrowReleased() {
        TRAILER_GROW_RELEASED.inc();
    }

    public static void recordAnimalNestRelinked() {
        NEST_RELINKED.inc();
    }

    private static int zombiePoolSize() {
        ServerMap sm = ServerMap.instance;
        if (sm == null || sm.zombieMap == null) {
            return 0;
        }
        return sm.zombieMap.size();
    }

    private static int animalPoolSize() {
        AnimalInstanceManager aim = AnimalInstanceManager.getInstance();
        if (aim == null || aim.getAnimals() == null) {
            return 0;
        }
        return aim.getAnimals().size();
    }
}
