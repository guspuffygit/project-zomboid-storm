package io.pzstorm.storm.patch.performance;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only, behind {@code -Dstorm.experimental.clientperf=true}. Gives a zombie with no model
 * and zero alpha its minimum simulation level. See {@link
 * io.pzstorm.storm.advice.zombiesimlevel.UnseenZombieSimLevel}.
 */
public class UnseenZombieSimLevelPatch extends StormClassTransformer {

    private static final String ADVICE =
            "io.pzstorm.storm.advice.zombiesimlevel.UnseenZombieSimLevelAdvice";

    public UnseenZombieSimLevelPatch() {
        super("zombie.MovingObjectUpdateScheduler");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("getUpdateSchedulerSimulationLevelForObject")
                                        .and(ElementMatchers.takesArguments(2))));
    }
}
