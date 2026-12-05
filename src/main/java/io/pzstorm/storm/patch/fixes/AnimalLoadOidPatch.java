package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Hands the onlineID saved with an animal record to {@link AnimalOidContinuity#recordSaved}, so the
 * server can put the animal back on the id its clients restored from the same bytes.
 *
 * <p>Animal items, coops and nest boxes build a new {@code IsoAnimal} and load it, and {@code init}
 * allocates a fresh onlineID on the server. {@code IsoAnimal.load} then reads the saved id last and
 * applies it only on the client. Server-only. Re-check on every PZ update that the onlineID is
 * still the last field {@code IsoAnimal.load} reads.
 */
public class AnimalLoadOidPatch extends StormClassTransformer {

    private static final String ADVICE = "io.pzstorm.storm.advice.animalloadoid.AnimalLoadAdvice";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public AnimalLoadOidPatch() {
        super("zombie.characters.animals.IsoAnimal");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("load")
                                        .and(ElementMatchers.takesArguments(3))
                                        .and(
                                                ElementMatchers.takesArgument(
                                                        0,
                                                        ElementMatchers.named(
                                                                "java.nio.ByteBuffer")))));
    }
}
