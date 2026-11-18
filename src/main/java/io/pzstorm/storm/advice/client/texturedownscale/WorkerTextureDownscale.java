package io.pzstorm.storm.advice.client.texturedownscale;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.lang.reflect.Field;
import java.util.concurrent.ConcurrentHashMap;
import zombie.core.Core;
import zombie.core.textures.ImageData;
import zombie.core.textures.MipMapLevel;
import zombie.core.textures.TextureID;
import zombie.core.utils.DirectBufferAllocator;
import zombie.core.utils.WrappedBuffer;

/**
 * Shrinks an oversized texture on the file worker that decoded it, so {@code
 * TextureID.limitMaxSize} finds it already within the limit when the game thread receives it.
 *
 * <p>{@link #remember} runs on the game thread when a load starts and records the size-limit flags
 * for the image path. {@link #shrink} runs on the worker and repeats the vanilla downscale.
 *
 * <p>Fail-soft: any failure disables both halves and vanilla shrinks on the game thread again.
 */
public class WorkerTextureDownscale {

    /** {@code TextureID} flags that carry a max-size option: models (128) and vehicles (256). */
    public static final int SIZE_LIMIT_FLAGS = 384;

    private static final int MAX_PENDING = 4096;

    public static final ConcurrentHashMap<String, Integer> PENDING_FLAGS =
            new ConcurrentHashMap<>();

    private static volatile Field flagsField;
    private static volatile boolean failed;

    public static void remember(Object asset) {
        if (failed) {
            return;
        }
        try {
            TextureID textureID = (TextureID) asset;
            Field field = flagsField;
            if (field == null) {
                field = TextureID.class.getDeclaredField("flags");
                field.setAccessible(true);
                flagsField = field;
            }
            int flags = field.getInt(textureID);
            if ((flags & SIZE_LIMIT_FLAGS) == 0 || textureID.getPath() == null) {
                return;
            }
            // Loads that never reach a worker leave their entry behind.
            if (PENDING_FLAGS.size() >= MAX_PENDING) {
                PENDING_FLAGS.clear();
            }
            PENDING_FLAGS.put(textureID.getPath().getPath(), flags);
        } catch (Throwable t) {
            disable(t);
        }
    }

    public static Object shrink(String imageName, Object result) {
        if (failed || imageName == null) {
            return result;
        }
        try {
            Integer flags = PENDING_FLAGS.remove(imageName);
            if (flags == null || !(result instanceof ImageData data)) {
                return result;
            }
            return shrink(data, Core.getInstance().getMaxTextureSizeFromFlags(flags));
        } catch (Throwable t) {
            disable(t);
            return result;
        }
    }

    /** Mirrors the downscale in {@code TextureID.limitMaxSize}. */
    static ImageData shrink(ImageData data, int maxSize) {
        if (data.data == null || (data.getWidth() <= maxSize && data.getHeight() <= maxSize)) {
            return data;
        }
        data.preserveTransparentColor = true;
        MipMapLevel level = data.getData();
        int levelIndex = 0;
        while (level.width > maxSize || level.height > maxSize) {
            level = data.getMipMapData(++levelIndex);
        }
        WrappedBuffer buffer = DirectBufferAllocator.allocate(level.getBuffer().capacity());
        level.getBuffer().rewind();
        buffer.getBuffer().put(level.getBuffer());
        buffer.getBuffer().rewind();
        ImageData shrunk =
                new ImageData(
                        data.getWidth() >> levelIndex, data.getHeight() >> levelIndex, buffer);
        shrunk.alphaPaddingDone = true;
        data.dispose();
        return shrunk;
    }

    private static void disable(Throwable t) {
        failed = true;
        PENDING_FLAGS.clear();
        LOGGER.error(
                "WorkerTextureDownscale: failed, texture size limits run on the game thread for"
                        + " the rest of this session",
                t);
    }
}
