-- Run by LuaFileHooks right after the game's ISPutAnimalInHutch.lua loads, so
-- every mod override of complete() wraps this one.
--
-- Vanilla complete() ignores the result of IsoHutch:addAnimalInside and removes
-- the animal item anyway. The add fails when every position is taken, and a hen
-- sitting in a nest box still holds a position, so a coop that looks half empty
-- can refuse. The refused animal ends up in no hutch, on no square and in no
-- inventory. Nothing saves it, and the next restart deletes it.
--
-- This complete() keeps the animal in the player's hands when the add fails.
-- The add also returns false when the coop already holds this animal. The hook
-- then lets the coop keep her, clears her item id and drops the hand item.
--
-- On a server it runs only while Storm.AnimalCoopFixes is on, and calls the
-- game's complete() otherwise.

if not ISPutAnimalInHutch or not ISPutAnimalInHutch.complete then
    return
end

local vanillaComplete = ISPutAnimalInHutch.complete

function ISPutAnimalInHutch:complete()
    if isServer() and not (SandboxVars.Storm and SandboxVars.Storm.AnimalCoopFixes) then
        return vanillaComplete(self)
    end
    local item = self.character:getPrimaryHandItem()
    if not item or not instanceof(item, "AnimalInventoryItem") then
        return false
    end
    local animal = item:getAnimal()
    animal:getBehavior():setHourBeforeLeavingHutch(1)
    if not self.hutch:addAnimalInside(animal) then
        if not self.hutch:getAnimalInside():containsValue(animal) then
            HaloTextHelper.addBadText(self.character, getText("IGUI_PutAnimalInHutch_HutchFull"))
            return false
        end
        animal:setItemID(0)
        local sq = self.hutch:getSquare()
        print(
            "[Storm] hutch put: animal already inside, animalId="
                .. tostring(animal:getAnimalID())
                .. " onlineId="
                .. tostring(animal:getOnlineID())
                .. " hutch="
                .. tostring(sq and sq:getX())
                .. ","
                .. tostring(sq and sq:getY())
                .. ","
                .. tostring(sq and sq:getZ())
        )
    end
    sendRemoveItemFromContainer(self.character:getInventory(), item)
    self.character:getInventory():Remove(item)
    self.character:setPrimaryHandItem(nil)
    self.character:setSecondaryHandItem(nil)
    return true
end
