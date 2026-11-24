package io.pzstorm.storm.advice.client.texturedownscale;

import io.pzstorm.storm.advice.client.texturecompress.StormTextureCompress;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;

/** Advice for {@code FileTask_LoadImageData.call}, which runs on a file worker thread. */
public class LoadImageDataShrinkAdvice {

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(
            @Advice.FieldValue("imageName") String imageName,
            @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object result) {
        result = WorkerTextureDownscale.shrink(imageName, result);
        StormTextureCompress.precompress(result);
    }
}
