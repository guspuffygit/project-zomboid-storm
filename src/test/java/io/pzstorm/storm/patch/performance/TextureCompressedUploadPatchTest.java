package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/** Verifies the texture uploads go to the helper and the worker tasks call the precompress. */
class TextureCompressedUploadPatchTest implements UnitTest {

    private static final String HELPER = TextureCompressedUploadPatch.HELPER_INTERNAL;
    private static final String GL11 = TextureCompressedUploadPatch.GL11_INTERNAL;

    private static byte[] classBytes(String internalName) throws Exception {
        try (InputStream is =
                TextureCompressedUploadPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaTextureIdHasTheAuditedUploadsAndIsRefusedByTheShapeCheck() throws Exception {
        byte[] raw = classBytes("zombie/core/textures/TextureID");
        assertEquals(
                TextureCompressedUploadPatch.UPLOAD_CALLS,
                WeaveCheck.count(raw, "generateHwId", null, GL11, "glTexImage2D"));
        assertThrows(
                IllegalStateException.class, () -> TextureCompressedUploadPatch.requireShape(raw));
    }

    @Test
    void everyUploadOfGenerateHwIdGoesToTheHelper() throws Exception {
        byte[] raw = classBytes("zombie/core/textures/TextureID");
        byte[] woven = new TextureCompressedUploadPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        assertEquals(
                TextureCompressedUploadPatch.UPLOAD_CALLS,
                WeaveCheck.count(woven, "generateHwId", null, HELPER, "upload"));
        assertEquals(0, WeaveCheck.count(woven, "generateHwId", null, GL11, "glTexImage2D"));
    }

    @Test
    void packImageTaskCallsThePrecompressOnce() throws Exception {
        byte[] raw = classBytes("zombie/asset/FileTask_LoadPackImage");
        byte[] woven = new LoadPackImagePrecompressPatch().transform(raw);
        assertEquals(0, WeaveCheck.count(raw, "call", null, HELPER, "precompress"));
        assertEquals(1, WeaveCheck.count(woven, "call", null, HELPER, "precompress"));
    }

    @Test
    void looseImageTaskCallsThePrecompressOnce() throws Exception {
        byte[] raw = classBytes("zombie/asset/FileTask_LoadImageData");
        byte[] woven = new io.pzstorm.storm.patch.client.LoadImageDataShrinkPatch().transform(raw);
        assertEquals(1, WeaveCheck.count(woven, "call", null, HELPER, "precompress"));
    }
}
