package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Keeps a client from building its own copy of a nest-box hen from chunk bytes. See {@link
 * HutchNestBoxClientSync#dropLoadedNestHen}. Client-only, because the copy exists only in the
 * client's chunk load and no server packet can reach an animal the client never registered.
 * Re-check {@code IsoHutch.load} and {@code IsoHutch.NestBox.load} on every PZ update.
 */
public class HutchNestBoxClientLoadPatch extends StormClassTransformer {

    private static final String ADVICE =
            "io.pzstorm.storm.advice.hutchnestboxclientload.NestBoxLoadAdvice";

    public HutchNestBoxClientLoadPatch() {
        super("zombie.iso.objects.IsoHutch$NestBox");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("load")
                                        .and(ElementMatchers.takesArguments(2))
                                        .and(
                                                ElementMatchers.takesArgument(
                                                        0,
                                                        ElementMatchers.named(
                                                                "java.nio.ByteBuffer")))
                                        .and(ElementMatchers.takesArgument(1, int.class))));
    }
}
