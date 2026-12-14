package io.pzstorm.storm.advice.equipinvalidindex;

import java.util.concurrent.atomic.AtomicLong;
import zombie.core.network.ByteBufferReader;
import zombie.network.PacketTypes;

/**
 * Recognises a client {@code Equip} packet whose player index is outside the connection's four
 * slots. The index is the first short of the payload. Vanilla rejects the same range in {@code
 * ConnectionPlayer.parse}, with two log lines per packet.
 */
public class EquipInvalidIndexDrop {

    public static final int MAX_PLAYERS_PER_CONNECTION = 4;

    public static final AtomicLong DROPPED = new AtomicLong();

    public static boolean shouldDrop(Object packetType, Object reader) {
        try {
            if (packetType != PacketTypes.PacketType.Equip) {
                return false;
            }
            ByteBufferReader b = (ByteBufferReader) reader;
            if (b.remaining() < Short.BYTES) {
                return false;
            }
            short index = b.bb.getShort(b.position());
            if (index >= 0 && index < MAX_PLAYERS_PER_CONNECTION) {
                return false;
            }
            DROPPED.incrementAndGet();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
