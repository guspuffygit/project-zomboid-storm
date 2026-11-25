package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * Pins the vanilla call shape that {@link ChunkRedrawBudgetPatch} and {@link
 * ChunkRedrawCachedSquaresPatch} rely on, and checks each weave. A failure after a PZ update means
 * the audit in each patch's class comment has to be redone.
 */
class ChunkRedrawAndTreeBakePatchTest implements UnitTest {

    private static final String MANAGER = "zombie/iso/fboRenderChunk/FBORenderChunkManager";
    private static final String LEVELS = "zombie/iso/fboRenderChunk/FBORenderLevels";
    private static final String NLEVELS = LEVELS + "$NLevels";
    private static final String BUDGET = "io/pzstorm/storm/advice/chunkredraw/ChunkRedrawBudget";

    private static byte[] read(String internalName) throws Exception {
        try (InputStream is =
                ChunkRedrawAndTreeBakePatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void dirtyTestOfBeginRenderChunkLevelGoesToTheBudget() throws Exception {
        byte[] raw = read(MANAGER);
        assertEquals(1, WeaveCheck.count(raw, "beginRenderChunkLevel", null, LEVELS, "isDirty"));

        byte[] woven = new ChunkRedrawBudgetPatch().transform(raw);
        assertEquals(0, WeaveCheck.count(woven, "beginRenderChunkLevel", null, LEVELS, "isDirty"));
        assertEquals(1, WeaveCheck.count(woven, "beginRenderChunkLevel", null, BUDGET, "isDirty"));
        assertEquals(1, WeaveCheck.count(woven, null, null, BUDGET, "isDirty"));
    }

    @Test
    void invalidateAsksTheBudgetBeforeClearingCachedSquares() throws Exception {
        byte[] raw = read(NLEVELS);
        byte[] woven = new ChunkRedrawCachedSquaresPatch().transform(raw);
        assertEquals(
                1,
                WeaveCheck.count(
                        woven, "invalidate", "(J)V", BUDGET, "clearCachedSquaresOnInvalidate"));
        assertEquals(
                1, WeaveCheck.count(woven, null, null, BUDGET, "clearCachedSquaresOnInvalidate"));
    }
}
