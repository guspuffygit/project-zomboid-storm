package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/** Verifies the load and the play of {@code addSound} go to the helper and nothing else moves. */
class SoundEmitterStreamLoadPatchTest implements UnitTest {

    private static final String EMITTER = "fmod/fmod/FMODSoundEmitter";
    private static final String HELPER = SoundEmitterStreamLoadPatch.HELPER_INTERNAL;
    private static final String MANAGER = SoundEmitterStreamLoadPatch.MANAGER_INTERNAL;
    private static final String JAVAFMOD = SoundEmitterStreamLoadPatch.JAVAFMOD_INTERNAL;

    private static byte[] classBytes() throws Exception {
        try (InputStream is =
                SoundEmitterStreamLoadPatchTest.class
                        .getClassLoader()
                        .getResourceAsStream(EMITTER + ".class")) {
            assertNotNull(is, EMITTER + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaClassHasTheAuditedCallsAndIsRefusedByTheShapeCheck() throws Exception {
        byte[] raw = classBytes();
        assertEquals(1, WeaveCheck.count(raw, "addSound", null, MANAGER, "loadSound"));
        assertEquals(1, WeaveCheck.count(raw, "addSound", null, JAVAFMOD, "FMOD_System_PlaySound"));
        assertThrows(
                IllegalStateException.class, () -> SoundEmitterStreamLoadPatch.requireShape(raw));
    }

    @Test
    void loadAndPlayGoToTheHelper() throws Exception {
        byte[] raw = classBytes();
        byte[] woven = new SoundEmitterStreamLoadPatch().transform(raw);
        assertTrue(woven != raw, "the patch should weave the vanilla class, not refuse it");
        assertEquals(1, WeaveCheck.count(woven, "addSound", null, HELPER, "loadSound"));
        assertEquals(1, WeaveCheck.count(woven, "addSound", null, HELPER, "playSound"));
        assertEquals(0, WeaveCheck.count(woven, "addSound", null, MANAGER, "loadSound"));
        assertEquals(
                WeaveCheck.count(raw, null, null, JAVAFMOD, "FMOD_System_PlaySound") - 1,
                WeaveCheck.count(woven, null, null, JAVAFMOD, "FMOD_System_PlaySound"));
    }
}
