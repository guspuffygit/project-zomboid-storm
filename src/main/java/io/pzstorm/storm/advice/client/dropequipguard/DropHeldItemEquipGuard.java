package io.pzstorm.storm.advice.client.dropequipguard;

import zombie.characters.IsoPlayer;

/**
 * Stands in for the {@code isLocal()} test in {@code IsoGameCharacter.tryPerformDropHeldItem}. An
 * {@code Equip} packet can only describe a local player, so zombies and animals this client owns
 * answer false.
 */
public class DropHeldItemEquipGuard {

    public static boolean shouldSendEquip(Object character) {
        return character instanceof IsoPlayer player && player.isLocalPlayer() && player.isLocal();
    }
}
