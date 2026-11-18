package io.pzstorm.storm.patch.client;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Moves the texture size-limit downscale from the game thread to the file worker that
 * decoded the image.
 *
 * <p>Model and vehicle textures larger than the player's max-texture-size option are shrunk by
 * {@code TextureID.limitMaxSize}, which builds the image's mipmap chain on the CPU. Vanilla runs it
 * in {@code TextureID.setImageData}, on the game thread, when the finished file task is handed
 * back. Hitch reports showed about 840 ms of long frames in that mipmap loop across three sessions.
 *
 * <p>The advice on {@code FileTask_LoadImageData.call} runs the same downscale on the worker before
 * the image is returned. The game thread's {@code limitMaxSize} then finds the image within the
 * limit and returns it untouched. {@link TextureLoadRememberFlagsPatch} supplies the flags.
 *
 * <p>Why a client bytecode patch: the work sits between two Java methods of the asset loader with
 * no Lua event. Fail-soft: a failure logs once and vanilla shrinks on the game thread again.
 * Re-validate on each game update that {@code WorkerTextureDownscale.shrink} still mirrors {@code
 * TextureID.limitMaxSize} and that {@code FileTask_LoadImageData} still keeps its path in {@code
 * imageName}.
 */
public class LoadImageDataShrinkPatch extends StormClassTransformer {

    private static final String TARGET = "zombie.asset.FileTask_LoadImageData";
    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.texturedownscale.LoadImageDataShrinkAdvice";

    public LoadImageDataShrinkPatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription target = typePool.describe(TARGET).resolve();
        if (target.getDeclaredFields().filter(ElementMatchers.named("imageName")).isEmpty()) {
            throw new IllegalStateException(
                    "LoadImageDataShrinkPatch: FileTask_LoadImageData no longer declares"
                            + " imageName. Re-verify the patch against the current game source.");
        }
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(ElementMatchers.named("call").and(ElementMatchers.takesArguments(0))));
    }
}
