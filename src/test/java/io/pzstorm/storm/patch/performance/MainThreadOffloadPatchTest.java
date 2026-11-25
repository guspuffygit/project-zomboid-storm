package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

class MainThreadOffloadPatchTest implements UnitTest {

    private static byte[] classBytes(String internalName) throws Exception {
        try (InputStream is =
                MainThreadOffloadPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void logSizeCheckGoesToTheHelper() throws Exception {
        byte[] raw = classBytes("zombie/core/logger/ZLogger");
        assertThrows(IllegalStateException.class, () -> ZLoggerSizeCheckPatch.requireShape(raw));
        byte[] woven = new ZLoggerSizeCheckPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        ZLoggerSizeCheckPatch.requireShape(woven);
    }

    @Test
    void steamNameLookupGoesToTheCache() throws Exception {
        byte[] raw = classBytes("zombie/Lua/LuaManager$GlobalObject");
        assertThrows(
                IllegalStateException.class, () -> SteamProfileNameCachePatch.requireShape(raw));
        byte[] woven = new SteamProfileNameCachePatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        SteamProfileNameCachePatch.requireShape(woven);
    }

    @Test
    void visitedTextureFillAndUploadGoToTheHelper() throws Exception {
        byte[] raw = classBytes("zombie/worldMap/WorldMapVisited");
        WorldMapVisitedTexturePatch.requireVanilla(raw);
        assertThrows(
                IllegalStateException.class, () -> WorldMapVisitedTexturePatch.requireShape(raw));
        byte[] woven = new WorldMapVisitedTexturePatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        WorldMapVisitedTexturePatch.requireShape(woven);
    }
}
