package io.pzstorm.storm.event.packet;

import zombie.core.raknet.UdpConnection;
import zombie.network.packets.character.ChangePlayerStatsPacket;

/**
 * Typed event dispatched when {@link zombie.network.packets.character.ChangePlayerStatsPacket} is
 * processed on the server.
 */
public class ChangePlayerStatsPacketEvent extends PacketEvent {

    public ChangePlayerStatsPacketEvent(Object packet, UdpConnection connection) {
        super(packet, connection);
    }

    public ChangePlayerStatsPacket getPacket() {
        return (ChangePlayerStatsPacket) getRawPacket();
    }

    @Override
    public String getName() {
        return "ChangePlayerStatsPacketEvent";
    }
}
