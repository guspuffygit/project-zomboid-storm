package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Unregisters the parent of an animal that grew up in a trailer. See {@link
 * AnimalTrailerGrowRelease}. Server-only. Re-check on every PZ update whether {@code
 * AnimalData.grow}'s vehicle branch still deletes the grown animal instead of the parent.
 */
public class AnimalTrailerGrowReleasePatch extends StormClassTransformer {

    private static final String ADVICE =
            "io.pzstorm.storm.advice.animaltrailergrow.AnimalTrailerGrowAdvice";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public AnimalTrailerGrowReleasePatch() {
        super("zombie.characters.animals.datas.AnimalData");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("grow")
                                        .and(ElementMatchers.takesArguments(String.class))));
    }
}
