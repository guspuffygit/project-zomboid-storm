package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * Verifies the polygon batch weaves the audited shape: every run call of both {@code fillPolygon}
 * overloads goes to the helper, {@code renderVisibleCells} carries its bracket, and the run calls
 * of the rest of the class stay vanilla, also when the line-flush patch has woven the class first.
 */
class WorldMapPolygonBatchPatchTest implements UnitTest {

    private static final String DRAWER = "zombie/worldMap/WorldMapRenderer$Drawer";
    private static final String HELPER = WorldMapPolygonBatchPatch.HELPER_INTERNAL;
    private static final String VBO = WorldMapPolygonBatchPatch.VBO_RENDERER_INTERNAL;
    private static final String FILL = WorldMapPolygonBatchPatch.FILL_DESCRIPTOR;
    private static final String TEXTURED = WorldMapPolygonBatchPatch.FILL_TEXTURED_DESCRIPTOR;
    private static final String CELLS = WorldMapPolygonBatchPatch.VISIBLE_CELLS_DESCRIPTOR;

    private static byte[] classBytes() throws Exception {
        try (InputStream is =
                WorldMapPolygonBatchPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(DRAWER + ".class")) {
            assertNotNull(is, DRAWER + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaClassHasTheAuditedRunCallsAndIsRefusedByTheShapeCheck() throws Exception {
        byte[] raw = classBytes();
        assertEquals(1, WeaveCheck.count(raw, "fillPolygon", FILL, VBO, "startRun"));
        assertEquals(2, WeaveCheck.count(raw, "fillPolygon", FILL, VBO, "endRun"));
        assertEquals(1, WeaveCheck.count(raw, "fillPolygon", TEXTURED, VBO, "startRun"));
        assertEquals(1, WeaveCheck.count(raw, "fillPolygon", TEXTURED, VBO, "endRun"));
        assertThrows(
                IllegalStateException.class, () -> WorldMapPolygonBatchPatch.requireShape(raw));
    }

    @Test
    void runCallsOfBothOverloadsGoToTheHelperAndTheRestStayVanilla() throws Exception {
        byte[] raw = classBytes();
        int vanillaStarts = WeaveCheck.count(raw, null, null, VBO, "startRun");
        int vanillaEnds = WeaveCheck.count(raw, null, null, VBO, "endRun");

        byte[] woven = new WorldMapPolygonBatchPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");

        assertEquals(1, WeaveCheck.count(woven, "fillPolygon", FILL, HELPER, "startRun"));
        assertEquals(2, WeaveCheck.count(woven, "fillPolygon", FILL, HELPER, "endRun"));
        assertEquals(1, WeaveCheck.count(woven, "fillPolygon", TEXTURED, HELPER, "startRun"));
        assertEquals(1, WeaveCheck.count(woven, "fillPolygon", TEXTURED, HELPER, "endRun"));
        assertEquals(0, WeaveCheck.count(woven, "fillPolygon", null, VBO, "startRun"));
        assertEquals(0, WeaveCheck.count(woven, "fillPolygon", null, VBO, "endRun"));
        assertEquals(vanillaStarts - 2, WeaveCheck.count(woven, null, null, VBO, "startRun"));
        assertEquals(vanillaEnds - 3, WeaveCheck.count(woven, null, null, VBO, "endRun"));

        assertEquals(1, WeaveCheck.count(woven, "renderVisibleCells", CELLS, HELPER, "begin"));
        assertTrue(WeaveCheck.count(woven, "renderVisibleCells", CELLS, HELPER, "end") >= 1);
        assertEquals(1, WeaveCheck.count(woven, null, null, HELPER, "begin"), "no leak");
    }

    @Test
    void weavesOnTopOfTheLineFlushPatch() throws Exception {
        byte[] raw = classBytes();
        byte[] lineFlush = new WorldMapLineStringFlushPatch().transform(raw);
        assertTrue(lineFlush != raw);
        byte[] woven = new WorldMapPolygonBatchPatch().transform(lineFlush);
        assertTrue(woven != lineFlush, "the patch should weave on top of the line-flush patch");
        assertEquals(
                1,
                WeaveCheck.count(
                        woven,
                        "drawLineString",
                        null,
                        WorldMapLineStringFlushPatch.HELPER_INTERNAL,
                        "flush"));
        verify(woven);
    }

    @Test
    void wovenClassPassesBytecodeVerification() throws Exception {
        verify(new WorldMapPolygonBatchPatch().transform(classBytes()));
    }

    private void verify(byte[] woven) throws Exception {
        String name = DRAWER.replace('/', '.');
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
