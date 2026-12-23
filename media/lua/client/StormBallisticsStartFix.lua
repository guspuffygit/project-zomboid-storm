-- CombatManager keeps one static ballistics start and end point for every character.
-- On a multiplayer client each aiming remote player overwrites it every frame, so the
-- local shot measures weapon range from another player's gun and drops targets that
-- are in range. OnWeaponSwingHitPoint fires just before the hit list is built.

local failureLogged = false

local function onWeaponSwingHitPoint(character, weapon)
    if not isClient() then
        return
    end
    if not character or not weapon or not instanceof(character, "IsoPlayer") then
        return
    end
    if not character:isLocalPlayer() or not weapon:isAimedFirearm() then
        return
    end

    -- The vanilla Attack hook returns early while an attack is started, so nothing fires twice.
    if not character:isAttackStarted() or character:isDoShove() or character:isDoGrapple() then
        return
    end
    if character:getPrimaryHandItem() ~= weapon or not character:getBallisticsController() then
        return
    end

    local aimAtFloor = character:isAimAtFloor()
    local aimAtFloorDistance = character:aimAtFloorTargetDistance()

    -- AttemptAttack recomputes both points from the local muzzle.
    -- An error from another mod's Attack hook must not skip the restore below.
    local ok, err = pcall(character.AttemptAttack, character, 0)
    if not ok and not failureLogged then
        failureLogged = true
        print("[Storm] StormBallisticsStartFix: AttemptAttack failed: " .. tostring(err))
    end

    -- calculateAttackVars can turn a target inside minimum range into a shove
    -- and can retarget the shot between standing and prone.
    character:setDoShove(false)
    character:setDoGrapple(false)
    character:setAimAtFloor(aimAtFloor, aimAtFloorDistance)
end

Events.OnWeaponSwingHitPoint.Add(onWeaponSwingHitPoint)
