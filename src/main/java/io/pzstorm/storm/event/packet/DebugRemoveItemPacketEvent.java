package io.pzstorm.storm.event.packet;

import zombie.core.raknet.UdpConnection;
import zombie.network.packets.service.DebugRemoveItemPacket;

/**
 * Typed event dispatched when {@link DebugRemoveItemPacket} is processed on the server. Admins and
 * the item-removal debug tool delete items through this packet. It runs the {@code processServer}
 * of {@link zombie.network.packets.RemoveInventoryItemFromContainerPacket}, but events dispatch by
 * exact class, so a subscriber to {@link RemoveInventoryItemFromContainerPacketEvent} must also
 * subscribe to this event to see every server-side removal.
 */
public class DebugRemoveItemPacketEvent extends RemoveInventoryItemFromContainerPacketEvent {

    public DebugRemoveItemPacketEvent(Object packet, UdpConnection connection) {
        super(packet, connection);
    }

    @Override
    public DebugRemoveItemPacket getPacket() {
        return (DebugRemoveItemPacket) getRawPacket();
    }

    @Override
    public String getName() {
        return "DebugRemoveItemPacketEvent";
    }
}
