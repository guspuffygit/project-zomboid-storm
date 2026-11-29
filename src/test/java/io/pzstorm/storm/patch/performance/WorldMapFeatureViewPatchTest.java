package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/** Verifies {@code filterFeatures()} asks the keep once and nothing else does. */
class WorldMapFeatureViewPatchTest implements UnitTest {

    private static final String TARGET = WorldMapFeatureViewPatch.TARGET_INTERNAL;
    private static final String KEEP = WorldMapFeatureViewPatch.KEEP_INTERNAL;

    private static byte[] classBytes() throws Exception {
        try (InputStream is =
                WorldMapFeatureViewPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(TARGET + ".class")) {
            assertNotNull(is, TARGET + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaClassIsRefusedByTheShapeCheck() throws Exception {
        byte[] raw = classBytes();
        assertThrows(IllegalStateException.class, () -> WorldMapFeatureViewPatch.requireShape(raw));
    }

    @Test
    void theFilterCarriesItsHook() throws Exception {
        byte[] raw = classBytes();
        byte[] woven = new WorldMapFeatureViewPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");

        assertEquals(1, WeaveCheck.count(woven, "filterFeatures", "()V", KEEP, "keep"));
        assertEquals(1, WeaveCheck.count(woven, null, null, KEEP, "keep"), "no leak");
    }

    @Test
    void weavesOverTheOtherDrawerPatches() throws Exception {
        byte[] raw = classBytes();
        byte[] batched = new WorldMapPolygonBatchPatch().transform(raw);
        assertTrue(batched != raw);
        byte[] flushed = new WorldMapLineStringFlushPatch().transform(batched);
        byte[] woven = new WorldMapFeatureViewPatch().transform(flushed);
        assertTrue(woven != flushed);
        WorldMapFeatureViewPatch.requireShape(woven);
        WorldMapPolygonBatchPatch.requireShape(woven);
    }

    @Test
    void wovenClassPassesBytecodeVerification() throws Exception {
        byte[] woven = new WorldMapFeatureViewPatch().transform(classBytes());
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
