package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * Pins the vanilla shape {@link RetainedTreesPatch} and {@link RetainedTreesFlushPatch} rely on,
 * checks each weave, and checks that they compose with the other patches on the same classes in
 * either order.
 */
class RetainedTreesPatchTest implements UnitTest {

    private static final String TREES = "zombie/iso/fboRenderChunk/FBORenderTrees";
    private static final String CELL = "zombie/iso/fboRenderChunk/FBORenderCell";
    private static final String HELPER = RetainedTreesPatch.HELPER_INTERNAL;
    private static final String SPRITES = RetainedTreesFlushPatch.SPRITE_RENDERER_INTERNAL;
    private static final String LIST = RetainedTreesFlushPatch.ARRAY_LIST_INTERNAL;
    private static final String RT = "renderTranslucent";
    private static final String RT_DESC = RetainedTreesFlushPatch.RENDER_TRANSLUCENT_DESC;
    private static final String PASS = RetainedTreesFlushPatch.PASS;
    private static final String BATCH = TreeBatchFlushPatch.HELPER_INTERNAL;
    private static final String BAKE = "io/pzstorm/storm/advice/treebake/TreeBake";

    private static byte[] read(String internalName) throws Exception {
        try (InputStream is =
                RetainedTreesPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaClassesHaveTheAuditedCallsAndAreRefusedByTheShapeChecks() throws Exception {
        byte[] trees = read(TREES);
        byte[] cell = read(CELL);
        assertEquals(1, WeaveCheck.count(cell, RT, RT_DESC, LIST, "isEmpty"));
        assertEquals(1, WeaveCheck.count(cell, RT, RT_DESC, SPRITES, "drawGeneric"));
        assertEquals(1, WeaveCheck.count(cell, PASS, null, SPRITES, "drawGeneric"));
        assertThrows(IllegalStateException.class, () -> RetainedTreesPatch.requireShape(trees));
        assertThrows(IllegalStateException.class, () -> RetainedTreesFlushPatch.requireShape(cell));
    }

    @Test
    void addTreeAndStartFrameReachTheHelper() throws Exception {
        byte[] raw = read(TREES);
        byte[] woven = new RetainedTreesPatch().transform(raw);
        assertNotSame(raw, woven, "the patch should weave the vanilla class, not refuse it");
        assertEquals(
                1,
                WeaveCheck.count(
                        woven, "addTree", RetainedTreesPatch.ADD_TREE_DESC, HELPER, "onAddTree"));
        assertEquals(1, WeaveCheck.count(woven, "startFrame", "()V", HELPER, "frame"));
    }

    @Test
    void treeFlushesOfTheTranslucentPassGoToTheHelper() throws Exception {
        byte[] raw = read(CELL);
        byte[] woven = new RetainedTreesFlushPatch().transform(raw);
        assertNotSame(raw, woven, "the patch should weave the vanilla class, not refuse it");

        assertEquals(1, WeaveCheck.count(woven, RT, RT_DESC, HELPER, "treesEmpty"));
        assertEquals(0, WeaveCheck.count(woven, RT, RT_DESC, LIST, "isEmpty"));
        assertEquals(1, WeaveCheck.count(woven, RT, RT_DESC, HELPER, "drawGeneric"));
        assertEquals(0, WeaveCheck.count(woven, RT, RT_DESC, SPRITES, "drawGeneric"));
        assertEquals(1, WeaveCheck.count(woven, PASS, null, HELPER, "drawGeneric"));
        assertEquals(0, WeaveCheck.count(woven, PASS, null, SPRITES, "drawGeneric"));
        assertEquals(1, WeaveCheck.count(woven, PASS, null, HELPER, "beginPass"));
        assertEquals(1, WeaveCheck.count(woven, PASS, null, HELPER, "endPass"));
        assertEquals(
                WeaveCheck.count(raw, null, null, SPRITES, "drawGeneric") - 2,
                WeaveCheck.count(woven, null, null, SPRITES, "drawGeneric"),
                "only the two tree flushes move to the helper");
        assertEquals(
                WeaveCheck.count(raw, null, null, LIST, "isEmpty") - 1,
                WeaveCheck.count(woven, null, null, LIST, "isEmpty"),
                "only the tree-list test moves to the helper");
    }

    @Test
    void retainedTreesComposeWithTheTreeBatchInEitherOrder() throws Exception {
        byte[] raw = read(TREES);
        byte[] batchFirst =
                new RetainedTreesPatch().transform(new TreeBatchFlushPatch().transform(raw));
        byte[] retainedFirst =
                new TreeBatchFlushPatch().transform(new RetainedTreesPatch().transform(raw));
        for (byte[] woven : new byte[][] {batchFirst, retainedFirst}) {
            RetainedTreesPatch.requireShape(woven);
            TreeBatchFlushPatch.requireShape(woven);
            assertEquals(3, WeaveCheck.count(woven, "renderTree", null, BATCH, "flush"));
        }
    }

    @Test
    void flushPatchComposesWithTheOtherRenderCellPatchesInEitherOrder() throws Exception {
        byte[] raw = read(CELL);
        byte[] retainedLast =
                new RetainedTreesFlushPatch()
                        .transform(
                                new PuddleBatchRenderPatch()
                                        .transform(
                                                new TreeBakePatch()
                                                        .transform(
                                                                new FBORenderCellRenderLayerHoistPatch()
                                                                        .transform(raw))));
        byte[] retainedFirst =
                new FBORenderCellRenderLayerHoistPatch()
                        .transform(
                                new TreeBakePatch()
                                        .transform(
                                                new PuddleBatchRenderPatch()
                                                        .transform(
                                                                new RetainedTreesFlushPatch()
                                                                        .transform(raw))));
        for (byte[] woven : new byte[][] {retainedLast, retainedFirst}) {
            RetainedTreesFlushPatch.requireShape(woven);
            assertEquals(1, WeaveCheck.count(woven, "checkChunksWithTrees", "(I)V", BAKE, "frame"));
        }
    }
}
