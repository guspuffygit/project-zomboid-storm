package io.pzstorm.storm.hotreload;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.stdlib.BaseLib;
import se.krka.kahlua.vm.ChunkOrigin;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;

class LuaHotReloadTest implements UnitTest {

    @Test
    void inlineSourceGetsPlaceholderFilenameAndNoMod() {
        assertEquals(
                new ChunkOrigin("storm-hotreload.lua", "storm-hotreload.lua", null),
                LuaHotReload.origin(null, null));
        assertEquals(
                new ChunkOrigin("storm-hotreload.lua", "storm-hotreload.lua", null),
                LuaHotReload.origin("  ", null));
    }

    @Test
    void pathSetsBasenameAndFullPath() {
        assertEquals(
                new ChunkOrigin("probe.lua", "/tmp/x/probe.lua", null),
                LuaHotReload.origin("/tmp/x/probe.lua", null));
        assertEquals(
                new ChunkOrigin("Sounds.lua", "C:\\mods\\casino\\Sounds.lua", null),
                LuaHotReload.origin("C:\\mods\\casino\\Sounds.lua", null));
    }

    @Test
    void modIdIsCarriedWithOrWithoutPath() {
        assertEquals(
                new ChunkOrigin("storm-hotreload.lua", "storm-hotreload.lua", "atf-casino"),
                LuaHotReload.origin(null, "atf-casino"));
        assertEquals(
                new ChunkOrigin("probe.lua", "/tmp/probe.lua", "atf-casino"),
                LuaHotReload.origin("/tmp/probe.lua", "atf-casino"));
    }

    @Test
    void compiledChunkAndNestedFunctionsCarryTheOrigin() throws Exception {
        J2SEPlatform platform = new J2SEPlatform();
        KahluaTable env = platform.newTable();
        BaseLib.register(env);
        ChunkOrigin origin = LuaHotReload.origin("/tmp/probe.lua", "atf-casino");

        LuaClosure closure =
                LuaHotReload.compile("local function f() return 1 end return f", origin, env);

        assertEquals(origin, closure.prototype.origin);
        assertEquals(origin, closure.prototype.prototypes[0].origin);
        assertEquals("probe.lua", closure.prototype.name);
    }
}
