package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnGameStartEvent;
import java.util.ArrayList;
import zombie.Lua.LuaManager;
import zombie.ZomboidFileSystem;
import zombie.worldMap.streets.WorldMapStreets;

/**
 * Clips and intersects each map's street data behind the loading screen.
 *
 * <p>Vanilla does that work in one frame the first time the world map opens. The result is cached
 * on the per-file street data, which every map window shares. Runs on the game thread because the
 * street code uses shared static scratch state.
 */
public final class WorldMapStreetPrewarm {

    private WorldMapStreetPrewarm() {}

    @SubscribeEvent
    public static void onGameStart(OnGameStartEvent event) {
        try {
            long start = System.nanoTime();
            ArrayList<String> dirs = LuaManager.GlobalObject.getLotDirectories();
            int files = 0;
            for (int i = 0; dirs != null && i < dirs.size(); i++) {
                String file = "media/maps/" + dirs.get(i) + "/streets.xml";
                if (!LuaManager.GlobalObject.fileExists(file)) {
                    continue;
                }
                WorldMapStreets data =
                        WorldMapStreets.getOrCreateData(
                                file, ZomboidFileSystem.instance.getString(file));
                data.checkForEdits();
                files++;
            }
            LOGGER.info(
                    "Prewarmed {} world map street files in {} ms",
                    files,
                    (System.nanoTime() - start) / 1_000_000L);
        } catch (Throwable t) {
            LOGGER.warn("World map street prewarm failed; the first map open does the work", t);
        }
    }
}
