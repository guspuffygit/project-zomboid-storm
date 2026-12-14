package io.pzstorm.storm.event.packet;

import zombie.core.raknet.UdpConnection;
import zombie.network.packets.inventory.InventoryUpdateItemPacket;

/**
 * Typed event dispatched when {@link zombie.network.packets.inventory.InventoryUpdateItemPacket} is
 * processed on the server.
 */
public class InventoryUpdateItemPacketEvent extends PacketEvent {

    public InventoryUpdateItemPacketEvent(Object packet, UdpConnection connection) {
        super(packet, connection);
    }

    public InventoryUpdateItemPacket getPacket() {
        return (InventoryUpdateItemPacket) getRawPacket();
    }

    @Override
    public String getName() {
        return "InventoryUpdateItemPacketEvent";
    }
}
