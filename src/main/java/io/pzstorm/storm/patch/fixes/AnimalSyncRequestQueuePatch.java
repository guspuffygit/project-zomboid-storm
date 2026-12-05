package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Keeps clients' animal requests until the server answers them. See {@link AnimalSyncRequestQueue}.
 * Server-only. Re-check {@code AnimalSynchronizationManager.setRequested} and {@code
 * sendUpdateToClient} on every PZ update.
 */
public class AnimalSyncRequestQueuePatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalsyncrequest.";

    public AnimalSyncRequestQueuePatch() {
        super("zombie.popman.animal.AnimalSynchronizationManager");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                        Advice.to(typePool.describe(PKG + "SetRequestedAdvice").resolve(), locator)
                                .on(
                                        ElementMatchers.named("setRequested")
                                                .and(ElementMatchers.takesArguments(2))))
                .visit(
                        Advice.to(
                                        typePool.describe(PKG + "SendUpdateToClientAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named("sendUpdateToClient")
                                                .and(ElementMatchers.takesArguments(3))));
    }
}
