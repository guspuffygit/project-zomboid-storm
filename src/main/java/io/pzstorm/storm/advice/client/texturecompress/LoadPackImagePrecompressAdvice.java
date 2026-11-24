package io.pzstorm.storm.advice.client.texturecompress;

import net.bytebuddy.asm.Advice;

/** Advice for {@code FileTask_LoadPackImage.call}, which runs on a file worker thread. */
public class LoadPackImagePrecompressAdvice {

    @Advice.OnMethodExit
    public static void onExit(@Advice.Return Object result) {
        StormTextureCompress.precompress(result);
    }
}
