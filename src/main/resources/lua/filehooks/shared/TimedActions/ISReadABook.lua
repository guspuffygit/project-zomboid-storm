-- Run by LuaFileHooks right after the game's ISReadABook.lua loads, so every mod
-- override of complete() wraps this one.
--
-- Vanilla complete() sets the book to its full page count but leaves the
-- character's own count at the last ReadAPage tick, often one page short. The
-- tooltip and the read checkmark use the character's count, and a client loads
-- it from the server on join, so a finished book shows as unread after a rejoin.

if not ISReadABook or not ISReadABook.complete then
    return
end

local vanillaComplete = ISReadABook.complete

function ISReadABook:complete()
    local result = vanillaComplete(self)

    -- The server force-stops a book the character cannot learn from and resets it to 0.
    if self.forceStopped then
        return result
    end

    local pages = self.item:getNumberOfPages()
    if pages > 0 then
        self.character:setAlreadyReadPages(self.item:getFullType(), pages)
    end
    return result
end
