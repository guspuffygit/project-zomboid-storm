package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Skips {@code IsoHutch.addEgg} while the coop has no position for the laying hen, so she stays in
 * her nest box. See {@link HutchNestBoxStay}. Server-only. Re-check on every PZ update that {@code
 * addEgg} is still the only caller of {@code removeAnimalFromNestBox} and that {@link
 * HutchNestBoxStay#hasPositionFor} still matches {@code addAnimalInside}.
 */
public class HutchNestBoxStayPatch extends StormClassTransformer {

    private static final String ADVICE =
            "io.pzstorm.storm.advice.hutchnestboxstay.HutchNestBoxStayAdvice";

    public HutchNestBoxStayPatch() {
        super(HutchAddFallbackPatch.HUTCH);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("addEgg")
                                        .and(ElementMatchers.takesArguments(1))));
    }
}
