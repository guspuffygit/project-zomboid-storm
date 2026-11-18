package io.pzstorm.storm.advice.client.modelshadercache;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.util.concurrent.ConcurrentHashMap;
import zombie.core.skinnedmodel.shader.Shader;

/**
 * Shaders {@code Model.CreateShader} has already resolved, keyed by shader name and the model's
 * static flag. {@code ShaderManager} never removes a shader, so an entry stays valid for the life
 * of the client.
 *
 * <p>Fail-soft: any failure disables the cache and every later call runs vanilla.
 */
public class ModelShaderCache {

    public static final ConcurrentHashMap<String, Shader> SHADERS = new ConcurrentHashMap<>();

    private static volatile boolean failed;

    public static Shader get(String name, boolean isStatic) {
        if (failed || name == null) {
            return null;
        }
        try {
            return SHADERS.get(key(name, isStatic));
        } catch (Throwable t) {
            disable(t);
            return null;
        }
    }

    public static void put(String name, boolean isStatic, Object effect) {
        if (failed || name == null || !(effect instanceof Shader shader)) {
            return;
        }
        try {
            // A no-OpenGL run leaves the previous effect in place, so only a matching shader
            // counts.
            if (name.equals(shader.getName()) && shader.isStatic() == isStatic) {
                SHADERS.putIfAbsent(key(name, isStatic), shader);
            }
        } catch (Throwable t) {
            disable(t);
        }
    }

    static String key(String name, boolean isStatic) {
        return (isStatic ? "s|" : "a|") + name;
    }

    private static void disable(Throwable t) {
        failed = true;
        LOGGER.error(
                "ModelShaderCache: lookup failed, reverting to vanilla Model.CreateShader for the"
                        + " rest of this session",
                t);
    }
}
