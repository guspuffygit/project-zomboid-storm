package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Stops an item-held animal's removal from freezing every other item in the container that holds
 * it. See {@link AnimalHolderDetach}.
 *
 * <p>{@code AnimalInventoryItem.update} points the held animal's {@code IsoObject.container} field
 * at the holding container, a player inventory or a crate. {@code IsoObject.removeFromWorld} treats
 * that field as the object's own container and calls {@code removeItemsFromProcessItems()} on it.
 * So when a held animal leaves the world, every item in the holder stops updating: sibling animals
 * stop ageing, eating, drinking and breeding until a chunk reload re-adds them. The removals that
 * reach this are the grow of a held animal ({@code AnimalContainerGrowFix} and vanilla {@code
 * AnimalData.grow}), the put-down in {@code AddWorldInventoryItem} and the client's {@code
 * DropAnimal} handler, which both remove the held copy, and the client's delete of a held copy.
 *
 * <p>The enter advice of {@code IsoAnimal.removeFromWorld()} clears the field first. An animal
 * whose item is still in a container gets it back on its next {@code update}. Runs in both JVMs,
 * because the client's {@code DropAnimal} handler hits the same path on the player's own inventory
 * and only a client patch can reach it. Re-check {@code IsoObject.removeFromWorld} and every reader
 * of an animal's {@code container} on each PZ update.
 */
public class AnimalHolderDetachPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalholderdetach.";

    public AnimalHolderDetachPatch() {
        super("zombie.characters.animals.IsoAnimal");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "AnimalHolderDetachAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("removeFromWorld")
                                        .and(ElementMatchers.takesArguments(0))));
    }
}
