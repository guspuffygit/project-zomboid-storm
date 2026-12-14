package io.pzstorm.storm.advice.chunkstream;

import io.pzstorm.storm.client.ClientChunkStreamMetrics;
import net.bytebuddy.asm.Advice;
import zombie.network.GameClient;
import zombie.network.PacketTypes;
import zombie.network.anticheats.Result;

/**
 * Counts outgoing packets the client silently drops for exceeding the packet type's rate limit.
 *
 * <p>On the client, {@code PacketType.send} acts on this result: {@code if (!result.isAccepted())
 * connection.cancelPacket(); return;}. It returns normally, so the caller cannot tell the packet
 * went nowhere. For chunk streaming that is the worst possible failure — {@code
 * WorldStreamer.updateMain} has already moved those requests into {@code sentRequests}, and the
 * client has no resend timer so nothing ever retries them: the server never saw the request, so its
 * ChunkNotReady timeout never arms, and the chunk stays missing until the chunk map re-wants it.
 * The server calls the same method for inbound packets, which is why this is gated on {@code
 * GameClient.client}.
 *
 * <p>Fails soft by design. The catch covers {@code ExceptionInInitializerError} and {@code
 * NoClassDefFoundError} from the metrics class, which are {@code Error}s and would otherwise escape
 * into the send path of every packet the client writes.
 */
public class PacketLimitAdvice {

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Argument(0) PacketTypes.PacketType packetType, @Advice.Return Result result) {
        if (!GameClient.client || result == null || result.isAccepted()) {
            return;
        }
        try {
            ClientChunkStreamMetrics.recordSuppressedPacket(packetType.name());
        } catch (Throwable ignored) {
            // a dropped metric must never become a dropped packet's second failure
        }
    }
}
