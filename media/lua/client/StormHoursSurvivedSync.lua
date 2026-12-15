-- Applies the server's count of the hours a player has survived.
-- Server side: io.pzstorm.storm.patch.fixes.HoursSurvivedSync.
--
-- Args table: { onlineID = <number>, hours = <number> }.

local MODULE = "Storm"
local COMMAND = "hoursSurvived"

local function onServerCommand(module, command, args)
    if module ~= MODULE or command ~= COMMAND then
        return
    end
    if not args or not args.onlineID or not args.hours then
        return
    end

    local player = getPlayerByOnlineID(args.onlineID)
    if player and player:isLocalPlayer() and not player:isDead() then
        player:setHoursSurvived(args.hours)
    end
end

Events.OnServerCommand.Add(onServerCommand)
