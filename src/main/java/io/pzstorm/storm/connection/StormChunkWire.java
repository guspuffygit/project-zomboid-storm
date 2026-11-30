package io.pzstorm.storm.connection;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;
import zombie.network.packets.NotRequiredInZipPacket;

/**
 * Binary response framing for the game-port chunk transfer ({@code POST /storm/game/chunks}),
 * shared by the server endpoint (writer) and the client fetcher (reader).
 *
 * <p>Per entry the server answers one of three verdicts, mirroring what the vanilla UDP path can
 * express: {@link #KIND_DATA} carries the zlib-deflated chunk bytes (vanilla {@code SentChunk}),
 * {@link #KIND_NOT_REQUIRED} carries the {@link NotRequiredInZipPacket.Result} ordinal (vanilla
 * {@code NotRequiredInZip}), and {@link #KIND_RETRY} tells the client to ask again shortly, because
 * the cell may be mid-load.
 */
public final class StormChunkWire {

    public static final byte KIND_NOT_REQUIRED = 0;
    public static final byte KIND_DATA = 1;
    public static final byte KIND_RETRY = 2;

    private static final NotRequiredInZipPacket.Result[] RESULTS =
            NotRequiredInZipPacket.Result.values();

    private StormChunkWire() {}

    /** {@code result} is set only for {@link #KIND_NOT_REQUIRED}. */
    public record Entry(
            int requestNumber,
            byte kind,
            @Nullable NotRequiredInZipPacket.Result result,
            @Nullable byte[] data) {

        public static Entry data(int requestNumber, byte[] zip) {
            return new Entry(requestNumber, KIND_DATA, null, zip);
        }

        public static Entry notRequired(int requestNumber, NotRequiredInZipPacket.Result result) {
            return new Entry(requestNumber, KIND_NOT_REQUIRED, result, null);
        }

        public static Entry retry(int requestNumber) {
            return new Entry(requestNumber, KIND_RETRY, null, null);
        }
    }

    public static byte[] write(List<Entry> entries) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buffer);
        out.writeInt(entries.size());
        for (Entry entry : entries) {
            out.writeInt(entry.requestNumber());
            out.writeByte(entry.kind());
            switch (entry.kind()) {
                case KIND_NOT_REQUIRED -> {
                    if (entry.result() == null) {
                        throw new IOException("not-required entry without result");
                    }
                    out.writeByte(entry.result().ordinal());
                }
                case KIND_DATA -> {
                    byte[] data = entry.data();
                    if (data == null) {
                        throw new IOException("data entry without payload");
                    }
                    out.writeInt(data.length);
                    out.write(data);
                }
                case KIND_RETRY -> {}
                default -> throw new IOException("unknown entry kind " + entry.kind());
            }
        }
        return buffer.toByteArray();
    }

    public static List<Entry> read(byte[] body) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        int count = in.readInt();
        if (count < 0) {
            throw new IOException("negative entry count " + count);
        }
        List<Entry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int requestNumber = in.readInt();
            byte kind = in.readByte();
            switch (kind) {
                case KIND_NOT_REQUIRED -> {
                    int ordinal = in.readUnsignedByte();
                    if (ordinal >= RESULTS.length) {
                        throw new IOException("unknown not-required result " + ordinal);
                    }
                    entries.add(Entry.notRequired(requestNumber, RESULTS[ordinal]));
                }
                case KIND_DATA -> {
                    int length = in.readInt();
                    if (length < 0 || length > body.length) {
                        throw new IOException("bad data length " + length);
                    }
                    byte[] data = new byte[length];
                    in.readFully(data);
                    entries.add(Entry.data(requestNumber, data));
                }
                case KIND_RETRY -> entries.add(Entry.retry(requestNumber));
                default -> throw new IOException("unknown entry kind " + kind);
            }
        }
        return entries;
    }
}
