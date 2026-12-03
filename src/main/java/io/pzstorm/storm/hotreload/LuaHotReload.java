package io.pzstorm.storm.hotreload;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.io.IOException;
import org.jetbrains.annotations.Nullable;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.ChunkOrigin;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import zombie.Lua.LuaManager;

/**
 * Compiles and runs a Lua source string inside the game's {@link LuaManager#env} environment. Backs
 * the {@code POST /reload} endpoint of {@link HotReloadEndpoints}. The request body is the Lua
 * source, so no file on disk is read.
 *
 * <p>The chunk's {@link ChunkOrigin} decides how 42.23.0 treats the code. Its filename appears in
 * stack traces and is required by {@code MapObjects.reroute}. Its mod id makes {@code
 * LuaManager.getCallingModId} attribute the code to that mod, so guarded globals refuse it, file
 * I/O goes to {@code mod_storage/<id>/}, and {@code getModStorage()} resolves. A null mod id runs
 * the chunk as trusted vanilla code.
 */
public final class LuaHotReload {

    static final String INLINE_FILE = "storm-hotreload.lua";

    private LuaHotReload() {}

    static ChunkOrigin origin(@Nullable String path, @Nullable String modId) {
        if (path == null || path.isBlank()) {
            return new ChunkOrigin(INLINE_FILE, INLINE_FILE, modId);
        }
        int lastSlash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return new ChunkOrigin(path.substring(lastSlash + 1), path, modId);
    }

    static LuaClosure compile(String luaSource, ChunkOrigin origin, KahluaTable env)
            throws IOException {
        return LuaCompiler.loadstring(luaSource, origin.file(), env, origin);
    }

    static String run(String luaSource, ChunkOrigin origin) {
        try {
            LuaClosure closure = compile(luaSource, origin, LuaManager.env);

            Object[] results =
                    LuaManager.caller.pcall(LuaManager.thread, closure, new Object[] {""});

            if (results[0] == Boolean.TRUE) {
                if (results.length > 1) {
                    String response = String.valueOf(results[1]);
                    LOGGER.debug("Lua hot-reload returned: {}", response);
                    return "OK: " + response;
                }
                return "OK";
            }
            String errorMessage = String.valueOf(results[1]);
            LOGGER.error("Lua hot-reload execution failed: {}", errorMessage);
            return "ERROR: " + errorMessage;
        } catch (Exception e) {
            LOGGER.error("Failed to run Lua hot-reload source", e);
            return "ERROR: " + e.getMessage();
        }
    }
}
