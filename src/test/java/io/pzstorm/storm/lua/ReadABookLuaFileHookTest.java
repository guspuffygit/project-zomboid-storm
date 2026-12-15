package io.pzstorm.storm.lua;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.stdlib.BaseLib;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;

/** Runs the ISReadABook file hook in a standalone Kahlua VM against stub game objects. */
class ReadABookLuaFileHookTest implements UnitTest {

    private static final String HOOK = "/lua/filehooks/shared/TimedActions/ISReadABook.lua";

    private static final String STUBS =
            """
            ISReadABook = {}
            function ISReadABook:complete()
                if self.forceStopped then return true end
                self.item.read = self.item:getNumberOfPages()
                return true
            end
            function makeAction(total, characterPages, forceStopped)
                local action = {
                    forceStopped = forceStopped,
                    item = {
                        read = characterPages,
                        getNumberOfPages = function(self) return total end,
                        getFullType = function(self) return "Base.BookMasonry2" end,
                    },
                    character = {
                        read = { ["Base.BookMasonry2"] = characterPages },
                        setAlreadyReadPages = function(self, fullType, pages)
                            self.read[fullType] = pages
                        end,
                    },
                }
                setmetatable(action, { __index = ISReadABook })
                return action
            end
            function finish(total, characterPages, forceStopped)
                local action = makeAction(total, characterPages, forceStopped)
                local result = action:complete()
                return result, action.character.read["Base.BookMasonry2"], action.item.read
            end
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
        run(resource(HOOK));
    }

    @Test
    void hookIsRegisteredForTheGameFile() {
        assertEquals(HOOK, LuaFileHooks.hooks().get("lua/shared/TimedActions/ISReadABook.lua"));
    }

    @Test
    void finishedBookFillsTheCharacterCount() throws Exception {
        Object[] result = run("return finish(260, 259, nil)");

        assertEquals(Boolean.TRUE, result[1]);
        assertEquals(260.0, result[2]);
        assertEquals(260.0, result[3]);
    }

    @Test
    void forceStoppedBookKeepsItsReset() throws Exception {
        Object[] result = run("return finish(260, 0, true)");

        assertEquals(Boolean.TRUE, result[1]);
        assertEquals(0.0, result[2]);
        assertEquals(0.0, result[3]);
    }

    @Test
    void literatureWithoutPagesIsLeftAlone() throws Exception {
        Object[] result = run("return finish(-1, 0, nil)");

        assertEquals(Boolean.TRUE, result[1]);
        assertEquals(0.0, result[2]);
    }

    private Object[] run(String source) throws Exception {
        LuaClosure closure = LuaCompiler.loadstring(source, "hook-test", env);
        Object[] results = thread.pcall(closure, new Object[0]);
        assertTrue(Boolean.TRUE.equals(results[0]), Arrays.toString(results));
        return results;
    }

    private static String resource(String path) throws Exception {
        try (InputStream is = ReadABookLuaFileHookTest.class.getResourceAsStream(path)) {
            assertNotNull(is, path);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
