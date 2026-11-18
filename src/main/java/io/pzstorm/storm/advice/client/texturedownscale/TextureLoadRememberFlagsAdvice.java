package io.pzstorm.storm.advice.client.texturedownscale;

import net.bytebuddy.asm.Advice;

/** Advice for {@code TextureIDAssetManager.startLoading}. */
public class TextureLoadRememberFlagsAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.Argument(0) Object asset) {
        WorkerTextureDownscale.remember(asset);
    }
}
