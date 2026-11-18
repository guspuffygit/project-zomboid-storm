package io.pzstorm.storm.advice.client.modelshadercache;

import net.bytebuddy.asm.Advice;
import zombie.core.skinnedmodel.shader.Shader;

/**
 * Advice for {@code Model.CreateShader}. A cache hit assigns {@code effect} on the calling thread
 * and skips the vanilla body, which blocks until the render thread has drained its whole invoke
 * queue. A miss runs vanilla and records the shader it resolved.
 */
public class ModelCreateShaderCacheAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.Argument(0) String name,
            @Advice.FieldValue("isStatic") boolean isStatic,
            @Advice.FieldValue(value = "effect", readOnly = false) Shader effect) {
        Shader cached = ModelShaderCache.get(name, isStatic);
        if (cached == null) {
            return false;
        }
        effect = cached;
        return true;
    }

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Enter boolean hit,
            @Advice.Argument(0) String name,
            @Advice.FieldValue("isStatic") boolean isStatic,
            @Advice.FieldValue("effect") Object effect) {
        if (!hit) {
            ModelShaderCache.put(name, isStatic, effect);
        }
    }
}
