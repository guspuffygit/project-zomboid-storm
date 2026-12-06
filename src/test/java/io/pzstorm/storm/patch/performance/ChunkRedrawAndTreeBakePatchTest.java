package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * Pins the vanilla call shape that {@link ChunkRedrawBudgetPatch}, {@link
 * ChunkRedrawCachedSquaresPatch} and {@link TreeBakePatch} rely on, and checks each weave. A
 * failure after a PZ update means the audit in each patch's class comment has to be redone.
 */
class ChunkRedrawAndTreeBakePatchTest implements UnitTest {

    private static final String MANAGER = "zombie/iso/fboRenderChunk/FBORenderChunkManager";
    private static final String LEVELS = "zombie/iso/fboRenderChunk/FBORenderLevels";
    private static final String NLEVELS = LEVELS + "$NLevels";
    private static final String CELL = "zombie/iso/fboRenderChunk/FBORenderCell";
    private static final String BUDGET = "io/pzstorm/storm/advice/chunkredraw/ChunkRedrawBudget";
    private static final String BAKE = "io/pzstorm/storm/advice/treebake/TreeBake";
    private static final String NEIGHBOURS = "io/pzstorm/storm/advice/treebake/TreeBakeNeighbours";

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

    @Test
    void treeSwitchAndFrameHookReachTheBakeHelper() throws Exception {
        byte[] raw = read(CELL);
        assertEquals(
                1,
                WeaveCheck.count(
                        raw, "checkTreeTranslucency", null, CELL, "isTreeRenderedEveryFrame"));
        assertEquals(1, WeaveCheck.count(raw, null, null, CELL, "checkChunksWithTrees"));
        assertEquals(
                3, WeaveCheck.count(raw, "renderOneLevel", null, MANAGER, "endRenderChunkLevel"));
        assertEquals(3, WeaveCheck.count(raw, null, null, MANAGER, "endRenderChunkLevel"));

        byte[] woven = new TreeBakePatch().transform(raw);
        assertEquals(1, WeaveCheck.count(woven, "checkChunksWithTrees", "(I)V", BAKE, "frame"));
        assertEquals(1, WeaveCheck.count(woven, null, null, BAKE, "frame"));
        assertEquals(0, WeaveCheck.count(woven, null, null, MANAGER, "endRenderChunkLevel"));
        assertEquals(
                3,
                WeaveCheck.count(woven, "renderOneLevel", null, NEIGHBOURS, "endRenderChunkLevel"));
    }

    @Test
    void treeBakeComposesWithTheRenderLayerHoist() throws Exception {
        byte[] raw = read(CELL);
        byte[] woven =
                new TreeBakePatch()
                        .transform(new FBORenderCellRenderLayerHoistPatch().transform(raw));
        assertEquals(1, WeaveCheck.count(woven, null, null, BAKE, "frame"));
        assertEquals(3, WeaveCheck.count(woven, null, null, NEIGHBOURS, "endRenderChunkLevel"));
    }
}
