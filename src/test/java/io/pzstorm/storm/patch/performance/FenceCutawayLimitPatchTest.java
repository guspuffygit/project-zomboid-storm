package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins the vanilla shape of {@code CutawayWall.shouldCutawayFence(IsoGridSquare, int)} that {@link
 * FenceCutawayLimitPatch} relies on, and checks the weave. A failure after a PZ update means the
 * audit in the patch's class comment has to be redone.
 */
class FenceCutawayLimitPatchTest implements UnitTest {

    private static final String WALL = FenceCutawayLimitPatch.TARGET_INTERNAL;
    private static final String CUTAWAYS = "zombie/iso/fboRenderChunk/FBORenderCutaways";
    private static final String SQUARE = "zombie/iso/IsoGridSquare";
    private static final String HELPER = FenceCutawayLimitPatch.HELPER_INTERNAL;
    private static final String METHOD = FenceCutawayLimitPatch.METHOD;
    private static final String DESC = FenceCutawayLimitPatch.METHOD_DESC;

    private static byte[] read(String internalName) throws Exception {
        try (InputStream is =
                FenceCutawayLimitPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaFenceTestHasTheAuditedShape() throws Exception {
        byte[] raw = read(WALL);
        assertEquals(1, WeaveCheck.count(raw, METHOD, DESC, WALL, "isHorizontal"));
        assertEquals(1, WeaveCheck.count(raw, METHOD, DESC, SQUARE, "isCanSee"));
        assertEquals(2, WeaveCheck.count(raw, "shouldCutawayFence", "()Z", WALL, METHOD));
        assertEquals(0, WeaveCheck.count(raw, null, null, HELPER, "within"));
        assertThrows(IllegalStateException.class, () -> FenceCutawayLimitPatch.requireShape(raw));

        byte[] cutaways = read(CUTAWAYS);
        assertEquals(
                1,
                WeaveCheck.count(cutaways, null, null, WALL, "shouldCutawayFence"),
                "checkExteriorWalls is the only outside caller");
        assertEquals(
                1,
                WeaveCheck.count(cutaways, "checkExteriorWalls", null, WALL, "shouldCutawayFence"));
    }

    @Test
    void fenceTestExitGoesToTheHelper() throws Exception {
        byte[] woven = new FenceCutawayLimitPatch().transform(read(WALL));
        assertEquals(1, WeaveCheck.count(woven, METHOD, DESC, HELPER, "within"));
        assertEquals(1, WeaveCheck.count(woven, null, null, HELPER, "within"));
        assertEquals(1, WeaveCheck.count(woven, METHOD, DESC, WALL, "isHorizontal"));
        FenceCutawayLimitPatch.requireShape(woven);
    }

    @Test
    void theCallerKeepsAskingTheFenceTestUnderTheOuterCutawayPatches() throws Exception {
        byte[] outer =
                new CutawayVisitFastPathPatch()
                        .transform(new CutawayChangedInvalidationPatch().transform(read(CUTAWAYS)));
        assertEquals(
                1, WeaveCheck.count(outer, "checkExteriorWalls", null, WALL, "shouldCutawayFence"));
        assertEquals(1, WeaveCheck.count(outer, null, null, WALL, "shouldCutawayFence"));
        assertEquals(0, WeaveCheck.count(outer, null, null, HELPER, "within"));
    }

    @Test
    void wovenWallAndOuterPatchesLinkTogether() throws Exception {
        Map<String, byte[]> woven = new HashMap<>();
        woven.put(dotted(WALL), new FenceCutawayLimitPatch().transform(read(WALL)));
        woven.put(
                dotted(CUTAWAYS),
                new CutawayChangedInvalidationPatch()
                        .transform(new CutawayVisitFastPathPatch().transform(read(CUTAWAYS))));

        ClassLoader loader =
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve)
                            throws ClassNotFoundException {
                        if (!name.startsWith(dotted(CUTAWAYS))) {
                            return super.loadClass(name, resolve);
                        }
                        synchronized (getClassLoadingLock(name)) {
                            Class<?> loaded = findLoadedClass(name);
                            if (loaded != null) {
                                return loaded;
                            }
                            byte[] bytes = woven.get(name);
                            if (bytes == null) {
                                try {
                                    bytes = read(name.replace('.', '/'));
                                } catch (Exception e) {
                                    throw new ClassNotFoundException(name, e);
                                }
                            }
                            return defineClass(name, bytes, 0, bytes.length);
                        }
                    }
                };

        Class<?> wall = Class.forName(dotted(WALL), true, loader);
        assertTrue(wall.getDeclaredMethods().length > 0);
        Class<?> cutaways = Class.forName(dotted(CUTAWAYS), false, loader);
        assertTrue(cutaways.getDeclaredMethods().length > 0);
    }

    private static String dotted(String internalName) {
        return internalName.replace('/', '.');
    }
}
