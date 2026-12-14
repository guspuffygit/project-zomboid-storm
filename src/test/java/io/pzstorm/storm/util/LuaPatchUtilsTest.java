package io.pzstorm.storm.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import se.krka.kahlua.vm.ChunkOrigin;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

class LuaPatchUtilsTest {

    @Test
    void compiledChunkAndItsFunctionsCarryTheChunkName() throws Exception {
        LuaClosure closure =
                LuaPatchUtils.compile(
                        "local function onGameStart() end\nEvents.OnGameStart.Add(onGameStart)",
                        "/lua/client/storm/StormClient.lua");

        ChunkOrigin expected =
                new ChunkOrigin("StormClient.lua", "/lua/client/storm/StormClient.lua", null);
        assertEquals(expected, closure.prototype.origin);
        Prototype onGameStart = closure.prototype.prototypes[0];
        assertEquals(expected, onGameStart.origin);
    }

    @Test
    void bareNameIsBothFileAndFilename() throws Exception {
        LuaClosure closure = LuaPatchUtils.compile("", "console");

        assertEquals(new ChunkOrigin("console", "console", null), closure.prototype.origin);
    }
}
