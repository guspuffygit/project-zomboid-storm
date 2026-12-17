package io.pzstorm.storm.patch.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins the vanilla shapes {@link NeighbourPassPatch} and {@link ChunkLoadSlicePatch} rely on and
 * checks both weaves. A failure after a PZ update means the audits in their class comments have to
 * be redone.
 */
class ChunkLoadPatchesTest implements UnitTest {

    private static final String CHUNK = "zombie/iso/IsoChunk";
    private static final String SQUARE = "zombie/iso/IsoGridSquare";
    private static final String MAP = "zombie/iso/IsoChunkMap";
    private static final String LOAD = "doLoadGridsquare";

    private static byte[] read(String internalName) throws Exception {
        try (InputStream is =
                ChunkLoadPatchesTest.class
                        .getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
            assertNotNull(is, internalName + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    @Test
    void vanillaLoadHasTheAuditedShape() throws Exception {
        byte[] chunk = read(CHUNK);
        assertEquals(1, WeaveCheck.count(chunk, LOAD, "()V", CHUNK, "loadInMainThread"));
        assertEquals(
                1, WeaveCheck.count(chunk, LOAD, "()V", "zombie/Lua/MapObjects", "loadGridSquare"));
        assertEquals(
                2,
                WeaveCheck.count(chunk, LOAD, "()V", "zombie/Lua/LuaEventManager", "triggerEvent"));
        assertEquals(1, WeaveCheck.count(chunk, null, null, CHUNK, "loadGridSquareIfNeeded"));
        assertEquals(1, WeaveCheck.count(chunk, LOAD, "()V", CHUNK, "loadGridSquareIfNeeded"));
        assertEquals(
                5,
                WeaveCheck.count(
                        chunk, "loadInMainThread", "()V", SQUARE, "RecalcAllWithNeighbours"),
                "one new-square loop and four corners");
    }

    @Test
    void vanillaClassesAreRefusedByTheShapeChecks() throws Exception {
        byte[] chunk = read(CHUNK);
        byte[] square = read(SQUARE);
        byte[] map = read(MAP);
        assertThrows(
                IllegalStateException.class, () -> NeighbourPassPatch.chunk().requireShape(chunk));
        assertThrows(
                IllegalStateException.class,
                () -> NeighbourPassPatch.square().requireShape(square));
        assertThrows(
                IllegalStateException.class, () -> ChunkLoadSlicePatch.chunk().requireShape(chunk));
        assertThrows(
                IllegalStateException.class, () -> ChunkLoadSlicePatch.map().requireShape(map));
    }

    @Test
    void theLuaCallsAndQueueReadsGoThroughTheSlicer() throws Exception {
        byte[] chunk = ChunkLoadSlicePatch.chunk().transform(read(CHUNK));
        ChunkLoadSlicePatch.chunk().requireShape(chunk);
        assertEquals(
                0, WeaveCheck.count(chunk, LOAD, "()V", "zombie/Lua/MapObjects", "loadGridSquare"));
        assertEquals(
                0,
                WeaveCheck.count(chunk, LOAD, "()V", "zombie/Lua/LuaEventManager", "triggerEvent"));
        byte[] map = ChunkLoadSlicePatch.map().transform(read(MAP));
        ChunkLoadSlicePatch.map().requireShape(map);
    }

    @Test
    void wovenClassesLinkTogether() throws Exception {
        byte[] chunk =
                ChunkLoadSlicePatch.chunk()
                        .transform(NeighbourPassPatch.chunk().transform(read(CHUNK)));
        NeighbourPassPatch.chunk().requireShape(chunk);
        ChunkLoadSlicePatch.chunk().requireShape(chunk);
        byte[] square = NeighbourPassPatch.square().transform(read(SQUARE));
        NeighbourPassPatch.square().requireShape(square);
        Map<String, byte[]> woven =
                Map.of(
                        "zombie.iso.IsoChunk", chunk,
                        "zombie.iso.IsoGridSquare", square,
                        "zombie.iso.IsoChunkMap", ChunkLoadSlicePatch.map().transform(read(MAP)));
        ClassLoader loader =
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve)
                            throws ClassNotFoundException {
                        byte[] bytes = woven.get(name);
                        if (bytes == null) {
                            return super.loadClass(name, resolve);
                        }
                        synchronized (getClassLoadingLock(name)) {
                            Class<?> loaded = findLoadedClass(name);
                            return loaded != null
                                    ? loaded
                                    : defineClass(name, bytes, 0, bytes.length);
                        }
                    }
                };
        for (String name : woven.keySet()) {
            Class<?> type = Class.forName(name, false, loader);
            assertEquals(loader, type.getClassLoader());
            assertTrue(type.getDeclaredMethods().length > 0);
        }
    }
}
