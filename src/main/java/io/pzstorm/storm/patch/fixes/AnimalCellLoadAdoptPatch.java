package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Puts animals in a loading cell's containers back on their saved onlineIDs before any client can
 * be sent the cell. See {@link AnimalOidContinuity#adoptCellAnimals}.
 *
 * <p>{@code ServerChunkLoader}'s loader thread builds the chunks, and {@code IsoAnimal.init} gives
 * every crated animal a fresh onlineID there. The main thread then calls {@code Load2}, whose
 * {@code RecalcAll2} sets {@code isLoaded}. Only after that does {@code ServerMap.getChunk} return
 * the chunks, and {@code PlayerDownloadServer.update} (later in the same main-loop pass) serializes
 * them for clients. Server-only. Re-check on every PZ update that {@code Load2} still runs before
 * {@code isLoaded} is set and that nothing serves a chunk before {@code ServerMap.getChunk} returns
 * it.
 */
public class AnimalCellLoadAdoptPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalcellload.";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public AnimalCellLoadAdoptPatch() {
        super("zombie.network.ServerMap$ServerCell");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "AnimalCellLoadAdvice").resolve(), locator)
                        .on(ElementMatchers.named("Load2").and(ElementMatchers.takesArguments(0))));
    }
}
