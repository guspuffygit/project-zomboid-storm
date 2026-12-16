package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Makes {@code zombie.characters.animals.AnimalZone.getJunctionsBetween} return no junctions for a
 * herd path that has none.
 *
 * <p>Vanilla creates {@code junctions} only when a path gets its first junction, and this method
 * reads the field without a null check:
 *
 * <pre>
 * NullPointerException: Cannot invoke "java.util.ArrayList.size()" because "this.junctions" is null
 *     at AnimalZone.getJunctionsBetween(AnimalZone.java:171)</pre>
 *
 * <p>The throw comes before the herd moves, so the same herd throws again on every virtual animal
 * pass. Each throw leaves the rest of that pass undone and skips the rest of {@code
 * IngameState.updateInternal}, which holds entity updates, animal sync, radio and {@code OnTick}.
 * Both callers already handle an empty result by walking on along the path.
 */
public class AnimalZoneNullJunctionsGuardPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalzonejunctions.";

    public AnimalZoneNullJunctionsGuardPatch() {
        super("zombie.characters.animals.AnimalZone");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "NullJunctionsGuardAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("getJunctionsBetween")
                                        .and(ElementMatchers.takesArguments(3))));
    }
}
