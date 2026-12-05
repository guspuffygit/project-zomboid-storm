package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Hands the onlineID saved with an animal item to {@link AnimalOidContinuity#recordSaved}, so the
 * server can put the animal back on the id its clients restored from the same bytes.
 *
 * <p>{@code AnimalInventoryItem.load} builds a new {@code IsoAnimal}, whose {@code init} allocates
 * a fresh onlineID on the server. {@code IsoAnimal.load} then reads the saved id last and applies
 * it only on the client. Server-only. Re-check on every PZ update that the onlineID is still the
 * last field {@code IsoAnimal.load} reads and that {@code AnimalInventoryItem.load} reads nothing
 * after it.
 */
public class AnimalItemOidPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalitemoid.";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public AnimalItemOidPatch() {
        super("zombie.inventory.types.AnimalInventoryItem");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "AnimalItemLoadAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("load")
                                        .and(ElementMatchers.takesArguments(2))
                                        .and(
                                                ElementMatchers.takesArgument(
                                                        0,
                                                        ElementMatchers.named(
                                                                "java.nio.ByteBuffer")))));
    }
}
