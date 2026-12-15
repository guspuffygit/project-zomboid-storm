package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.EveryHoursEvent;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.network.GameServer;

/**
 * Sends each player the server's count of the hours they have survived, every in-game hour. The
 * client and the server count separately and the server's count runs slower on uneven ticks, so
 * without this the client shows more days than the server accepts for a safehouse or a faction.
 *
 * <p>{@code media/lua/client/StormHoursSurvivedSync.lua} applies the count.
 */
public final class HoursSurvivedSync {

    static final String MODULE = "Storm";
    static final String COMMAND = "hoursSurvived";

    private HoursSurvivedSync() {}

    @SubscribeEvent
    public static void onEveryHours(EveryHoursEvent event) {
        if (!GameServer.server) {
            return;
        }
        for (IsoPlayer player : GameServer.getPlayers()) {
            if (player.isDead()) {
                continue;
            }
            KahluaTable args = LuaManager.platform.newTable();
            args.rawset("onlineID", (double) player.getOnlineID());
            args.rawset("hours", player.getHoursSurvived());
            GameServer.sendServerCommand(player, MODULE, COMMAND, args);
        }
    }
}
