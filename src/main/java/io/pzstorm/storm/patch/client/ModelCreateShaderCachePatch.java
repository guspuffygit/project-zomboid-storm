package io.pzstorm.storm.patch.client;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Stops {@code Model.CreateShader} from stalling the game thread behind the render
 * thread's upload queue.
 *
 * <p>Vanilla resolves a model's shader with a blocking {@code RenderThread.invokeOnRenderContext}.
 * The render thread drains its invoke queue first in, first out with no budget, so the game thread
 * waits for every texture upload queued ahead of it. Each new vehicle, ground-item icon and static
 * model pays that wait, although the client only ever holds about a dozen distinct shaders and
 * {@code ShaderManager} would return one it already has. Hitch reports showed 22 long frames in one
 * session parked in this call.
 *
 * <p>The advice keeps the shaders already resolved, keyed by name and static flag. A hit assigns
 * {@code effect} on the calling thread. A miss runs vanilla, so the first use of each shader still
 * compiles on the render thread exactly as before.
 *
 * <p>Why a client bytecode patch: the wait is inside a Java method on the model load path, with no
 * Lua event around it. Fail-soft: a cache failure logs once and every later call runs vanilla.
 * Re-validate on each game update that {@code CreateShader(String)} still assigns {@code effect}
 * from {@code ShaderManager.getOrCreateShader(name, isStatic, false)} and that {@code
 * ShaderManager} still never removes a shader.
 */
public class ModelCreateShaderCachePatch extends StormClassTransformer {

    private static final String TARGET = "zombie.core.skinnedmodel.model.Model";
    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.modelshadercache.ModelCreateShaderCacheAdvice";

    public ModelCreateShaderCachePatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription target = typePool.describe(TARGET).resolve();
        if (target.getDeclaredMethods()
                .filter(
                        ElementMatchers.named("CreateShader")
                                .and(ElementMatchers.takesArguments(String.class)))
                .isEmpty()) {
            throw new IllegalStateException(
                    "ModelCreateShaderCachePatch: Model no longer declares CreateShader(String)."
                            + " Re-verify the patch against the current game source.");
        }
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("CreateShader")
                                        .and(ElementMatchers.takesArguments(String.class))));
    }
}
