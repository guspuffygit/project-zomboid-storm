package io.pzstorm.storm.event.packet;

import zombie.core.raknet.UdpConnection;
import zombie.network.packets.inventory.InventoryRemoveItemPacket;

/**
 * Typed event dispatched when {@link zombie.network.packets.inventory.InventoryRemoveItemPacket} is
 * processed on the server.
 */
public class InventoryRemoveItemPacketEvent extends PacketEvent {

    public InventoryRemoveItemPacketEvent(Object packet, UdpConnection connection) {
        super(packet, connection);
    }

    public InventoryRemoveItemPacket getPacket() {
        return (InventoryRemoveItemPacket) getRawPacket();
    }

    @Override
    public String getName() {
        return "InventoryRemoveItemPacketEvent";
    }
}
