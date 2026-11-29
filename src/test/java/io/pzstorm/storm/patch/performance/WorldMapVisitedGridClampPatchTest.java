package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * Verifies the grid clamp weaves the audited shape: {@code renderGrid} opens and closes the view,
 * each line method consults the clamp once, and the eight vanilla line calls stay in place.
 */
class WorldMapVisitedGridClampPatchTest implements UnitTest {

    private static final String TARGET = WorldMapVisitedGridClampPatch.TARGET_INTERNAL;
    private static final String HELPER = WorldMapVisitedGridClampPatch.HELPER_INTERNAL;
    private static final String GRID = WorldMapVisitedGridClampPatch.RENDER_GRID_DESCRIPTOR;
    private static final String LINES = WorldMapVisitedGridClampPatch.LINES_DESCRIPTOR;

    private static byte[] classBytes() throws Exception {
        try (InputStream is =
                WorldMapVisitedGridClampPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(TARGET + ".class")) {
            assertNotNull(is, TARGET + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaClassIsRefusedByTheShapeCheck() throws Exception {
        byte[] raw = classBytes();
        assertEquals(
                4, WeaveCheck.count(raw, "renderGrid", GRID, TARGET, "renderGridLinesVertical"));
        assertEquals(
                4, WeaveCheck.count(raw, "renderGrid", GRID, TARGET, "renderGridLinesHorizontal"));
        assertThrows(
                IllegalStateException.class, () -> WorldMapVisitedGridClampPatch.requireShape(raw));
    }

    @Test
    void allThreeMethodsCarryTheirAdvice() throws Exception {
        byte[] raw = classBytes();
        byte[] woven = new WorldMapVisitedGridClampPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");

        assertEquals(1, WeaveCheck.count(woven, "renderGrid", GRID, HELPER, "begin"));
        assertTrue(WeaveCheck.count(woven, "renderGrid", GRID, HELPER, "end") >= 1);
        assertEquals(1, WeaveCheck.count(woven, null, null, HELPER, "begin"), "no leak");
        assertEquals(
                1,
                WeaveCheck.count(
                        woven,
                        "renderGrid",
                        GRID,
                        WorldMapVisitedGridClampPatch.VIEW_INTERNAL,
                        "draw"));

        assertEquals(
                1, WeaveCheck.count(woven, "renderGridLinesVertical", LINES, HELPER, "startX"));
        assertEquals(1, WeaveCheck.count(woven, "renderGridLinesVertical", LINES, HELPER, "endX"));
        assertEquals(
                0, WeaveCheck.count(woven, "renderGridLinesVertical", LINES, HELPER, "startY"));
        assertEquals(
                1, WeaveCheck.count(woven, "renderGridLinesHorizontal", LINES, HELPER, "startY"));
        assertEquals(
                1, WeaveCheck.count(woven, "renderGridLinesHorizontal", LINES, HELPER, "endY"));
        assertEquals(
                0, WeaveCheck.count(woven, "renderGridLinesHorizontal", LINES, HELPER, "startX"));

        assertEquals(
                4, WeaveCheck.count(woven, "renderGrid", GRID, TARGET, "renderGridLinesVertical"));
        assertEquals(
                4,
                WeaveCheck.count(woven, "renderGrid", GRID, TARGET, "renderGridLinesHorizontal"));
    }

    @Test
    void wovenClassPassesBytecodeVerification() throws Exception {
        byte[] woven = new WorldMapVisitedGridClampPatch().transform(classBytes());
        String name = TARGET.replace('/', '.');
        ClassLoader loader =
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String className, boolean resolve)
                            throws ClassNotFoundException {
                        if (!className.equals(name)) {
                            return super.loadClass(className, resolve);
                        }
                        synchronized (getClassLoadingLock(className)) {
                            Class<?> loaded = findLoadedClass(className);
                            if (loaded != null) {
                                return loaded;
                            }
                            return defineClass(className, woven, 0, woven.length);
                        }
                    }
                };
        Class<?> cls = Class.forName(name, false, loader);
        assertTrue(cls.getDeclaredMethods().length > 0);
    }
}
