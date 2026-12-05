package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Makes the server always send {@code DropAnimal} when an animal item is put on the ground.
 *
 * <p>{@code IsoGridSquare.AddWorldInventoryItem(InventoryItem, x, y, h, transmit, synchSpawn)}
 * turns an {@code AnimalInventoryItem} into a new world {@code IsoAnimal} under the held animal's
 * onlineID. In that branch {@code transmit} only gates the {@code AnimalCommand DropAnimal} packet,
 * which is the one message that tells clients to swap their held copy for the world animal. {@code
 * ISDropWorldItemAction} (line 86) and {@code IsoGameCharacter.createFallingItem} pass {@code
 * false}. The client then keeps the held copy under that onlineID, applies the world animal's
 * updates to it, and never adds it to its object list, so the animal is invisible until a relog or
 * a chunk reload.
 *
 * <p>The enter advice flips {@code transmit} to {@code true} for animal items on the server. No
 * other code in the method reads {@code transmit}, so nothing else changes and the packet is never
 * sent twice. Server-only. Re-check the {@code transmit} uses in that method on every PZ update.
 */
public class AnimalDropBroadcastPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animaldropbroadcast.";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public AnimalDropBroadcastPatch() {
        super("zombie.iso.IsoGridSquare");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "AnimalDropBroadcastAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("AddWorldInventoryItem")
                                        .and(ElementMatchers.takesArguments(6))
                                        .and(
                                                ElementMatchers.takesArgument(
                                                        0,
                                                        ElementMatchers.named(
                                                                "zombie.inventory.InventoryItem")))));
    }
}
