package io.pzstorm.storm.lua;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.pzstorm.storm.UnitTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.stdlib.BaseLib;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;

/** Runs the client handler in a standalone Kahlua VM against a stub player. */
class HoursSurvivedSyncLuaTest implements UnitTest {

    private static final Path HANDLER = Path.of("media/lua/client/StormHoursSurvivedSync.lua");

    private static final String STUBS =
            """
            Events = { OnServerCommand = { Add = function(f) handler = f end } }
            hours = 50
            isLocal = true
            dead = false
            local player = {
                isLocalPlayer = function(self) return isLocal end,
                isDead = function(self) return dead end,
                setHoursSurvived = function(self, h) hours = h end,
            }
            getPlayerByOnlineID = function(id) if id == 7 then return player end return nil end
            """;

    private KahluaTable env;
    private KahluaThread thread;

    @BeforeEach
    void setUp() throws Exception {
        J2SEPlatform platform = new J2SEPlatform();
        env = platform.newTable();
        env.rawset("_G", env);
        BaseLib.register(env);
        thread = new KahluaThread(platform, env);
        thread.debugOwnerThread = Thread.currentThread();
        run(STUBS);
        run(Files.readString(HANDLER));
    }

    @Test
    void appliesTheServersCount() throws Exception {
        run("handler('Storm', 'hoursSurvived', { onlineID = 7, hours = 43.5 })");

        assertEquals(43.5, env.rawget("hours"));
    }

    @Test
    void ignoresOtherCommandsAndIncompleteArgs() throws Exception {
        run("handler('Storm', 'setHalo', { onlineID = 7, hours = 43.5 })");
        run("handler('Other', 'hoursSurvived', { onlineID = 7, hours = 43.5 })");
        run("handler('Storm', 'hoursSurvived', nil)");
        run("handler('Storm', 'hoursSurvived', { onlineID = 7 })");
        run("handler('Storm', 'hoursSurvived', { onlineID = 8, hours = 43.5 })");

        assertEquals(50.0, env.rawget("hours"));
    }

    @Test
    void leavesRemoteAndDeadPlayersAlone() throws Exception {
        run("isLocal = false handler('Storm', 'hoursSurvived', { onlineID = 7, hours = 43.5 })");
        run("isLocal = true dead = true");
        run("handler('Storm', 'hoursSurvived', { onlineID = 7, hours = 43.5 })");

        assertEquals(50.0, env.rawget("hours"));
    }

    private void run(String source) throws Exception {
        LuaClosure closure = LuaCompiler.loadstring(source, "hours-survived-test", env);
        Object[] results = thread.pcall(closure, new Object[0]);
        assertEquals(Boolean.TRUE, results[0], Arrays.toString(results));
    }
}
