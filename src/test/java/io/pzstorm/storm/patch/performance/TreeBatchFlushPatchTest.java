package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * Verifies the tree batch weaves the audited shape: every flush, stencil toggle and blend func of
 * {@code renderTree}, the quad of {@code renderTexture} and the projection pop of {@code render} go
 * to the helper.
 */
class TreeBatchFlushPatchTest implements UnitTest {

    private static final String TREES = "zombie/iso/fboRenderChunk/FBORenderTrees";
    private static final String HELPER = TreeBatchFlushPatch.HELPER_INTERNAL;
    private static final String VBO = TreeBatchFlushPatch.VBO_RENDERER_INTERNAL;
    private static final String GL11 = TreeBatchFlushPatch.GL11_INTERNAL;
    private static final String STACK = TreeBatchFlushPatch.MATRIX_STACK_INTERNAL;

    private static byte[] classBytes() throws Exception {
        try (InputStream is =
                TreeBatchFlushPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(TREES + ".class")) {
            assertNotNull(is, TREES + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaClassHasTheAuditedCallsAndIsRefusedByTheShapeCheck() throws Exception {
        byte[] raw = classBytes();
        assertEquals(3, WeaveCheck.count(raw, "renderTree", null, VBO, "flush"));
        assertEquals(1, WeaveCheck.count(raw, "renderTree", null, GL11, "glEnable"));
        assertEquals(1, WeaveCheck.count(raw, "renderTree", null, GL11, "glDisable"));
        assertEquals(2, WeaveCheck.count(raw, "renderTree", null, GL11, "glBlendFunc"));
        for (String call : TreeBatchFlushPatch.RUN_CALLS) {
            assertEquals(1, WeaveCheck.count(raw, "renderTexture", null, VBO, call), call);
        }
        assertEquals(1, WeaveCheck.count(raw, "render", "()V", STACK, "pop"));
        assertThrows(IllegalStateException.class, () -> TreeBatchFlushPatch.requireShape(raw));
    }

    @Test
    void everyAuditedCallGoesToTheHelper() throws Exception {
        byte[] raw = classBytes();
        byte[] woven = new TreeBatchFlushPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");

        assertEquals(3, WeaveCheck.count(woven, "renderTree", null, HELPER, "flush"));
        assertEquals(1, WeaveCheck.count(woven, "renderTree", null, HELPER, "glEnable"));
        assertEquals(1, WeaveCheck.count(woven, "renderTree", null, HELPER, "glDisable"));
        assertEquals(2, WeaveCheck.count(woven, "renderTree", null, HELPER, "glBlendFunc"));
        for (String call : TreeBatchFlushPatch.RUN_CALLS) {
            assertEquals(1, WeaveCheck.count(woven, "renderTexture", null, HELPER, call), call);
            assertEquals(0, WeaveCheck.count(woven, "renderTexture", null, VBO, call), call);
        }
        assertEquals(1, WeaveCheck.count(woven, "render", "()V", HELPER, "beginRender"));
        assertEquals(1, WeaveCheck.count(woven, "render", "()V", HELPER, "endRender"));
        assertEquals(0, WeaveCheck.count(woven, null, null, VBO, "flush"));
        assertEquals(0, WeaveCheck.count(woven, null, null, VBO, "addQuad"));
        assertEquals(0, WeaveCheck.count(woven, "render", "()V", STACK, "pop"));
        assertEquals(
                WeaveCheck.count(raw, null, null, STACK, "pop") - 1,
                WeaveCheck.count(woven, null, null, STACK, "pop"),
                "the model-view pop of renderTree stays vanilla");
    }
}
