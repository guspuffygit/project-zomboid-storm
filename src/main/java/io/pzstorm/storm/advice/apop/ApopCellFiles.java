package io.pzstorm.storm.advice.apop;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.metrics.AnimalSpawnMetrics;
import io.pzstorm.storm.patch.fixes.AnimalFixOptions;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.BufferOverflowException;
import java.nio.ByteBuffer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import zombie.ZomboidFileSystem;
import zombie.characters.animals.VirtualAnimal;
import zombie.core.Core;

/**
 * Storm's {@code apop_X_Y.bin} write and load-failure handling for {@code AnimalCell}.
 *
 * <p>Saves serialize into {@link ThreadSliceBuffer} first, then write a temp file and rename it
 * over the live file. A throw anywhere leaves the live file untouched. A cell too big for the 10 MB
 * slice buffer serializes again into heap buffers that double up to {@link #MAX_CELL_BYTES}, and
 * its load reads through a buffer sized to the file.
 *
 * <p>When a load of an existing file fails, the cell holds no animals for the rest of the session.
 * Whatever a failed load parsed before it threw is unreliable, so it is released rather than kept.
 * The live file is copied aside as {@code .bad-<timestamp>}, the load reports success so vanilla
 * skips its wild spawn, and the cell is quarantined. A quarantined cell never writes its live file.
 * Animals that enter it during the session go to {@code apop_X_Y.bin.quarantine}, and the next boot
 * retries the live file. A zero-byte file holds nothing to protect, so its cell skips the wild
 * spawn and the copy, and saves normally.
 */
public final class ApopCellFiles {

    public static final int VANILLA = 0;
    public static final int DONE = 1;
    public static final int FAILED = 2;

    /** Size of a serialized cell with no animals and no tracks: version int + 1024 empty chunks. */
    private static final int EMPTY_CELL_BYTES = 4 + 1024 * 4;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** Largest serialized cell Storm saves or loads. */
    static final int MAX_CELL_BYTES = 256 << 20;

    private static final Set<Long> QUARANTINED = ConcurrentHashMap.newKeySet();

    /** Cells whose current failure streak already logged a stack trace. */
    private static final Set<Long> FAILED_CELLS = ConcurrentHashMap.newKeySet();

    private static final Set<Long> OVERSIZED_LOGGED = ConcurrentHashMap.newKeySet();

    /**
     * Vanilla serialized saves under {@code SliceBufferLock}; the main and hook threads still race.
     */
    private static final Object SAVE_LOCK = new Object();

    private static volatile Method saveMethod;
    private static volatile Method chunkRelease;
    private static volatile boolean reflectionFailed;

    private ApopCellFiles() {}

    /**
     * Drops all custody state under the save lock, when {@code Storm.AnimalCellCustody} goes off.
     */
    public static void forgetCustody() {
        synchronized (SAVE_LOCK) {
            ApopAnimalTracker.reset();
        }
    }

    /**
     * Replaces {@code AnimalCell.save()}. Empties {@code hack}, the cell's {@code
     * saveRealAnimalHack}, on every path except {@link #VANILLA}, so a failed save does not leave
     * stale entries for the next {@code saveRealAnimals} to add to.
     *
     * @return {@link #VANILLA} to let the vanilla body run, {@link #DONE}, or {@link #FAILED} when
     *     nothing was written and the cell must be saved again later
     */
    public static int save(
            Object cell, boolean loaded, int x, int y, Object[] chunks, List<VirtualAnimal> hack) {
        Method serialize = saveMethod(cell.getClass());
        if (serialize == null) {
            return VANILLA;
        }
        if (!loaded || Core.getInstance().isNoSave()) {
            hack.clear();
            return DONE;
        }
        return save(
                serialize,
                cell,
                x,
                y,
                Path.of(liveFileName(x, y)),
                QUARANTINED.contains(key(x, y)),
                MAX_CELL_BYTES,
                chunks,
                hack);
    }

    /**
     * Saves with {@link ApopAnimalTracker} custody: departed animals that still exist go into
     * {@code hack} first, and the cell's members are updated only after a durable live write.
     */
    static int save(
            Method serialize,
            Object cell,
            int x,
            int y,
            Path live,
            boolean quarantined,
            int maxBytes,
            Object[] chunks,
            List<VirtualAnimal> hack) {
        synchronized (SAVE_LOCK) {
            try {
                ApopAnimalTracker.Plan plan =
                        quarantined || !AnimalFixOptions.cellCustody()
                                ? null
                                : ApopAnimalTracker.hold(cell, x, y, chunks, hack);
                int result = save(serialize, cell, x, y, live, quarantined, maxBytes);
                if (result == DONE && plan != null) {
                    ApopAnimalTracker.committed(plan);
                }
                return result;
            } finally {
                hack.clear();
            }
        }
    }

    static int save(
            Method serialize,
            Object cell,
            int x,
            int y,
            Path live,
            boolean quarantined,
            int maxBytes) {
        synchronized (SAVE_LOCK) {
            ByteBuffer buffer = serialize(serialize, cell, x, y, live, maxBytes);
            if (buffer == null) {
                return FAILED;
            }
            Path target = live;
            if (quarantined) {
                if (buffer.position() <= EMPTY_CELL_BYTES) {
                    return DONE;
                }
                target = live.resolveSibling(live.getFileName() + ".quarantine");
            }
            try {
                writeAtomically(target, buffer);
            } catch (Throwable t) {
                saveFailed(x, y, target, "write", "the temp file write or rename failed", t);
                return FAILED;
            }
            FAILED_CELLS.remove(key(x, y));
            return DONE;
        }
    }

    /**
     * Serializes into the per-thread slice buffer, and on overflow again into heap buffers that
     * double up to {@code maxBytes}.
     *
     * @return the filled buffer, or {@code null} after logging and counting the failure
     */
    private static ByteBuffer serialize(
            Method serialize, Object cell, int x, int y, Path live, int maxBytes) {
        ByteBuffer buffer = ThreadSliceBuffer.get();
        while (true) {
            buffer.clear();
            Throwable cause;
            try {
                serialize.invoke(cell, buffer);
                if (buffer.capacity() > ThreadSliceBuffer.baseCapacity()
                        && OVERSIZED_LOGGED.add(key(x, y))) {
                    LOGGER.warn(
                            "Animal cell {},{} serializes to {} bytes, over the {}-byte slice"
                                    + " buffer; saving it through a heap buffer (cap {} bytes)",
                            x,
                            y,
                            buffer.position(),
                            ThreadSliceBuffer.baseCapacity(),
                            maxBytes);
                }
                return buffer;
            } catch (Throwable t) {
                cause = unwrap(t);
            }
            if (!(cause instanceof BufferOverflowException)) {
                saveFailed(x, y, live, "serialize", "the serializer threw", cause);
                return null;
            }
            if (buffer.capacity() >= maxBytes) {
                saveFailed(
                        x,
                        y,
                        live,
                        "too_large",
                        "it serializes past the " + maxBytes + "-byte cap",
                        cause);
                return null;
            }
            int next = (int) Math.min(maxBytes, 2L * buffer.capacity());
            try {
                buffer = ByteBuffer.allocate(next);
            } catch (OutOfMemoryError e) {
                saveFailed(x, y, live, "too_large", "no heap for a " + next + "-byte buffer", e);
                return null;
            }
        }
    }

    private static void saveFailed(
            int x, int y, Path file, String reason, String detail, Throwable cause) {
        AnimalSpawnMetrics.recordCellSaveFailed(reason);
        if (FAILED_CELLS.add(key(x, y))) {
            LOGGER.error(
                    "Animal cell {},{} failed to save because {}; {} left unchanged",
                    x,
                    y,
                    detail,
                    file,
                    cause);
        } else {
            LOGGER.error(
                    "Animal cell {},{} failed to save again because {} ({}); {} left unchanged",
                    x,
                    y,
                    detail,
                    cause,
                    file);
        }
    }

    /** Runs on entry to {@code AnimalCell.load(String)}. */
    public static void beforeLoad(String fileName) {
        try {
            long length = new File(fileName).length();
            if (length > ThreadSliceBuffer.baseCapacity() && length <= MAX_CELL_BYTES) {
                ThreadSliceBuffer.reserve((int) length);
            }
        } catch (Throwable t) {
            LOGGER.error("Failed to size the read buffer for {}", fileName, t);
        }
    }

    /** Runs on every exit from {@code AnimalCell.load(String)}. */
    public static void afterLoad() {
        ThreadSliceBuffer.release();
    }

    /**
     * Runs after {@code AnimalCell.load(String)} returned {@code false}.
     *
     * @return {@code true} when the file existed, so the cell was emptied and the load must report
     *     success to keep vanilla from spawning wild animals over it
     */
    public static boolean onLoadFailed(String fileName, int x, int y, Object[] chunks) {
        try {
            File file = new File(fileName);
            if (!file.isFile()) {
                return false;
            }
            long length = file.length();
            int dropped = emptyChunks(chunks);
            AnimalSpawnMetrics.recordCellLoadFailed(length == 0);
            if (length > 0) {
                QUARANTINED.add(key(x, y));
                String copy = copyAside(file.toPath());
                LOGGER.error(
                        "Animal cell {},{}: {} ({} bytes) exists but failed to load. Kept it and"
                                + " copied it to {}. The cell holds no animals this session"
                                + " ({} partially read chunk(s) dropped), skips wild spawning, and"
                                + " saves only to {}.quarantine; the next boot retries the file.",
                        x,
                        y,
                        fileName,
                        length,
                        copy,
                        dropped,
                        fileName);
            } else {
                LOGGER.error(
                        "Animal cell {},{}: {} is empty, left by an interrupted save. The cell"
                                + " starts empty without wild spawning and saves normally.",
                        x,
                        y,
                        fileName);
            }
            return true;
        } catch (Throwable t) {
            LOGGER.error("Animal cell {},{}: load-failure handling threw", x, y, t);
            return false;
        }
    }

    private static void writeAtomically(Path target, ByteBuffer buffer) throws IOException {
        Path tmp =
                target.resolveSibling(
                        target.getFileName() + ".tmp" + Thread.currentThread().threadId());
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                out.write(buffer.array(), 0, buffer.position());
            }
            try {
                Files.move(
                        tmp,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (Throwable ignored) {
                // the temp file is harmless and is overwritten by the next save
            }
            throw e;
        }
    }

    private static String copyAside(Path live) {
        try {
            String prefix = live.getFileName() + ".bad-";
            try (DirectoryStream<Path> siblings =
                    Files.newDirectoryStream(live.getParent(), prefix + "*")) {
                for (Path sibling : siblings) {
                    if (Files.mismatch(sibling, live) == -1L) {
                        return sibling + " (identical copy already present)";
                    }
                }
            }
            Path copy = live.resolveSibling(prefix + LocalDateTime.now().format(STAMP));
            Files.copy(live, copy, StandardCopyOption.REPLACE_EXISTING);
            return copy.toString();
        } catch (Throwable t) {
            LOGGER.error("Failed to copy {} aside", live, t);
            return "<copy failed>";
        }
    }

    private static int emptyChunks(Object[] chunks) {
        if (chunks == null) {
            return 0;
        }
        int dropped = 0;
        for (int i = 0; i < chunks.length; i++) {
            Object chunk = chunks[i];
            if (chunk == null) {
                continue;
            }
            dropped++;
            Method release = chunkReleaseMethod(chunk.getClass());
            if (release != null) {
                try {
                    release.invoke(chunk);
                } catch (Throwable t) {
                    LOGGER.error("Failed to release a partially loaded animal chunk", unwrap(t));
                }
            }
            chunks[i] = null;
        }
        return dropped;
    }

    private static String liveFileName(int x, int y) {
        return ZomboidFileSystem.instance.getFileNameInCurrentSave(
                "apop", "apop_" + x + "_" + y + ".bin");
    }

    static long key(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private static Method saveMethod(Class<?> cellClass) {
        Method m = saveMethod;
        if (m == null && !reflectionFailed) {
            try {
                m = cellClass.getDeclaredMethod("save", ByteBuffer.class);
                m.setAccessible(true);
                saveMethod = m;
            } catch (Throwable t) {
                reflectionFailed = true;
                LOGGER.error(
                        "AnimalCell.save(ByteBuffer) not found; apop saves fall back to vanilla",
                        t);
            }
        }
        return m;
    }

    private static Method chunkReleaseMethod(Class<?> chunkClass) {
        Method m = chunkRelease;
        if (m == null) {
            try {
                m = chunkClass.getDeclaredMethod("release");
                m.setAccessible(true);
                chunkRelease = m;
            } catch (Throwable t) {
                LOGGER.error("AnimalChunk.release() not found", t);
            }
        }
        return m;
    }

    private static Throwable unwrap(Throwable t) {
        return t instanceof InvocationTargetException ite && ite.getCause() != null
                ? ite.getCause()
                : t;
    }
}
