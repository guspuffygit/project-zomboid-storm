package io.pzstorm.storm.advice.apop;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import java.io.BufferedInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.characters.animals.VirtualAnimal;
import zombie.core.random.RandStandard;

/**
 * Drives the apop save and load-sizing paths with a stand-in cell whose {@code save(ByteBuffer)}
 * writes a payload of a chosen size, and reads files back the way vanilla {@code
 * AnimalCell.load(String)} does.
 */
class ApopCellFilesTest implements UnitTest {

    private static final byte[] OLD = {1, 2, 3, 4};

    @TempDir Path dir;

    static final class FakeCell {
        final byte[] payload;
        final boolean fail;

        FakeCell(int size, boolean fail) {
            payload = new byte[size];
            new Random(size).nextBytes(payload);
            this.fail = fail;
        }

        void save(ByteBuffer out) {
            if (fail) {
                throw new IllegalStateException("serializer failure");
            }
            out.putInt(payload.length);
            out.put(payload);
        }
    }

    private static Method saveMethod() throws Exception {
        Method m = FakeCell.class.getDeclaredMethod("save", ByteBuffer.class);
        m.setAccessible(true);
        return m;
    }

    /** Mirrors vanilla {@code AnimalCell.load(String)}: one read into the slice buffer's array. */
    private static ByteBuffer readLikeVanilla(Path file) throws IOException {
        ByteBuffer input = ThreadSliceBuffer.get();
        input.clear();
        try (BufferedInputStream bis =
                new BufferedInputStream(new FileInputStream(file.toFile()))) {
            input.limit(bis.read(input.array()));
        }
        return input;
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> listing = Files.list(dir)) {
            return listing.toList();
        }
    }

    @Test
    void oversizedCellRoundTripsThroughSaveAndLoad() throws Exception {
        int base = ThreadSliceBuffer.baseCapacity();
        FakeCell cell = new FakeCell(2 * base + 1234, false);
        Path live = dir.resolve("apop_1_1.bin");

        int result =
                ApopCellFiles.save(
                        saveMethod(), cell, 9001, 1, live, false, ApopCellFiles.MAX_CELL_BYTES);

        assertEquals(ApopCellFiles.DONE, result);
        assertEquals(4L + cell.payload.length, Files.size(live));
        assertEquals(List.of(live), files());
        assertEquals(base, readLikeVanilla(live).limit(), "the plain buffer truncates the file");

        ApopCellFiles.beforeLoad(live.toString());
        try {
            ByteBuffer input = readLikeVanilla(live);
            assertEquals(Files.size(live), input.limit());
            assertEquals(cell.payload.length, input.getInt());
            byte[] read = new byte[input.remaining()];
            input.get(read);
            assertArrayEquals(cell.payload, read);
        } finally {
            ApopCellFiles.afterLoad();
        }
        assertEquals(base, ThreadSliceBuffer.get().capacity());
    }

    @Test
    void serializerFailureKeepsTheOldFile() throws Exception {
        Path live = dir.resolve("apop_2_2.bin");
        Files.write(live, OLD);

        int result =
                ApopCellFiles.save(
                        saveMethod(),
                        new FakeCell(16, true),
                        9002,
                        2,
                        live,
                        false,
                        ApopCellFiles.MAX_CELL_BYTES);

        assertEquals(ApopCellFiles.FAILED, result);
        assertArrayEquals(OLD, Files.readAllBytes(live));
        assertEquals(List.of(live), files());
    }

    @Test
    void cellPastTheCapKeepsTheOldFile() throws Exception {
        int base = ThreadSliceBuffer.baseCapacity();
        Path live = dir.resolve("apop_3_3.bin");
        Files.write(live, OLD);

        int result =
                ApopCellFiles.save(
                        saveMethod(),
                        new FakeCell(2 * base + 1, false),
                        9003,
                        3,
                        live,
                        false,
                        2 * base);

        assertEquals(ApopCellFiles.FAILED, result);
        assertArrayEquals(OLD, Files.readAllBytes(live));
        assertEquals(List.of(live), files());
    }

    @Test
    void failedSaveEmptiesTheHackAndKeepsTheCellsMembers() throws Exception {
        Path live = dir.resolve("apop_4_4.bin");
        Files.write(live, OLD);
        List<VirtualAnimal> hack = new ArrayList<>(List.of(group()));

        int result =
                ApopCellFiles.save(
                        saveMethod(),
                        new FakeCell(16, true),
                        9004,
                        4,
                        live,
                        false,
                        ApopCellFiles.MAX_CELL_BYTES,
                        null,
                        hack);

        assertEquals(ApopCellFiles.FAILED, result);
        assertTrue(hack.isEmpty(), "a retry must not write the hack entries twice");
        assertArrayEquals(OLD, Files.readAllBytes(live));
    }

    @Test
    void savedCellEmptiesTheHack() throws Exception {
        Path live = dir.resolve("apop_5_5.bin");
        List<VirtualAnimal> hack = new ArrayList<>(List.of(group()));

        int result =
                ApopCellFiles.save(
                        saveMethod(),
                        new FakeCell(16, false),
                        9005,
                        5,
                        live,
                        false,
                        ApopCellFiles.MAX_CELL_BYTES,
                        null,
                        hack);

        assertEquals(ApopCellFiles.DONE, result);
        assertTrue(hack.isEmpty());
    }

    private static VirtualAnimal group() {
        RandStandard.INSTANCE.init();
        return new VirtualAnimal();
    }
}
