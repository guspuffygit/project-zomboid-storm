package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Releases the hens in a coop's nest boxes when the coop leaves the world or is destroyed. See
 * {@link HutchNestBoxRelease}. Server-only. Re-check on every PZ update whether {@code
 * IsoHutch.removeFromWorld} and {@code releaseAllAnimals} still skip nest-box hens, and that the
 * private {@code releaseAnimal(IsoGridSquare, IsoAnimal)} still exists.
 */
public class HutchNestBoxReleasePatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.hutchnestboxrelease.";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public HutchNestBoxReleasePatch() {
        super(HutchAddFallbackPatch.HUTCH);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                        Advice.to(
                                        typePool.describe(PKG + "HutchRemoveFromWorldAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named("removeFromWorld")
                                                .and(ElementMatchers.takesArguments(0))))
                .visit(
                        Advice.to(
                                        typePool.describe(PKG + "HutchReleaseAllAnimalsAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named("releaseAllAnimals")
                                                .and(ElementMatchers.takesArguments(0))));
    }
}
