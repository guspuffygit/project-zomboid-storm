package io.pzstorm.storm.advice.client.mainthread;

import io.pzstorm.storm.client.render.RendererHooks;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

/**
 * Fills and uploads the world map's visited texture. Vanilla writes each texel of the changed
 * rectangle with four single-byte puts and then uploads the whole texture, which is 64 MB on a
 * 501-cell-wide map. {@link #fill} writes each changed row with one bulk put, and {@link #upload}
 * sends only the rows and columns that changed since the last upload.
 *
 * <p>Texel bytes match vanilla. Red is 0 for a known unit and green is 0 for a visited one. A fill
 * the helper refuses is done by vanilla and marks the whole texture for upload.
 */
public final class StormVisitedTexture {

    private static final int BIT_VISITED = 1;
    private static final int BIT_KNOWN = 2;
    private static final int PAD = 1;
    private static final int UNPACK_ROW_LENGTH = 0x0CF2;

    /** The sixteen texel bytes of each packed byte of four units. */
    private static final byte[] TEXELS = new byte[256 * 16];

    static {
        for (int packed = 0; packed < 256; packed++) {
            for (int unit = 0; unit < 4; unit++) {
                int flags = packed >> (unit << 1) & 3;
                int out = packed * 16 + unit * 4;
                TEXELS[out] = (byte) ((flags & BIT_KNOWN) != 0 ? 0 : -1);
                TEXELS[out + 1] = (byte) ((flags & BIT_VISITED) != 0 ? 0 : -1);
                TEXELS[out + 2] = -1;
                TEXELS[out + 3] = -1;
            }
        }
    }

    private static final Object LOCK = new Object();
    private static WeakReference<ByteBuffer> uploaded = new WeakReference<>(null);
    private static boolean all = true;
    private static int dirtyX1 = Integer.MAX_VALUE;
    private static int dirtyY1 = Integer.MAX_VALUE;
    private static int dirtyX2 = Integer.MIN_VALUE;
    private static int dirtyY2 = Integer.MIN_VALUE;

    private static volatile boolean enabled = true;
    private static volatile boolean broken;
    private static volatile long fills;
    private static volatile long fullUploads;
    private static volatile long partUploads;
    private static volatile String last = "";

    private StormVisitedTexture() {}

    /**
     * @param span bytes per row of {@code visited}, four units to a byte
     * @param textureSpan texels per row of {@code texture}
     * @return false when vanilla must do the fill
     */
    public static boolean fill(
            byte[] visited,
            int span,
            ByteBuffer texture,
            int textureSpan,
            int x1,
            int y1,
            int x2,
            int y2) {
        if (broken || !enabled) {
            markAll();
            return false;
        }
        try {
            if (x1 > x2 || y1 > y2) {
                return true;
            }
            int width = x2 - x1 + 1;
            if (visited == null
                    || texture == null
                    || x1 < 0
                    || y1 < 0
                    || x2 / 4 >= span
                    || x2 / 4 + (long) y2 * span >= visited.length
                    || PAD + x2 >= textureSpan
                    || ((PAD + x2) + (long) (PAD + y2) * textureSpan) * 4 + 4
                            > texture.capacity()) {
                markAll();
                return false;
            }
            long start = System.nanoTime();
            byte[] row = new byte[width * 4];
            int wholeFrom = (x1 + 3) & ~3;
            int wholeTo = (x2 + 1) & ~3;
            for (int y = y1; y <= y2; y++) {
                int rowStart = y * span;
                int out = 0;
                int x = x1;
                while (x <= x2) {
                    if (x >= wholeFrom && x < wholeTo) {
                        int packed = visited[rowStart + (x >> 2)] & 0xFF;
                        System.arraycopy(TEXELS, packed * 16, row, out, 16);
                        out += 16;
                        x += 4;
                        continue;
                    }
                    int flags = visited[rowStart + (x >> 2)] >> ((x & 3) << 1) & 3;
                    row[out] = (byte) ((flags & BIT_KNOWN) != 0 ? 0 : -1);
                    row[out + 1] = (byte) ((flags & BIT_VISITED) != 0 ? 0 : -1);
                    row[out + 2] = -1;
                    row[out + 3] = -1;
                    out += 4;
                    x++;
                }
                texture.put(((PAD + x1) + (PAD + y) * textureSpan) * 4, row, 0, row.length);
            }
            synchronized (LOCK) {
                dirtyX1 = Math.min(dirtyX1, PAD + x1);
                dirtyY1 = Math.min(dirtyY1, PAD + y1);
                dirtyX2 = Math.max(dirtyX2, PAD + x2);
                dirtyY2 = Math.max(dirtyY2, PAD + y2);
            }
            fills++;
            last =
                    "fill "
                            + width
                            + "x"
                            + (y2 - y1 + 1)
                            + " "
                            + (System.nanoTime() - start) / 1000L
                            + "us";
            return true;
        } catch (Throwable t) {
            broken = true;
            markAll();
            return false;
        }
    }

    public static void markAll() {
        synchronized (LOCK) {
            all = true;
        }
    }

    /** Stands in for the {@code glTexImage2D} call of {@code updateVisitedTexture}. */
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
        int x1;
        int y1;
        int x2;
        int y2;
        boolean full;
        synchronized (LOCK) {
            full = all || broken || !enabled || uploaded.get() != pixels;
            x1 = dirtyX1;
            y1 = dirtyY1;
            x2 = dirtyX2;
            y2 = dirtyY2;
            all = false;
            dirtyX1 = Integer.MAX_VALUE;
            dirtyY1 = Integer.MAX_VALUE;
            dirtyX2 = Integer.MIN_VALUE;
            dirtyY2 = Integer.MIN_VALUE;
        }
        if (!full && (x1 > x2 || y1 > y2)) {
            return;
        }
        if (!full && (x1 < 0 || y1 < 0 || x2 >= width || y2 >= height)) {
            full = true;
        }
        RendererHooks hooks = RendererHooks.get();
        if (full) {
            GL11.glTexImage2D(
                    target, level, internalFormat, width, height, border, format, type, pixels);
            synchronized (LOCK) {
                uploaded = new WeakReference<>(pixels);
            }
            fullUploads++;
            if (hooks.tracksTextureUploads()) {
                hooks.textureUploaded(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            }
            return;
        }
        ByteBuffer rows = pixels.duplicate();
        rows.limit(rows.capacity());
        rows.position((x1 + y1 * width) * 4);
        GL11.glPixelStorei(UNPACK_ROW_LENGTH, width);
        try {
            GL11.glTexSubImage2D(
                    target, level, x1, y1, x2 - x1 + 1, y2 - y1 + 1, format, type, rows);
        } finally {
            GL11.glPixelStorei(UNPACK_ROW_LENGTH, 0);
        }
        partUploads++;
        if (hooks.tracksTextureUploads()) {
            hooks.textureRegionUploaded(
                    GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),
                    MemoryUtil.memAddress(rows),
                    width,
                    x1,
                    y1,
                    x2 - x1 + 1,
                    y2 - y1 + 1);
        }
    }

    public static void setEnabled(boolean on) {
        enabled = on;
        markAll();
    }

    public static String stats() {
        return "fills="
                + fills
                + " fullUploads="
                + fullUploads
                + " partUploads="
                + partUploads
                + " enabled="
                + enabled
                + " broken="
                + broken
                + " last=["
                + last
                + "]";
    }
}
