package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The live loop needs a running client, so tests cover the pure pieces: the hitch rule, the typical
 * frame average, and the call tree a report is built from.
 */
class HitchMonitorTest {

    private static final long MS = 1_000_000L;

    private static StackTraceElement frame(String cls, String method) {
        return new StackTraceElement(cls, method, null, -1);
    }

    /** Leaf first, the order {@code Thread.getStackTrace} returns. */
    private static StackTraceElement[] stack(String... leafFirstMethods) {
        StackTraceElement[] frames = new StackTraceElement[leafFirstMethods.length];
        for (int i = 0; i < frames.length; i++) {
            frames[i] = frame("zombie.iso.IsoChunk", leafFirstMethods[i]);
        }
        return frames;
    }

    @Test
    void hitchNeedsBothTheFloorAndTwiceTheTypicalFrame() {
        assertTrue(HitchMonitor.isHitch(60 * MS, 7 * MS, 50 * MS));
        assertFalse(HitchMonitor.isHitch(40 * MS, 7 * MS, 50 * MS));
        // a steady 16 FPS client is slow, not hitching
        assertFalse(HitchMonitor.isHitch(60 * MS, 60 * MS, 50 * MS));
        assertTrue(HitchMonitor.isHitch(130 * MS, 60 * MS, 50 * MS));
    }

    @Test
    void renderSamplingStartsAThirdOfTheWayToTheThreshold() {
        assertEquals(11 * MS, HitchMonitor.renderSampleAfter(33 * MS));
        assertEquals(4 * MS, HitchMonitor.renderSampleAfter(6 * MS));
    }

    @Test
    void oneHitchBarelyMovesTheTypicalFrame() {
        double typical = HitchMonitor.nextTypical(0.0, 10 * MS);
        assertEquals(10.0 * MS, typical);

        typical = HitchMonitor.nextTypical(typical, 500 * MS);
        assertEquals(10.5 * MS, typical, 1.0);
    }

    @Test
    void lastingSlowdownBecomesTheTypicalFrame() {
        double typical = 10.0 * MS;
        for (int i = 0; i < 200; i++) {
            typical = HitchMonitor.nextTypical(typical, 60 * MS);
        }
        assertEquals(60.0 * MS, typical, MS);
    }

    @Test
    void frameNameDropsReflectionAndInterpreterFrames() {
        assertEquals(
                "IsoChunk.doLoadGridsquare",
                HitchMonitor.frameName(frame("zombie.iso.IsoChunk", "doLoadGridsquare")));
        assertNull(HitchMonitor.frameName(frame("java.lang.reflect.Method", "invoke")));
        assertNull(HitchMonitor.frameName(frame("se.krka.kahlua.vm.KahluaThread", "luaMainloop")));
    }

    @Test
    void dominantIsTheDeepestFrameWithHalfTheSamples() {
        HitchMonitor.Node tree =
                HitchMonitor.tree(
                        List.of(
                                stack("read", "load", "update"),
                                stack("read", "load", "update"),
                                stack("parse", "load", "update"),
                                stack("render", "update")));

        assertEquals(4, tree.count);
        assertEquals("IsoChunk.read(50%)", HitchMonitor.dominant(tree));
    }

    @Test
    void dominantReportsMixedAndEmptyTrees() {
        assertEquals("?", HitchMonitor.dominant(HitchMonitor.tree(List.of())));
        assertEquals(
                "mixed",
                HitchMonitor.dominant(
                        HitchMonitor.tree(List.of(stack("a"), stack("b"), stack("c")))));
    }

    @Test
    void treePrintIndentsOnlyAtBranches() {
        HitchMonitor.Node tree =
                HitchMonitor.tree(
                        List.of(
                                stack("read", "load", "update"),
                                stack("read", "load", "update"),
                                stack("parse", "load", "update"),
                                stack("parse", "load", "update")));
        StringBuilder sb = new StringBuilder();

        HitchMonitor.printTree(sb, tree, 4);

        assertEquals(
                "\n    100% IsoChunk.update"
                        + "\n    100% IsoChunk.load"
                        + "\n       50% IsoChunk.read"
                        + "\n       50% IsoChunk.parse",
                sb.toString());
    }

    @Test
    void luaFileKeepsWorkshopIdAndModPath() {
        assertEquals(
                "3810071828/mods/ImmersiveSnow/42/media/lua/client/Snow.lua",
                HitchMonitor.shortLuaFile(
                        "E:\\SteamLibrary\\steamapps\\workshop\\content\\108600\\3810071828"
                                + "\\mods\\ImmersiveSnow\\42\\media\\lua\\client\\Snow.lua"));
        assertEquals(
                "media/lua/client/ISUI/ISPanel.lua",
                HitchMonitor.shortLuaFile("E:/Game/media/lua/client/ISUI/ISPanel.lua"));
        assertEquals("?", HitchMonitor.shortLuaFile(null));
    }

    @Test
    void topFormatsHeaderAndList() {
        Map<String, Integer> counts = Map.of("render @ a.lua", 6, "tick @ b.lua", 2);

        assertEquals("render_@_a.lua(60%)", HitchMonitor.top(counts, 10, 1));
        assertEquals(
                String.format("%n     60%% render @ a.lua%n     20%% tick @ b.lua"),
                HitchMonitor.top(counts, 10, 5));
    }
}
