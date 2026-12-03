package io.pzstorm.storm.event.packet;

import zombie.core.raknet.UdpConnection;
import zombie.network.packets.inventory.InventoryRequestItemPacket;

/**
 * Typed event dispatched when {@link zombie.network.packets.inventory.InventoryRequestItemPacket}
 * is processed on the server.
 */
public class InventoryRequestItemPacketEvent extends PacketEvent {

    public InventoryRequestItemPacketEvent(Object packet, UdpConnection connection) {
        super(packet, connection);
    }

    public InventoryRequestItemPacket getPacket() {
        return (InventoryRequestItemPacket) getRawPacket();
    }

    @Override
    public String getName() {
        return "InventoryRequestItemPacketEvent";
    }
}
