package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * Verifies the public server list patch weaves the audited shape: the one {@code connect} and two
 * {@code changeOption} calls in {@code init()} go to Storm's helpers, and {@code update()} asks the
 * helper before running its body.
 */
class PublicServerUtilOffMainThreadPatchTest implements UnitTest {

    private static final String TARGET = PublicServerUtilOffMainThreadPatch.TARGET_INTERNAL;
    private static final String HELPER = PublicServerUtilOffMainThreadPatch.HELPER_INTERNAL;
    private static final String CONNECTION =
            PublicServerUtilOffMainThreadPatch.URL_CONNECTION_INTERNAL;
    private static final String OPTIONS =
            PublicServerUtilOffMainThreadPatch.SERVER_OPTIONS_INTERNAL;

    private static byte[] classBytes() throws Exception {
        try (InputStream is =
                PublicServerUtilOffMainThreadPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(TARGET + ".class")) {
            assertNotNull(is, TARGET + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void initCallsGoToTheHelpersAndUpdateAsksFirst() throws Exception {
        byte[] raw = classBytes();
        assertEquals(1, WeaveCheck.count(raw, "init", "()V", CONNECTION, "connect"));
        assertEquals(2, WeaveCheck.count(raw, "init", "()V", OPTIONS, "changeOption"));

        byte[] woven = new PublicServerUtilOffMainThreadPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        assertEquals(1, WeaveCheck.count(woven, "init", "()V", HELPER, "connect"));
        assertEquals(0, WeaveCheck.count(woven, "init", "()V", CONNECTION, "connect"));
        assertEquals(2, WeaveCheck.count(woven, "init", "()V", HELPER, "changeOptionIfDifferent"));
        assertEquals(0, WeaveCheck.count(woven, "init", "()V", OPTIONS, "changeOption"));
        assertEquals(1, WeaveCheck.count(woven, "update", "()V", HELPER, "offloadUpdate"));
        assertEquals(
                1, WeaveCheck.count(woven, null, null, HELPER, "connect"), "no leak outside init");
        assertEquals(
                1,
                WeaveCheck.count(woven, null, null, HELPER, "offloadUpdate"),
                "no leak outside update");
    }

    @Test
    void wovenClassPassesBytecodeVerification() throws Exception {
        byte[] woven = new PublicServerUtilOffMainThreadPatch().transform(classBytes());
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
