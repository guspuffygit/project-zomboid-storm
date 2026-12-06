package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Keeps animal updates past the 150-per-packet cap owed until they are sent, and rotates the start
 * of each client's scan. See {@link AnimalSyncFairScan}. Server-only. Re-check {@code
 * AnimalSynchronizationManager.sendUpdateToClient} on every PZ update: the outer call must still
 * pass {@code receivedToSend}, an {@code extraUpdate} flag must still skip {@code Check()} and
 * survive a loss to the cap, and the overflow call's argument decides whether the patch acts.
 */
public class AnimalSyncFairScanPatch extends StormClassTransformer {

    public AnimalSyncFairScanPatch() {
        super("zombie.popman.animal.AnimalSynchronizationManager");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(
                                typePool.describe(
                                                "io.pzstorm.storm.advice.animalsyncfairscan."
                                                        + "SendUpdateToClientFairAdvice")
                                        .resolve(),
                                locator)
                        .on(
                                ElementMatchers.named("sendUpdateToClient")
                                        .and(ElementMatchers.takesArguments(3))));
    }
}
