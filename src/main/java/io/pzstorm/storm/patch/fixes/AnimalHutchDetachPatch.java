package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;
import zombie.characters.animals.IsoAnimal;

/**
 * Clears a hand-carried animal's link to the inventory that held it once a coop accepts it.
 *
 * <p>{@code AnimalInventoryItem.update} points the held animal's {@code IsoObject.container} at the
 * holding inventory. {@code IsoHutch.addAnimalInside(IsoAnimal, boolean)} takes the same instance
 * into the coop and never clears that field, and {@code releaseAnimal} later puts her back in the
 * world with it still set. The stale link makes {@code AnimalData.grow} treat her as held, routes a
 * released hen's eggs into the carrier's inventory, and re-adds the carrier's items to {@code
 * processItems} on every release.
 *
 * <p>The exit advice runs {@link AnimalHolderDetach#detach(Object)} when the add returns true. The
 * 1-arg overload and {@code HutchAddFallback.addInsideOrRelease} both reach the 2-arg method.
 * Server-only. {@code AnimalContainerGrowFix} heals the same link at grow time in both JVMs.
 */
public class AnimalHutchDetachPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalhutchdetach.";

    public AnimalHutchDetachPatch() {
        super("zombie.iso.objects.IsoHutch");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "HutchEnterDetachAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("addAnimalInside")
                                        .and(
                                                ElementMatchers.takesArguments(
                                                        IsoAnimal.class, boolean.class))
                                        .and(ElementMatchers.returns(boolean.class))));
    }
}
