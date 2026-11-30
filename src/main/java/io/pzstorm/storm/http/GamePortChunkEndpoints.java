package io.pzstorm.storm.http;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.connection.StormChunkWire;
import io.pzstorm.storm.connection.StormTcpSessionRegistry.Session;
import io.pzstorm.storm.util.StormServerTaskQueue;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import zombie.ChunkMapFilenames;
import zombie.characters.Capability;
import zombie.iso.IsoChunk;
import zombie.network.ChunkChecksum;
import zombie.network.ServerMap;
import zombie.network.packets.NotRequiredInZipPacket;

/**
 * Serves world-chunk downloads over the game-port TCP channel for the loading phase, replacing
 * vanilla's {@code RequestZipList} → {@code SentChunk} UDP pipeline (1000-byte fragments, one
 * 20-chunk batch per server tick per connection).
 *
 * <p>The split of work mirrors vanilla's {@code PlayerDownloadServer} exactly: chunks that are
 * loaded in {@code ServerMap} are serialized <b>on the server main thread</b> (via {@link
 * StormServerTaskQueue}, matching {@code PlayerDownloadServer.update()}), while disk reads ({@code
 * IsoChunk.SafeRead}, per-coordinate read lock), CRC checks and zlib compression run on the HTTP
 * pool thread (matching the vanilla worker thread). Batches are capped at vanilla's 20-chunk ccr
 * size so the main-thread cost per request equals vanilla's per-tick cost.
 *
 * <p>A chunk that is not loaded and has no readable file gets a {@code RETRY} verdict where vanilla
 * calls {@code queueUntilGenerated}, because the cell may be mid-load. The client owns the retry
 * loop and hands a chunk that stays unready to vanilla's UDP queue.
 */
public class GamePortChunkEndpoints {

    private static final long SERIALIZE_TIMEOUT_SECONDS = 15;
    private static final int MAX_BATCH_SIZE = 20;

    public record ChunkBatchBody(List<Entry> requests) {
        public record Entry(int requestNumber, int wx, int wy, long crc) {}
    }

    record Serialized(byte[][] raw, NotRequiredInZipPacket.Result[] results) {}

    @GameHttpEndpoint(path = "/storm/game/chunks", method = "POST")
    public static void chunks(HttpRequestEvent event, ChunkBatchBody body) throws IOException {
        Session session = GamePortHandshakeEndpoints.requireSession(event);
        if (session == null) {
            return;
        }
        if (GamePortHandshakeEndpoints.requireConnection(event, session, Capability.LoginOnServer)
                == null) {
            return;
        }
        List<ChunkBatchBody.Entry> requests = body.requests();
        if (requests == null || requests.isEmpty() || requests.size() > MAX_BATCH_SIZE) {
            event.send(400, "batch must contain 1.." + MAX_BATCH_SIZE + " requests");
            return;
        }
        try {
            Serialized serialized =
                    StormServerTaskQueue.submit(() -> serializeLoaded(requests))
                            .get(SERIALIZE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            List<StormChunkWire.Entry> entries = new ArrayList<>(requests.size());
            for (int i = 0; i < requests.size(); i++) {
                entries.add(resolve(requests.get(i), serialized.raw()[i], serialized.results()[i]));
            }
            event.setContentType("application/octet-stream");
            event.send(200, StormChunkWire.write(entries));
        } catch (TimeoutException e) {
            event.send(503, "server busy");
        } catch (Exception e) {
            LOGGER.error("Failed to serve chunk batch over TCP", e);
            event.send(500, "chunk batch failed");
        }
    }

    /**
     * Mirrors the in-memory branch of {@code PlayerDownloadServer.update()}: serialize every
     * requested chunk that is loaded in {@code ServerMap}. Main thread only; {@code raw[i]} stays
     * null for not-loaded chunks (resolved from disk on the HTTP thread). {@code results[i]} is
     * {@code Corrupt} for a chunk the server could not read and {@code SendError} for a
     * serialization error.
     */
    static Serialized serializeLoaded(List<ChunkBatchBody.Entry> requests) {
        byte[][] raw = new byte[requests.size()][];
        NotRequiredInZipPacket.Result[] results =
                new NotRequiredInZipPacket.Result[requests.size()];
        ByteBuffer bb = ByteBuffer.allocate(16384);
        CRC32 crc32 = new CRC32();
        for (int i = 0; i < requests.size(); i++) {
            ChunkBatchBody.Entry request = requests.get(i);
            if (ServerMap.instance.getChunkIsCorrupt(request.wx(), request.wy())) {
                results[i] = NotRequiredInZipPacket.Result.Corrupt;
                continue;
            }
            IsoChunk chunk = ServerMap.instance.getChunk(request.wx(), request.wy());
            if (chunk != null && chunk.loaded) {
                try {
                    bb = chunk.Save(bb, crc32, false);
                    raw[i] = Arrays.copyOf(bb.array(), bb.position());
                } catch (Exception e) {
                    LOGGER.error(
                            "Failed to serialize chunk {},{} for TCP transfer",
                            request.wx(),
                            request.wy(),
                            e);
                    results[i] = NotRequiredInZipPacket.Result.SendError;
                }
            }
        }
        return new Serialized(raw, results);
    }

    /** Disk fallback + CRC shortcut + compression; mirrors {@code WorkerThread.sendArray}. */
    static StormChunkWire.Entry resolve(
            ChunkBatchBody.Entry request, byte[] raw, NotRequiredInZipPacket.Result result)
            throws IOException {
        if (result != null) {
            return StormChunkWire.Entry.notRequired(request.requestNumber(), result);
        }
        if (raw == null) {
            if (request.crc() != 0
                    && ChunkChecksum.getChecksum(request.wx(), request.wy()) == request.crc()) {
                return StormChunkWire.Entry.notRequired(
                        request.requestNumber(), NotRequiredInZipPacket.Result.SameOnServer);
            }
            File file = ChunkMapFilenames.instance.getFilename(request.wx(), request.wy());
            if (file == null || !file.exists()) {
                return StormChunkWire.Entry.retry(request.requestNumber());
            }
            ByteBuffer bb = IsoChunk.SafeRead(request.wx(), request.wy(), null);
            if (!IsoChunk.validateByteBufferHeader(bb)) {
                return StormChunkWire.Entry.retry(request.requestNumber());
            }
            raw = Arrays.copyOf(bb.array(), bb.limit());
        }
        if (request.crc() != 0) {
            CRC32 crc = new CRC32();
            crc.update(raw, 0, raw.length);
            if (crc.getValue() == request.crc()) {
                return StormChunkWire.Entry.notRequired(
                        request.requestNumber(), NotRequiredInZipPacket.Result.SameOnServer);
            }
        }
        return StormChunkWire.Entry.data(request.requestNumber(), deflate(raw));
    }

    /** zlib, default level — what the client's shared {@code Inflater} expects. */
    private static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater();
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, raw.length / 4));
            byte[] buffer = new byte[8192];
            while (!deflater.finished()) {
                out.write(buffer, 0, deflater.deflate(buffer));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }
}
