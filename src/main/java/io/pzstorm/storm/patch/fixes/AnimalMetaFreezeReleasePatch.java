package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Attaches exit advice to the private {@code zombie.iso.areas.DesignationZone.checkStreamed()} that
 * releases animals left frozen in a loaded zone. The fix logic lives in {@link
 * AnimalMetaFreezeRelease}.
 *
 * <h2>The bug this patches</h2>
 *
 * <p>{@code AnimalManagerMain.fromWorker} sets {@code IsoAnimal.fromMeta} on every animal it puts
 * back into an animal zone. While the flag is set, {@code IsoAnimal.updateInternal} skips its whole
 * body: the animal does not move, age or eat, and it is never queued for client sync, so no player
 * can see it. Only {@code IsoAnimal.updateStatsAway} clears the flag, and vanilla calls it only
 * from {@code DesignationZoneAnimal.doMeta}, which {@code checkStreamed} runs once when the zone
 * goes from not loaded to loaded and only for animals standing on the zone's squares at that
 * moment.
 *
 * <p>An animal that carries the flag and misses that one pass stays frozen until the zone unloads
 * and loads again. Cell warming opens the window. A cell that finishes loading and goes warm before
 * the next 2.5 s zone poll has its animals taken off their squares, so the poll flips the zone to
 * loaded and catches up nobody. The warm cell keeps its squares, so the zone never unloads, and the
 * animals come back frozen when the cell wakes. Vanilla reaches the same state when a cell unloads
 * and reloads between two polls.
 *
 * <h2>Why {@code checkStreamed()}</h2>
 *
 * <p>It runs for every zone on vanilla's own poll, directly before {@code check()} rebuilds the
 * zone's animal list. On exit of a pass that ran {@code doMeta}, no animal in the list still
 * carries the flag, so the fix never ages an animal twice. A stranded animal is released one poll
 * after it appears in the list.
 *
 * <h2>Registration</h2>
 *
 * <p>Server-only: {@code fromWorker} never runs on a multiplayer client. A throw in the fix latches
 * it off and vanilla behaviour resumes. Re-check on each game update that {@code updateStatsAway}
 * is still the only writer that clears {@code fromMeta} and that {@code doMeta} still runs inside
 * {@code checkStreamed}.
 */
public class AnimalMetaFreezeReleasePatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalmetafreeze.";

    public AnimalMetaFreezeReleasePatch() {
        super("zombie.iso.areas.DesignationZone");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "ZoneCheckStreamedAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("checkStreamed")
                                        .and(ElementMatchers.takesArguments(0))));
    }
}
