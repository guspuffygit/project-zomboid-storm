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

if not ISPutAnimalInHutch or not ISPutAnimalInHutch.complete then
    return
end

function ISPutAnimalInHutch:complete()
    local item = self.character:getPrimaryHandItem()
    if not item or not instanceof(item, "AnimalInventoryItem") then
        return false
    end
    local animal = item:getAnimal()
    animal:getBehavior():setHourBeforeLeavingHutch(1)
    if not self.hutch:addAnimalInside(animal) then
        HaloTextHelper.addBadText(self.character, getText("IGUI_PutAnimalInHutch_HutchFull"))
        return false
    end
    sendRemoveItemFromContainer(self.character:getInventory(), item)
    self.character:getInventory():Remove(item)
    self.character:setPrimaryHandItem(nil)
    self.character:setSecondaryHandItem(nil)
    return true
end
