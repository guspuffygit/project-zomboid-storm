package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Frees the onlineIDs of animals in containers when their chunk unloads on the server. See {@link
 * AnimalOidContinuity#releaseContainedAnimals}.
 *
 * <p>Every chunk load runs {@code AnimalInventoryItem.load}, which registers a new {@code
 * IsoAnimal} in {@code AnimalInstanceManager}. {@code IsoChunk.removeFromWorld} unregisters animals
 * only when {@code GameClient.client}, so the server keeps the old instance forever and its id
 * stays taken. Server-only. Re-check {@code IsoChunk.removeFromWorld} on every PZ update in case
 * vanilla starts releasing these itself.
 */
public class AnimalChunkUnloadReleasePatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalchunkunload.";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public AnimalChunkUnloadReleasePatch() {
        super("zombie.iso.IsoChunk");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "AnimalChunkUnloadAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("removeFromWorld")
                                        .and(ElementMatchers.takesArguments(0))));
    }
}
