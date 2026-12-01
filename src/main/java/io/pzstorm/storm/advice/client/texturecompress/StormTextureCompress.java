package io.pzstorm.storm.advice.client.texturecompress;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;
import zombie.core.textures.ImageData;
import zombie.core.textures.MipMapLevel;
import zombie.core.textures.TextureID;

/**
 * Compresses textures to DXT5 in Java so the graphics driver does not compress them inside {@code
 * glTexImage2D} on the render thread.
 *
 * <p>With the texture compression option on, vanilla uploads RGBA pixels with the generic
 * compressed format and the driver compresses them during the call. That takes about 130 ms for a
 * 2048x2048 page, and the game thread waits on the render thread for all of it.
 *
 * <p>{@link #precompress(Object)} runs on the file worker that decoded an image and encodes its top
 * level there. {@link #upload} replaces the {@code glTexImage2D} calls of {@code
 * TextureID.generateHwId}. It uploads the worker's blocks when it has them and otherwise encodes on
 * the spot, which still costs about a third of the driver's time. Images the encoder cannot take,
 * an unsupported driver, an AMD card and any failure all fall back to the vanilla call.
 *
 * <p>AMD cards are excluded because players on them saw textures drawn black. Mip levels under
 * {@link #MIN_PIXELS} keep the generic format, and a driver that does not resolve it to DXT5 leaves
 * the mip chain incomplete.
 *
 * <p>Off by default, so every texture takes the vanilla call. {@link #setEnabled(boolean)} and
 * {@link #stats()} are reachable through Java eval.
 */
public final class StormTextureCompress {

    private static final int GL_TEXTURE_2D = 3553;
    private static final int GL_RGBA = 6408;
    private static final int GL_UNSIGNED_BYTE = 5121;
    private static final int GL_COMPRESSED_RGBA = 34030;
    private static final int GL_COMPRESSED_RGBA_S3TC_DXT5 = 0x83F3;

    private static final int MIN_PIXELS = 64 * 64;
    private static final int MAX_PENDING = 64;

    private static final ArrayList<Pending> PENDING = new ArrayList<>();

    private static final AtomicLong PRECOMPRESSED = new AtomicLong();
    private static final AtomicLong PRECOMPRESS_NANOS = new AtomicLong();
    private static long uploadedPrecompressed;
    private static long uploadedEncodedNow;
    private static long encodeNowNanos;
    private static long uploadedVanilla;

    private static volatile boolean enabled = false;
    private static volatile boolean disabled;
    private static volatile Boolean supported;

    private record Pending(
            WeakReference<ByteBuffer> source, int width, int height, ByteBuffer blocks) {}

    private StormTextureCompress() {}

    /** Exit of the image file tasks, on a file worker thread. */
    public static void precompress(Object result) {
        if (disabled || !enabled || !TextureID.useCompression || Boolean.FALSE.equals(supported)) {
            return;
        }
        try {
            if (!(result instanceof ImageData image)) {
                return;
            }
            MipMapLevel level = image.data;
            if (level == null || level.isDisposed()) {
                return;
            }
            ByteBuffer source = level.getBuffer();
            if (!encodable(level.width, level.height, source)) {
                return;
            }
            synchronized (PENDING) {
                if (PENDING.size() >= MAX_PENDING) {
                    return;
                }
            }
            long start = System.nanoTime();
            ByteBuffer blocks = encode(source, level.width, level.height);
            PRECOMPRESS_NANOS.addAndGet(System.nanoTime() - start);
            PRECOMPRESSED.incrementAndGet();
            synchronized (PENDING) {
                PENDING.add(
                        new Pending(
                                new WeakReference<>(source), level.width, level.height, blocks));
            }
        } catch (Throwable t) {
            latchOff(t);
        }
    }

    /** Substitute for {@code GL11.glTexImage2D} in {@code TextureID.generateHwId}. */
    public static void upload(
            int target,
            int level,
            int internalFormat,
            int width,
            int height,
            int border,
            int format,
            int type,
            ByteBuffer pixels) {
        ByteBuffer blocks = null;
        try {
            if (pixels != null) {
                blocks = take(pixels, width, height);
            }
            if (enabled
                    && !disabled
                    && target == GL_TEXTURE_2D
                    && internalFormat == GL_COMPRESSED_RGBA
                    && format == GL_RGBA
                    && type == GL_UNSIGNED_BYTE
                    && border == 0
                    && supported()) {
                if (blocks != null) {
                    uploadedPrecompressed++;
                } else if (encodable(width, height, pixels)) {
                    long start = System.nanoTime();
                    blocks = encode(pixels, width, height);
                    encodeNowNanos += System.nanoTime() - start;
                    uploadedEncodedNow++;
                }
                if (blocks != null) {
                    GL13.glCompressedTexImage2D(
                            target, level, GL_COMPRESSED_RGBA_S3TC_DXT5, width, height, 0, blocks);
                    return;
                }
            }
        } catch (Throwable t) {
            latchOff(t);
        } finally {
            if (blocks != null) {
                MemoryUtil.memFree(blocks);
            }
        }
        uploadedVanilla++;
        GL11.glTexImage2D(
                target, level, internalFormat, width, height, border, format, type, pixels);
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static String stats() {
        int pending;
        synchronized (PENDING) {
            pending = PENDING.size();
        }
        return "precompressed="
                + PRECOMPRESSED.get()
                + " precompressMs="
                + PRECOMPRESS_NANOS.get() / 1_000_000L
                + " uploadedPrecompressed="
                + uploadedPrecompressed
                + " uploadedEncodedNow="
                + uploadedEncodedNow
                + " encodeNowMs="
                + encodeNowNanos / 1_000_000L
                + " uploadedVanilla="
                + uploadedVanilla
                + " pending="
                + pending
                + " enabled="
                + enabled
                + " disabled="
                + disabled;
    }

    private static boolean encodable(int width, int height, ByteBuffer pixels) {
        return pixels != null
                && Dxt5Encoder.encodable(width, height)
                && (long) width * height >= MIN_PIXELS
                && pixels.remaining() >= width * height * 4;
    }

    private static ByteBuffer encode(ByteBuffer pixels, int width, int height) {
        ByteBuffer blocks = MemoryUtil.memAlloc(Dxt5Encoder.encodedSize(width, height));
        try {
            Dxt5Encoder.encode(pixels, width, height, blocks);
            return blocks;
        } catch (Throwable t) {
            MemoryUtil.memFree(blocks);
            throw t;
        }
    }

    /** Hands over the worker's blocks for {@code pixels} and frees those whose image is gone. */
    private static ByteBuffer take(ByteBuffer pixels, int width, int height) {
        ByteBuffer found = null;
        synchronized (PENDING) {
            for (int i = PENDING.size() - 1; i >= 0; i--) {
                Pending pending = PENDING.get(i);
                ByteBuffer source = pending.source.get();
                if (source == pixels && found == null) {
                    PENDING.remove(i);
                    if (pending.width == width && pending.height == height) {
                        found = pending.blocks;
                    } else {
                        MemoryUtil.memFree(pending.blocks);
                    }
                } else if (source == null) {
                    PENDING.remove(i);
                    MemoryUtil.memFree(pending.blocks);
                }
            }
        }
        return found;
    }

    private static boolean supported() {
        Boolean known = supported;
        if (known == null) {
            known = detectSupport();
            supported = known;
        }
        return known;
    }

    private static boolean detectSupport() {
        String vendor = GL11.glGetString(GL11.GL_VENDOR);
        String renderer = GL11.glGetString(GL11.GL_RENDERER);
        boolean amd = isAmd(vendor, renderer);
        boolean s3tc = GL.getCapabilities().GL_EXT_texture_compression_s3tc;
        LOGGER.info(
                "Storm: Java texture compression {} (vendor={}, renderer={}, s3tc={})",
                s3tc && !amd ? "on" : "off",
                vendor,
                renderer,
                s3tc);
        return s3tc && !amd;
    }

    static boolean isAmd(String vendor, String renderer) {
        String v = vendor == null ? "" : vendor.toLowerCase(Locale.ROOT);
        String r = renderer == null ? "" : renderer.toLowerCase(Locale.ROOT);
        return v.startsWith("ati ")
                || v.startsWith("amd")
                || v.startsWith("advanced micro devices")
                || r.startsWith("amd ")
                || r.contains("radeon");
    }

    private static void latchOff(Throwable t) {
        disabled = true;
        LOGGER.error(
                "Storm: Java texture compression failed — the driver compresses textures for the"
                        + " rest of this session",
                t);
    }
}
