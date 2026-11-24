package io.pzstorm.storm.patch.performance;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. Encodes a texture pack page to DXT5 on the file worker that decoded it, so {@code
 * StormTextureCompress.upload} has the blocks ready when the render thread creates the texture.
 * Loose image files get the same call from {@code LoadImageDataShrinkAdvice}.
 *
 * <p>Fail-soft: a failure logs once and the driver compresses textures again. Re-validate on a game
 * update that {@code FileTask_LoadPackImage.call} still returns the decoded {@code ImageData}.
 */
public class LoadPackImagePrecompressPatch extends StormClassTransformer {

    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.texturecompress.LoadPackImagePrecompressAdvice";

    public LoadPackImagePrecompressPatch() {
        super("zombie.asset.FileTask_LoadPackImage");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(ElementMatchers.named("call").and(ElementMatchers.takesArguments(0))));
    }
}
