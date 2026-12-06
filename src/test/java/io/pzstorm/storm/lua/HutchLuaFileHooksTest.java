package io.pzstorm.storm.lua;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.stdlib.BaseLib;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;

/**
 * Runs the hutch file hooks in a standalone Kahlua VM against stub game objects. The stubs stand in
 * for the Java objects the real hooks call, so this proves the hook logic, not that the game API
 * still has these methods.
 */
class HutchLuaFileHooksTest implements UnitTest {

    private static final String PUT_HOOK =
            "/lua/filehooks/shared/TimedActions/Animals/ISPutAnimalInHutch.lua";
    private static final String MENU_HOOK = "/lua/filehooks/client/ISUI/Hutch/ISHutchMenu.lua";

    private static final String STUBS =
            """
            calls = {}
            instanceof = function(o, cls) return type(o) == "table" and o.class == cls end
            getText = function(key) return key end
            HaloTextHelper = { addBadText = function(player, text) calls.halo = text end }
            sendRemoveItemFromContainer = function(inv, item) calls.sentRemove = true end
            ISPutAnimalInHutch = { complete = function() calls.vanilla = true end }
            ISHutchMenu = { onPutAnimalInsideHutch = function(hutch, player) calls.walked = true end }
            print = function(s) calls.printed = s end
            server = true
            isServer = function() return server end
            SandboxVars = { Storm = { AnimalCoopFixes = true } }

            local behavior = { setHourBeforeLeavingHutch = function(self, h) calls.hour = h end }
            local animal = {
                getBehavior = function(self) return behavior end,
                setItemID = function(self, id) calls.itemId = id end,
                getAnimalID = function(self) return 42 end,
                getOnlineID = function(self) return 7 end,
            }
            item = { class = "AnimalInventoryItem", getAnimal = function(self) return animal end }
            local inventory = { Remove = function(self, i) calls.removed = true end }
            character = {
                primary = item,
                getPrimaryHandItem = function(self) return self.primary end,
                getInventory = function(self) return inventory end,
                setPrimaryHandItem = function(self, i) self.primary = i end,
                setSecondaryHandItem = function(self, i) end,
            }
            local square = {
                getX = function(self) return 100 end,
                getY = function(self) return 200 end,
                getZ = function(self) return 0 end,
            }
            function makeAction(accepts, inside, containsFails)
                local action = { character = character, hutch = {
                    addAnimalInside = function(self, a) calls.added = true return accepts end,
                    getAnimalInside = function(self)
                        return { containsValue = function(self, a)
                            calls.checked = true
                            if containsFails then error("containsValue failed") end
                            return inside
                        end }
                    end,
                    getSquare = function(self) return square end,
                } }
                setmetatable(action, { __index = ISPutAnimalInHutch })
                return action
            end
            function makeHutch(inside, nestHens, maxAnimals)
                return {
                    getAnimalInside = function(self) return { size = function() return inside end } end,
                    getMaxAnimals = function(self) return maxAnimals end,
                    getMaxNestBox = function(self) return 3 end,
                    getAnimalInNestBox = function(self, i)
                        if i < nestHens then return {} end
                        return nil
                    end,
                }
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
    }

    @Test
    void everyHookShipsInTheJar() throws Exception {
        for (Map.Entry<String, String> hook : LuaFileHooks.hooks().entrySet()) {
            assertNotNull(resource(hook.getValue()), hook.getKey());
        }
    }

    @Test
    void fullCoopKeepsTheAnimalInHand() throws Exception {
        run(resource(PUT_HOOK));
        Object[] result = run("return makeAction(false, false):complete()");

        assertEquals(Boolean.FALSE, result[1]);
        KahluaTable calls = calls();
        assertEquals(Boolean.TRUE, calls.rawget("added"));
        assertEquals(Boolean.TRUE, calls.rawget("checked"));
        assertNull(calls.rawget("removed"), "item must stay in the inventory");
        assertNull(calls.rawget("sentRemove"));
        assertNull(calls.rawget("vanilla"));
        assertNull(calls.rawget("itemId"));
        assertNull(calls.rawget("printed"));
        assertEquals("IGUI_PutAnimalInHutch_HutchFull", calls.rawget("halo"));
        assertEquals(env.rawget("item"), ((KahluaTable) env.rawget("character")).rawget("primary"));
    }

    @Test
    void alreadyInsideDropsTheHandCopy() throws Exception {
        run(resource(PUT_HOOK));
        Object[] result = run("return makeAction(false, true):complete()");

        assertEquals(Boolean.TRUE, result[1]);
        KahluaTable calls = calls();
        assertEquals(Boolean.TRUE, calls.rawget("removed"));
        assertEquals(Boolean.TRUE, calls.rawget("sentRemove"));
        assertNull(calls.rawget("halo"));
        assertEquals(0.0, calls.rawget("itemId"));
        assertEquals(1.0, calls.rawget("hour"));
        String printed = (String) calls.rawget("printed");
        assertNotNull(printed);
        assertTrue(printed.contains("already inside"), printed);
        assertTrue(printed.contains("animalId=42"), printed);
        assertNull(((KahluaTable) env.rawget("character")).rawget("primary"));
    }

    @Test
    void acceptedPutRemovesTheItemLikeVanilla() throws Exception {
        run(resource(PUT_HOOK));
        Object[] result = run("return makeAction(true, false):complete()");

        assertEquals(Boolean.TRUE, result[1]);
        KahluaTable calls = calls();
        assertEquals(Boolean.TRUE, calls.rawget("removed"));
        assertEquals(Boolean.TRUE, calls.rawget("sentRemove"));
        assertEquals(1.0, calls.rawget("hour"));
        assertNull(calls.rawget("halo"));
        assertNull(calls.rawget("checked"));
        assertNull(calls.rawget("itemId"));
        assertNull(calls.rawget("printed"));
        assertNull(((KahluaTable) env.rawget("character")).rawget("primary"));
    }

    @Test
    void serverWithCoopFixesOffRunsVanilla() throws Exception {
        run(resource(PUT_HOOK));
        run("SandboxVars.Storm.AnimalCoopFixes = false");
        run("makeAction(false, false):complete()");

        KahluaTable calls = calls();
        assertEquals(Boolean.TRUE, calls.rawget("vanilla"));
        assertNull(calls.rawget("added"));
        assertNull(calls.rawget("halo"));
    }

    @Test
    void singlePlayerRunsTheHookWithoutTheOption() throws Exception {
        run(resource(PUT_HOOK));
        run("server = false SandboxVars = {}");
        run("makeAction(false, false):complete()");

        KahluaTable calls = calls();
        assertNull(calls.rawget("vanilla"));
        assertEquals("IGUI_PutAnimalInHutch_HutchFull", calls.rawget("halo"));
    }

    @Test
    void containsValueErrorKeepsTheItem() throws Exception {
        run(resource(PUT_HOOK));
        Object[] result =
                run(
                        "local ok = pcall(function() return makeAction(false, true, true):complete() end)"
                                + " return ok");

        assertEquals(Boolean.FALSE, result[1]);
        KahluaTable calls = calls();
        assertEquals(Boolean.TRUE, calls.rawget("checked"));
        assertNull(calls.rawget("sentRemove"));
        assertNull(calls.rawget("removed"));
        assertEquals(env.rawget("item"), ((KahluaTable) env.rawget("character")).rawget("primary"));
    }

    @Test
    void menuCountsNestBoxHensAgainstCapacity() throws Exception {
        run(resource(MENU_HOOK));
        run("ISHutchMenu.onPutAnimalInsideHutch(makeHutch(16, 4, 20), character)");

        assertNull(calls().rawget("walked"));
        assertEquals("IGUI_PutAnimalInHutch_HutchFull", calls().rawget("halo"));
    }

    @Test
    void menuPassesThroughWhenThereIsRoom() throws Exception {
        run(resource(MENU_HOOK));
        run("ISHutchMenu.onPutAnimalInsideHutch(makeHutch(15, 4, 20), character)");

        assertEquals(Boolean.TRUE, calls().rawget("walked"));
        assertNull(calls().rawget("halo"));
    }

    private KahluaTable calls() {
        return (KahluaTable) env.rawget("calls");
    }

    private Object[] run(String source) throws Exception {
        LuaClosure closure = LuaCompiler.loadstring(source, "hook-test", env);
        Object[] results = thread.pcall(closure, new Object[0]);
        assertEquals(Boolean.TRUE, results[0], Arrays.toString(results));
        return results;
    }

    private static String resource(String path) throws Exception {
        try (InputStream is = HutchLuaFileHooksTest.class.getResourceAsStream(path)) {
            return is == null ? null : new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
