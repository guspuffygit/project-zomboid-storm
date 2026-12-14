package io.pzstorm.storm.advice.chunkstream;

import io.pzstorm.storm.metrics.ChunkStreamMetrics;
import net.bytebuddy.asm.Advice;
import zombie.network.GameServer;
import zombie.network.packets.NotRequiredInZipPacket;

/**
 * Counts the replies that answer a chunk request with nothing.
 *
 * <p>{@code SameOnServer} means the client's CRC matched, or the chunk is outside the map, so the
 * payload was legitimately skipped. The other results mean the request is being abandoned: {@code
 * None} for a pruned duplicate, {@code Corrupt} for a corrupt chunk and {@code SendError} for a
 * failed send.
 *
 * <p>Called from both the main thread ({@code update}, {@code cancelDuplicateChunk}) and the
 * download worker ({@code sendArray}, {@code sendChunk}'s catch block).
 */
public class SendNotRequiredAdvice {

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.Argument(1) NotRequiredInZipPacket.Result result) {
        if (!GameServer.server) {
            return;
        }
        ChunkStreamMetrics.recordNotRequired(result.name());
    }
}
