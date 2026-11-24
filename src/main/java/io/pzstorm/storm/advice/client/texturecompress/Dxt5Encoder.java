package io.pzstorm.storm.advice.client.texturecompress;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

/**
 * Encodes RGBA8 pixels as DXT5 (BC3) blocks.
 *
 * <p>Each 4x4 block stores two alpha endpoints with 3-bit indices and two RGB565 endpoints with
 * 2-bit indices. The colour endpoints are the corners of the bounding box of the block's visible
 * pixels, with a channel's ends swapped when it falls as the widest channel rises. Fully
 * transparent pixels do not widen the box, so a sprite edge keeps the colours of its visible
 * pixels. A block of one or two colours comes out exact up to RGB565 rounding.
 */
public final class Dxt5Encoder {

    private static final ThreadLocal<int[]> ROWS = new ThreadLocal<>();
    private static final ThreadLocal<long[]> BLOCKS = new ThreadLocal<>();

    private Dxt5Encoder() {}

    public static boolean encodable(int width, int height) {
        return width >= 4 && height >= 4 && (width & 3) == 0 && (height & 3) == 0;
    }

    public static int encodedSize(int width, int height) {
        return (width / 4) * (height / 4) * 16;
    }

    /**
     * Reads {@code width * height} RGBA pixels from the position of {@code src} and writes the
     * blocks from the position of {@code dst}. Neither buffer's position or limit moves.
     */
    public static void encode(ByteBuffer src, int width, int height, ByteBuffer dst) {
        IntBuffer pixels = src.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        LongBuffer blocks = dst.duplicate().order(ByteOrder.LITTLE_ENDIAN).asLongBuffer();
        int bands = height / 4;
        for (int band = 0; band < bands; band++) {
            encodeBand(pixels, blocks, width, band);
        }
    }

    private static void encodeBand(IntBuffer pixels, LongBuffer blocks, int width, int band) {
        int[] rows = ROWS.get();
        if (rows == null || rows.length < width * 4) {
            rows = new int[width * 4];
            ROWS.set(rows);
        }
        int blocksWide = width / 4;
        long[] out = BLOCKS.get();
        if (out == null || out.length < blocksWide * 2) {
            out = new long[blocksWide * 2];
            BLOCKS.set(out);
        }
        pixels.get(band * 4 * width, rows, 0, width * 4);
        for (int bx = 0; bx < blocksWide; bx++) {
            encodeBlock(rows, bx * 4, width, out, bx * 2);
        }
        blocks.put(band * blocksWide * 2, out, 0, blocksWide * 2);
    }

    private static void encodeBlock(int[] rows, int x, int stride, long[] out, int o) {
        int alphaMin = 255;
        int alphaMax = 0;
        int minR = 255;
        int minG = 255;
        int minB = 255;
        int maxR = 0;
        int maxG = 0;
        int maxB = 0;
        int first = rows[x];
        boolean uniform = true;
        for (int y = 0; y < 4; y++) {
            int row = y * stride + x;
            for (int i = row; i < row + 4; i++) {
                int p = rows[i];
                uniform &= p == first;
                int a = p >>> 24;
                if (a < alphaMin) {
                    alphaMin = a;
                }
                if (a > alphaMax) {
                    alphaMax = a;
                }
                if (a != 0) {
                    int r = p & 255;
                    int g = (p >>> 8) & 255;
                    int b = (p >>> 16) & 255;
                    if (r < minR) {
                        minR = r;
                    }
                    if (r > maxR) {
                        maxR = r;
                    }
                    if (g < minG) {
                        minG = g;
                    }
                    if (g > maxG) {
                        maxG = g;
                    }
                    if (b < minB) {
                        minB = b;
                    }
                    if (b > maxB) {
                        maxB = b;
                    }
                }
            }
        }

        if (uniform || alphaMax == 0) {
            long colour = to565(first & 255, (first >>> 8) & 255, (first >>> 16) & 255);
            long alpha = alphaMax == 0 ? 0L : alphaMax;
            out[o] = alpha | (alpha << 8);
            out[o + 1] = colour | (colour << 16);
            return;
        }

        long alphaBits = 0L;
        if (alphaMax != alphaMin) {
            int range = alphaMax - alphaMin;
            int shift = 0;
            for (int y = 0; y < 4; y++) {
                int row = y * stride + x;
                for (int i = row; i < row + 4; i++) {
                    int step = (((rows[i] >>> 24) - alphaMin) * 7 + (range >> 1)) / range;
                    long index = step == 7 ? 0 : step == 0 ? 1 : 8 - step;
                    alphaBits |= index << shift;
                    shift += 3;
                }
            }
        }
        out[o] = alphaMax | ((long) alphaMin << 8) | (alphaBits << 16);

        int rangeR = maxR - minR;
        int rangeG = maxG - minG;
        int rangeB = maxB - minB;
        if ((rangeR != 0 ? 1 : 0) + (rangeG != 0 ? 1 : 0) + (rangeB != 0 ? 1 : 0) > 1) {
            int midR = (minR + maxR) >> 1;
            int midG = (minG + maxG) >> 1;
            int midB = (minB + maxB) >> 1;
            int covRG = 0;
            int covRB = 0;
            int covGB = 0;
            for (int y = 0; y < 4; y++) {
                int row = y * stride + x;
                for (int i = row; i < row + 4; i++) {
                    int p = rows[i];
                    if (p >>> 24 != 0) {
                        int r = (p & 255) - midR;
                        int g = ((p >>> 8) & 255) - midG;
                        int b = ((p >>> 16) & 255) - midB;
                        covRG += r * g;
                        covRB += r * b;
                        covGB += g * b;
                    }
                }
            }

            // The widest channel runs min to max. Each other channel runs against it when the
            // two fall and rise in opposition.
            boolean flipR;
            boolean flipG;
            boolean flipB;
            if (rangeG >= rangeR && rangeG >= rangeB) {
                flipG = false;
                flipR = covRG < 0;
                flipB = covGB < 0;
            } else if (rangeR >= rangeB) {
                flipR = false;
                flipG = covRG < 0;
                flipB = covRB < 0;
            } else {
                flipB = false;
                flipR = covRB < 0;
                flipG = covGB < 0;
            }
            if (flipR) {
                int t = minR;
                minR = maxR;
                maxR = t;
            }
            if (flipG) {
                int t = minG;
                minG = maxG;
                maxG = t;
            }
            if (flipB) {
                int t = minB;
                minB = maxB;
                maxB = t;
            }
        }

        int c0 = to565(maxR, maxG, maxB);
        int c1 = to565(minR, minG, minB);
        long colourBits = 0L;
        if (c0 != c1) {
            int r1 = red(c1);
            int g1 = green(c1);
            int b1 = blue(c1);
            int dr = red(c0) - r1;
            int dg = green(c0) - g1;
            int db = blue(c0) - b1;
            int length = dr * dr + dg * dg + db * db;
            int shift = 0;
            for (int y = 0; y < 4; y++) {
                int row = y * stride + x;
                for (int i = row; i < row + 4; i++) {
                    int p = rows[i];
                    int dot =
                            ((p & 255) - r1) * dr
                                    + (((p >>> 8) & 255) - g1) * dg
                                    + (((p >>> 16) & 255) - b1) * db;
                    int step = dot <= 0 ? 0 : (dot * 3 + (length >> 1)) / length;
                    long index = step >= 3 ? 0 : step == 0 ? 1 : step == 2 ? 2 : 3;
                    colourBits |= index << shift;
                    shift += 2;
                }
            }
        }
        out[o + 1] = c0 | ((long) c1 << 16) | (colourBits << 32);
    }

    private static int to565(int r, int g, int b) {
        int r5 = (r * 31 + 127) / 255;
        int g6 = (g * 63 + 127) / 255;
        int b5 = (b * 31 + 127) / 255;
        return (r5 << 11) | (g6 << 5) | b5;
    }

    private static int red(int c) {
        int r5 = c >>> 11;
        return (r5 << 3) | (r5 >>> 2);
    }

    private static int green(int c) {
        int g6 = (c >>> 5) & 63;
        return (g6 << 2) | (g6 >>> 4);
    }

    private static int blue(int c) {
        int b5 = c & 31;
        return (b5 << 3) | (b5 >>> 2);
    }
}
