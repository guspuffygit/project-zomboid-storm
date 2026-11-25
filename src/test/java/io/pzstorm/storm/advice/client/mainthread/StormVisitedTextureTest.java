package io.pzstorm.storm.advice.client.mainthread;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.Random;
import org.junit.jupiter.api.Test;

class StormVisitedTextureTest implements UnitTest {

    private static final int UNITS_W = 40;
    private static final int UNITS_H = 24;
    private static final int SPAN = UNITS_W / 4;
    private static final int TEX_W = 64;
    private static final int TEX_H = 32;

    /** The vanilla loop of {@code WorldMapVisited.updateTextureData}. */
    private static void vanillaFill(
            byte[] visited, ByteBuffer texture, int x1, int y1, int x2, int y2) {
        for (int y = y1; y <= y2; y++) {
            texture.position((1 + x1) * 4 + (1 + y) * TEX_W * 4);
            for (int x = x1; x <= x2; x++) {
                int b = visited[x / 4 + y * SPAN];
                int it = b >> x % 4 * 2 & 3;
                texture.put((byte) ((it & 2) != 0 ? 0 : -1));
                texture.put((byte) ((it & 1) != 0 ? 0 : -1));
                texture.put((byte) -1);
                texture.put((byte) -1);
            }
        }
        texture.position(0);
    }

    @Test
    void fillWritesTheSameTexelsAsVanilla() {
        Random random = new Random(7);
        byte[] visited = new byte[SPAN * UNITS_H];
        random.nextBytes(visited);
        int[][] rects = {
            {0, 0, UNITS_W - 1, UNITS_H - 1},
            {3, 5, 3, 5},
            {7, 2, 22, 19},
            {4, 0, 7, 0},
            {5, 1, 6, 9},
            {1, 3, 38, 20},
            {8, 4, 21, 6}
        };
        for (int[] r : rects) {
            ByteBuffer expected = ByteBuffer.allocateDirect(TEX_W * TEX_H * 4);
            ByteBuffer actual = ByteBuffer.allocateDirect(TEX_W * TEX_H * 4);
            vanillaFill(visited, expected, r[0], r[1], r[2], r[3]);
            assertTrue(
                    StormVisitedTexture.fill(visited, SPAN, actual, TEX_W, r[0], r[1], r[2], r[3]));
            assertEquals(0, actual.position());
            assertEquals(expected, actual);
        }
    }

    @Test
    void fillRefusesARectangleOutsideTheData() {
        byte[] visited = new byte[SPAN * UNITS_H];
        ByteBuffer texture = ByteBuffer.allocateDirect(TEX_W * TEX_H * 4);
        assertFalse(StormVisitedTexture.fill(visited, SPAN, texture, TEX_W, 0, 0, UNITS_W, 3));
        assertFalse(StormVisitedTexture.fill(visited, SPAN, texture, TEX_W, 0, 0, 3, UNITS_H));
        assertFalse(StormVisitedTexture.fill(visited, SPAN, texture, TEX_W, -1, 0, 3, 3));
    }

    @Test
    void logLengthComesFromTheWorkerAndResetsAtRollover() throws Exception {
        File file = Files.createTempFile("storm-log-size", ".txt").toFile();
        try {
            Files.write(file.toPath(), new byte[11 * 1024 * 1024]);
            long length = 0L;
            for (int i = 0; i < 200 && length == 0L; i++) {
                length = StormLogSize.length(file);
                Thread.sleep(10L);
            }
            assertEquals(file.length(), length);
            assertEquals(0L, StormLogSize.length(file));
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }
}
