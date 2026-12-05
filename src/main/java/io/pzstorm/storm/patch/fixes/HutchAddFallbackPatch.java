package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Routes the {@code IsoHutch.addAnimalInside(IsoAnimal)} call inside one vanilla method through
 * {@link HutchAddFallback#addInsideOrRelease}, so an animal the hutch refuses goes back into the
 * world. See {@link HutchAddFallback} for the bug.
 *
 * <p>Every type is matched by name and the helper is resolved through the type pool, because this
 * runs while {@code IsoHutch} itself is being transformed.
 */
public abstract class HutchAddFallbackPatch extends StormClassTransformer {

    static final String HUTCH = "zombie.iso.objects.IsoHutch";
    static final String HELPER = "io.pzstorm.storm.patch.fixes.HutchAddFallback";
    static final String HELPER_METHOD = "addInsideOrRelease";

    private final String callerMethod;

    protected HutchAddFallbackPatch(String className, String callerMethod) {
        super(className);
        this.callerMethod = callerMethod;
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        MethodDescription replacement =
                typePool.describe(HELPER)
                        .resolve()
                        .getDeclaredMethods()
                        .filter(ElementMatchers.named(HELPER_METHOD))
                        .getOnly();
        return builder.visit(
                MemberSubstitution.strict()
                        .method(
                                ElementMatchers.named("addAnimalInside")
                                        .and(ElementMatchers.takesArguments(1))
                                        .and(
                                                ElementMatchers.isDeclaredBy(
                                                        ElementMatchers.named(HUTCH))))
                        .replaceWith(replacement)
                        .on(ElementMatchers.named(callerMethod)));
    }
}
