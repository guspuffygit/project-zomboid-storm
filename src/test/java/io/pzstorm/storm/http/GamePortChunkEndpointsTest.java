package io.pzstorm.storm.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.connection.StormChunkWire;
import io.pzstorm.storm.http.GamePortChunkEndpoints.ChunkBatchBody;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.CRC32;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.ChunkMapFilenames;
import zombie.iso.IsoMetaGrid;
import zombie.network.ServerMap;
import zombie.network.packets.NotRequiredInZipPacket;

class GamePortChunkEndpointsTest implements UnitTest {

    private static final int WX = 31234;
    private static final int WY = 31235;

    private static final int CHUNKS_PER_META_CELL = 32;

    @TempDir Path cacheDir;

    private Object savedCacheDir;
    private File file;

    @BeforeEach
    void redirectChunkFiles() throws Exception {
        Field field = cacheDirField();
        savedCacheDir = field.get(ChunkMapFilenames.instance);
        field.set(ChunkMapFilenames.instance, cacheDir.toString());
        file = ChunkMapFilenames.instance.getFilename(WX, WY);
        assertTrue(file.toPath().startsWith(cacheDir));
        file.getParentFile().mkdirs();
    }

    @AfterEach
    void restoreChunkFiles() throws Exception {
        cacheDirField().set(ChunkMapFilenames.instance, savedCacheDir);
    }

    private static Field cacheDirField() throws Exception {
        Field field = ChunkMapFilenames.class.getDeclaredField("cacheDir");
        field.setAccessible(true);
        return field;
    }

    private static ChunkBatchBody.Entry request() {
        return new ChunkBatchBody.Entry(7, WX, WY, 0);
    }

    private static byte[] validChunk() {
        ByteBuffer bb = ByteBuffer.allocate(64);
        bb.putInt(5, 64);
        for (int i = 17; i < 64; i++) {
            bb.put(i, (byte) i);
        }
        CRC32 crc = new CRC32();
        crc.update(bb.array(), 17, 47);
        bb.putLong(9, crc.getValue());
        return bb.array();
    }

    @Test
    void mainThreadVerdictsReachTheWireUnchanged() throws Exception {
        for (NotRequiredInZipPacket.Result result :
                List.of(
                        NotRequiredInZipPacket.Result.Corrupt,
                        NotRequiredInZipPacket.Result.SendError)) {
            StormChunkWire.Entry entry = GamePortChunkEndpoints.resolve(request(), null, result);
            assertEquals(StormChunkWire.KIND_NOT_REQUIRED, entry.kind());
            assertEquals(result, entry.result());
        }
    }

    @Test
    void readableFileIsSent() throws Exception {
        Files.write(file.toPath(), validChunk());
        assertEquals(
                StormChunkWire.KIND_DATA,
                GamePortChunkEndpoints.resolve(request(), null, null).kind());
    }

    @Test
    void missingFileIsRetried() throws Exception {
        assertEquals(
                StormChunkWire.KIND_RETRY,
                GamePortChunkEndpoints.resolve(request(), null, null).kind());
    }

    @Test
    void truncatedOrAlteredFileIsRetriedInsteadOfSent() throws Exception {
        byte[] altered = validChunk();
        altered[40] ^= 1;
        for (byte[] bytes : List.of(new byte[0], new byte[40], altered)) {
            Files.write(file.toPath(), bytes);
            assertEquals(
                    StormChunkWire.KIND_RETRY,
                    GamePortChunkEndpoints.resolve(request(), null, null).kind());
        }
    }

    @Test
    void chunkInTheCorruptListIsReportedCorrupt() throws Exception {
        IsoMetaGrid grid = new IsoMetaGrid();
        grid.minX = Math.floorDiv(WX, CHUNKS_PER_META_CELL);
        grid.minY = Math.floorDiv(WY, CHUNKS_PER_META_CELL);
        ServerMap.ServerCell cell = new ServerMap.ServerCell();
        cell.isLoaded = true;
        cell.corruptChunks.add((WX << 16) + WY);

        ServerMap saved = ServerMap.instance;
        ServerMap map = new ServerMap();
        field("grid").set(map, grid);
        field("width").set(map, 1);
        field("height").set(map, 1);
        map.cellMap = new ServerMap.ServerCell[] {cell};
        ServerMap.instance = map;
        try {
            GamePortChunkEndpoints.Serialized serialized =
                    GamePortChunkEndpoints.serializeLoaded(
                            List.of(request(), new ChunkBatchBody.Entry(8, WX + 1, WY, 0)));

            assertEquals(NotRequiredInZipPacket.Result.Corrupt, serialized.results()[0]);
            assertNull(serialized.results()[1]);
        } finally {
            ServerMap.instance = saved;
        }
    }

    private static Field field(String name) throws Exception {
        Field field = ServerMap.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
