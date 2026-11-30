package io.pzstorm.storm.event.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

class JarLuaTest implements UnitTest {

    private static final String PLAYER = "lua/player/A.lua";

    @Test
    void playerLuaRunsOnEveryJvmButTheServer() {
        assertTrue(StormEventHandler.shouldLoad(PLAYER, false, false));
        assertTrue(StormEventHandler.shouldLoad(PLAYER, true, false));
        assertFalse(StormEventHandler.shouldLoad(PLAYER, false, true));
    }

    @Test
    void theOtherFoldersKeepTheirJvms() {
        assertFalse(StormEventHandler.shouldLoad("lua/client/A.lua", false, false));
        assertTrue(StormEventHandler.shouldLoad("lua/client/A.lua", true, false));
        assertFalse(StormEventHandler.shouldLoad("lua/server/A.lua", true, false));
        assertTrue(StormEventHandler.shouldLoad("lua/server/A.lua", false, true));
        assertTrue(StormEventHandler.shouldLoad("lua/shared/A.lua", false, false));
        assertFalse(StormEventHandler.shouldLoad("lua/stubs/A.lua", true, false));
        assertFalse(StormEventHandler.shouldLoad("lua/filehooks/A.lua", true, false));
    }

    @Test
    void modLuaRunsEverywhereButPlayerLuaSkipsTheServer() {
        assertTrue(StormEventHandler.shouldLoadFromMod("lua/client/A.lua", false));
        assertTrue(StormEventHandler.shouldLoadFromMod("lua/server/A.lua", false));
        assertTrue(StormEventHandler.shouldLoadFromMod("lua/client/A.lua", true));
        assertTrue(StormEventHandler.shouldLoadFromMod(PLAYER, false));
        assertFalse(StormEventHandler.shouldLoadFromMod(PLAYER, true));
    }
}
