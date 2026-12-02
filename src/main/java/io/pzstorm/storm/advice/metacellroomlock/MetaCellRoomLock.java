package io.pzstorm.storm.advice.metacellroomlock;

import java.util.concurrent.locks.ReentrantLock;

/**
 * Serializes the client building rebuild against room lookups from chunk-loading threads.
 *
 * <p>{@code WorldRegionToMetaGrid.clientProcessBuildings} runs on the main thread and rewrites the
 * room maps of each changed {@code IsoMetaCell} ({@code rooms}, {@code isoRooms}, {@code
 * isoBuildings}) and the room arrays of its {@code IsoMetaChunk}s. The World Streamer thread reads
 * the same structures while it loads a chunk, and {@code IsoMetaGrid.getRoomByID} also inserts into
 * {@code isoRooms} and {@code isoBuildings}. None of them are synchronized, so a chunk load during
 * a rebuild corrupts the maps, for example an {@code ArrayIndexOutOfBoundsException} in {@code
 * HashMap.valuesToArray} under {@code recalculateBuildingAndRoomIDs}.
 *
 * <p>The streamer holds no other lock at these call sites, and nothing inside the rebuild waits on
 * the streamer, so this lock cannot take part in a cycle.
 */
public final class MetaCellRoomLock {

    // Inlined getstatic runs from zombie.* classes, so this must be public.
    public static final ReentrantLock LOCK = new ReentrantLock();

    private MetaCellRoomLock() {}
}
