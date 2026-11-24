package io.pzstorm.storm.advice.client.texturecompress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;
import org.junit.jupiter.api.Test;

class Dxt5EncoderTest implements UnitTest {

    private static ByteBuffer image(int w, int h, PixelSource source) {
        ByteBuffer b = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                b.putInt((y * w + x) * 4, source.rgba(x, y));
            }
        }
        return b;
    }

    private interface PixelSource {
        int rgba(int x, int y);
    }

    private static int rgba(int r, int g, int b, int a) {
        return r | (g << 8) | (b << 16) | (a << 24);
    }

    private static int[] roundTrip(ByteBuffer src, int w, int h) {
        ByteBuffer dst = ByteBuffer.allocateDirect(Dxt5Encoder.encodedSize(w, h));
        Dxt5Encoder.encode(src, w, h, dst);
        return decode(dst.order(ByteOrder.LITTLE_ENDIAN), w, h);
    }

    private static int[] decode(ByteBuffer dxt, int w, int h) {
        int[] out = new int[w * h];
        int block = 0;
        for (int by = 0; by < h; by += 4) {
            for (int bx = 0; bx < w; bx += 4, block++) {
                long alpha = dxt.getLong(block * 16);
                long colour = dxt.getLong(block * 16 + 8);
                int a0 = (int) (alpha & 255);
                int a1 = (int) ((alpha >>> 8) & 255);
                int[] alphas = new int[8];
                alphas[0] = a0;
                alphas[1] = a1;
                for (int i = 2; i < 8; i++) {
                    alphas[i] =
                            a0 > a1
                                    ? ((8 - i) * a0 + (i - 1) * a1) / 7
                                    : i < 6 ? ((6 - i) * a0 + (i - 1) * a1) / 5 : i == 6 ? 0 : 255;
                }
                int c0 = (int) (colour & 0xFFFF);
                int c1 = (int) ((colour >>> 16) & 0xFFFF);
                int[][] palette = new int[4][];
                palette[0] = expand(c0);
                palette[1] = expand(c1);
                palette[2] = mix(palette[0], palette[1], 2, 1);
                palette[3] = mix(palette[0], palette[1], 1, 2);
                for (int i = 0; i < 16; i++) {
                    int a = alphas[(int) ((alpha >>> (16 + 3 * i)) & 7)];
                    int[] c = palette[(int) ((colour >>> (32 + 2 * i)) & 3)];
                    out[(by + i / 4) * w + bx + i % 4] = rgba(c[0], c[1], c[2], a);
                }
            }
        }
        return out;
    }

    private static int[] expand(int c) {
        int r = c >>> 11;
        int g = (c >>> 5) & 63;
        int b = c & 31;
        return new int[] {(r << 3) | (r >>> 2), (g << 2) | (g >>> 4), (b << 3) | (b >>> 2)};
    }

    private static int[] mix(int[] a, int[] b, int wa, int wb) {
        return new int[] {
            (a[0] * wa + b[0] * wb) / 3, (a[1] * wa + b[1] * wb) / 3, (a[2] * wa + b[2] * wb) / 3
        };
    }

    private static int worstVisibleError(ByteBuffer src, int[] decoded, int w, int h) {
        int worst = 0;
        for (int i = 0; i < w * h; i++) {
            int p = src.getInt(i * 4);
            int q = decoded[i];
            worst = Math.max(worst, Math.abs((p >>> 24) - (q >>> 24)));
            if (p >>> 24 != 0) {
                for (int s = 0; s < 24; s += 8) {
                    worst = Math.max(worst, Math.abs(((p >>> s) & 255) - ((q >>> s) & 255)));
                }
            }
        }
        return worst;
    }

    @Test
    void twoColourBlocksWithHardAlphaEdgesSurviveWithinRgb565Rounding() {
        int w = 64;
        int h = 64;
        ByteBuffer src =
                image(
                        w,
                        h,
                        (x, y) -> {
                            int block = (x / 4) * 7 + (y / 4) * 13;
                            if ((x + y * 3) % 5 == 0) {
                                return rgba(255, 0, 255, 0);
                            }
                            return (x ^ y) % 2 == 0
                                    ? rgba(block * 3 & 255, 200, 30, 255)
                                    : rgba(20, block * 5 & 255, 180, 255);
                        });
        int[] decoded = roundTrip(src, w, h);
        assertTrue(worstVisibleError(src, decoded, w, h) <= 8);
    }

    @Test
    void transparentAndUniformBlocksKeepTheirPixelValue() {
        ByteBuffer clear = image(8, 8, (x, y) -> rgba(255, 255, 255, 0));
        for (int p : roundTrip(clear, 8, 8)) {
            assertEquals(rgba(255, 255, 255, 0), p);
        }
        ByteBuffer solid = image(8, 8, (x, y) -> rgba(255, 0, 0, 128));
        for (int p : roundTrip(solid, 8, 8)) {
            assertEquals(rgba(255, 0, 0, 128), p);
        }
    }

    @Test
    void smoothGradientsStayClose() {
        int w = 256;
        int h = 256;
        ByteBuffer src = image(w, h, (x, y) -> rgba(x, y, 255 - x, (x + y) / 2));
        int[] decoded = roundTrip(src, w, h);
        assertTrue(worstVisibleError(src, decoded, w, h) <= 10);
    }

    @Test
    void encodeReadsFromTheSourcePositionAndMovesNoPosition() {
        int w = 64;
        int h = 64;
        Random random = new Random(7);
        ByteBuffer plain = image(w, h, (x, y) -> random.nextInt());
        ByteBuffer shifted = ByteBuffer.allocateDirect(w * h * 4 + 16);
        shifted.position(16);
        shifted.put(plain.duplicate());
        shifted.position(16);
        ByteBuffer expected = ByteBuffer.allocateDirect(Dxt5Encoder.encodedSize(w, h));
        ByteBuffer actual = ByteBuffer.allocateDirect(Dxt5Encoder.encodedSize(w, h));
        Dxt5Encoder.encode(plain, w, h, expected);
        Dxt5Encoder.encode(shifted, w, h, actual);
        assertEquals(16, shifted.position());
        assertEquals(0, actual.position());
        assertEquals(expected, actual);
    }

    @Test
    void reportsEncodeSpeed() {
        int w = 2048;
        int h = 2048;
        Random random = new Random(3);
        int[] tile = new int[64 * 64];
        for (int i = 0; i < tile.length; i++) {
            tile[i] = random.nextInt(4) == 0 ? 0 : random.nextInt() | 0xFF000000;
        }
        ByteBuffer src = image(w, h, (x, y) -> tile[(y / 2 % 64) * 64 + x / 2 % 64]);
        ByteBuffer dst = ByteBuffer.allocateDirect(Dxt5Encoder.encodedSize(w, h));
        long serial = Long.MAX_VALUE;
        for (int i = 0; i < 12; i++) {
            long t0 = System.nanoTime();
            Dxt5Encoder.encode(src, w, h, dst);
            serial = Math.min(serial, System.nanoTime() - t0);
        }
        System.out.printf("DXT5 2048x2048 encode %.1f ms%n", serial / 1e6);
        assertTrue(serial > 0);
    }
}
