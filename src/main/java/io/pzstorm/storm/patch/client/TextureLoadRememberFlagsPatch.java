package io.pzstorm.storm.patch.client;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. First half of the worker-side texture downscale, see {@link
 * LoadImageDataShrinkPatch}. Records each starting texture load's size-limit flags, because the
 * file task that decodes the image carries only its path.
 */
public class TextureLoadRememberFlagsPatch extends StormClassTransformer {

    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.texturedownscale.TextureLoadRememberFlagsAdvice";

    public TextureLoadRememberFlagsPatch() {
        super("zombie.core.textures.TextureIDAssetManager");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("startLoading")
                                        .and(ElementMatchers.takesArguments(1))));
    }
}
