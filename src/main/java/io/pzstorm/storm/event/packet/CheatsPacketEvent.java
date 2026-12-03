package io.pzstorm.storm.event.packet;

import zombie.core.raknet.UdpConnection;
import zombie.network.packets.CheatsPacket;

/**
 * Typed event dispatched when {@link zombie.network.packets.CheatsPacket} is processed on the
 * server.
 */
public class CheatsPacketEvent extends PacketEvent {

    public CheatsPacketEvent(Object packet, UdpConnection connection) {
        super(packet, connection);
    }

    public CheatsPacket getPacket() {
        return (CheatsPacket) getRawPacket();
    }

    @Override
    public String getName() {
        return "CheatsPacketEvent";
    }
}
