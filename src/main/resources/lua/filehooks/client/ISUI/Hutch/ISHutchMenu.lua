-- Run by LuaFileHooks right after the game's ISHutchMenu.lua loads.
--
-- The vanilla menu lets a player put an animal in while animalInside:size() is
-- below maxAnimals. A hen sitting in a nest box is not in animalInside but still
-- needs a position when she leaves it, so count those hens too and refuse with
-- the vanilla "Hutch is full." note.

if not ISHutchMenu or not ISHutchMenu.onPutAnimalInsideHutch then
    return
end

local function nestBoxHens(hutch)
    local count = 0
    for i = 0, hutch:getMaxNestBox() do
        if hutch:getAnimalInNestBox(i) then
            count = count + 1
        end
    end
    return count
end

local onPutAnimalInsideHutch = ISHutchMenu.onPutAnimalInsideHutch

ISHutchMenu.onPutAnimalInsideHutch = function(hutch, player)
    if hutch:getAnimalInside():size() + nestBoxHens(hutch) >= hutch:getMaxAnimals() then
        HaloTextHelper.addBadText(player, getText("IGUI_PutAnimalInHutch_HutchFull"))
        return
    end
    onPutAnimalInsideHutch(hutch, player)
end
