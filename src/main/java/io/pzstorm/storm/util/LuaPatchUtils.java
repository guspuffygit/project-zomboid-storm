package io.pzstorm.storm.util;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.io.IOException;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.ChunkOrigin;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import zombie.Lua.LuaManager;

public class LuaPatchUtils {
    public static boolean doesLuaFunctionExist(String tableName, String functionName) {
        KahluaTable env = LuaManager.env;
        if (env == null) {
            return false;
        }

        Object tableObj = env.rawget(tableName);

        if (!(tableObj instanceof KahluaTable table)) {
            return false;
        }

        Object functionObj = table.rawget(functionName);

        // 5. Check if the function exists (is not null)
        return functionObj != null;
    }

    public static void injectLuaCode(String luaCode, String fileName) {
        try {
            LOGGER.debug("Injecting luacode: {}", fileName);

            LuaClosure closure = compile(luaCode, fileName);
            LuaManager.caller.pcall(LuaManager.thread, closure);
        } catch (Exception e) {
            LOGGER.error("Unable to inject lua code: {}", fileName);
            LOGGER.error("Code to inject:\n{}", luaCode, e);
        }
    }

    /**
     * Compiles Lua source in the global environment with {@code name} as the chunk's file name. The
     * three-argument {@link LuaCompiler#loadstring} leaves the origin empty, and an event callback
     * with no file name breaks the event manager's reroute.
     */
    public static LuaClosure compile(String luaCode, String name) throws IOException {
        String file = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        return LuaCompiler.loadstring(
                luaCode, name, LuaManager.env, new ChunkOrigin(file, name, null));
    }
}
