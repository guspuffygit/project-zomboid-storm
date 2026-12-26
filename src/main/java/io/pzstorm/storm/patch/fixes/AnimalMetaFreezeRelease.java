package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import zombie.GameTime;
import zombie.characters.animals.IsoAnimal;
import zombie.iso.areas.DesignationZoneAnimal;

/**
 * Releases animals that carry {@code IsoAnimal.fromMeta} inside an animal zone that is already
 * loaded. See {@link AnimalMetaFreezeReleasePatch} for the bug.
 *
 * <p>Each released animal gets vanilla's own {@code updateStatsAway} with the hours since its
 * {@code timeSinceLastUpdate}, the game-clock stamp {@code IsoAnimal.unloaded} and the save write.
 * Adults go before babies, as in {@code DesignationZoneAnimal.doMeta}.
 */
public final class AnimalMetaFreezeRelease {

    static final long MILLIS_PER_HOUR = 3_600_000L;

    // updateStatsAway replays one hourGrow per hour on the main thread, so a corrupt stamp must
    // not turn into millions of passes.
    static final int MAX_CATCH_UP_HOURS = 24 * 365;

    private static final LongAdder RELEASED = new LongAdder();

    private static volatile boolean broken;

    private AnimalMetaFreezeRelease() {}

    public static void afterStreamCheck(Object zoneObj) {
        if (broken || !(zoneObj instanceof DesignationZoneAnimal)) {
            return;
        }
        try {
            DesignationZoneAnimal zone = (DesignationZoneAnimal) zoneObj;
            if (!zone.streamed) {
                return;
            }
            Set<IsoAnimal> inZone = zone.getAnimalsInZone();
            if (inZone.isEmpty()) {
                return;
            }
            ArrayList<IsoAnimal> frozen = null;
            for (IsoAnimal animal : inZone) {
                if (animal.fromMeta) {
                    if (frozen == null) {
                        frozen = new ArrayList<>();
                    }
                    frozen.add(animal);
                }
            }
            if (frozen == null) {
                return;
            }
            long now = GameTime.getInstance().getCalender().getTimeInMillis();
            release(frozen, now, false);
            release(frozen, now, true);
            RELEASED.add(frozen.size());
            LOGGER.info(
                    "Released {} animal(s) frozen in loaded animal zone '{}' at {},{},{}",
                    frozen.size(),
                    zone.name,
                    zone.x,
                    zone.y,
                    zone.z);
        } catch (Throwable t) {
            broken = true;
            LOGGER.error("AnimalMetaFreezeRelease failed; frozen animals stay vanilla", t);
        }
    }

    private static void release(ArrayList<IsoAnimal> frozen, long now, boolean babies) {
        for (int i = 0; i < frozen.size(); i++) {
            IsoAnimal animal = frozen.get(i);
            if (animal.fromMeta && animal.isBaby() == babies) {
                animal.updateStatsAway(hoursAway(now, animal.timeSinceLastUpdate));
            }
        }
    }

    static int hoursAway(long nowMillis, long lastUpdateMillis) {
        if (lastUpdateMillis <= 0L || nowMillis <= lastUpdateMillis) {
            return 0;
        }
        return (int) Math.min((nowMillis - lastUpdateMillis) / MILLIS_PER_HOUR, MAX_CATCH_UP_HOURS);
    }

    public static long getReleased() {
        return RELEASED.sum();
    }

    public static boolean isBroken() {
        return broken;
    }

    static void resetBroken() {
        broken = false;
    }
}
