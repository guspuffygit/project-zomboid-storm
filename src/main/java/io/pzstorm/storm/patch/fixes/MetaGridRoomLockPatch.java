package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.advice.metacellroomlock.MetaCellRoomLock;
import io.pzstorm.storm.advice.metacellroomlock.MetaCellRoomLockAdvice;
import io.pzstorm.storm.advice.metacellroomlock.MetaCellRoomOffMainLockAdvice;
import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.patch.performance.WeaveCheck;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. Takes {@link MetaCellRoomLock#LOCK} in the {@code IsoMetaGrid} room lookups the
 * World Streamer runs while it loads a chunk. {@code getRoomByID} locks on every thread, because it
 * inserts into {@code isoRooms} and {@code isoBuildings}. {@code getRoomAt} and {@code
 * getEmptyOutsideAt} lock off the main thread only, because they only read the {@code IsoMetaChunk}
 * room arrays the main thread writes. {@link RegionRebuildRoomLockPatch} holds the same lock for
 * the building rebuild.
 *
 * <p>A bytecode patch is needed because the race is between two Java threads, which Lua and the
 * event bridge cannot serialize. Fail-soft: a weave without exactly one lock per method leaves the
 * class vanilla.
 *
 * <p>Re-validate on a game update that the World Streamer still resolves rooms only through these
 * three methods, and that only the main thread mutates {@code IsoMetaChunk} rooms at runtime.
 */
public class MetaGridRoomLockPatch extends StormClassTransformer {

    static final String TARGET_INTERNAL = "zombie/iso/IsoMetaGrid";
    static final String BY_ID = "getRoomByID";
    static final String BY_ID_DESC = "(J)Lzombie/iso/areas/IsoRoom;";
    static final String ROOM_AT = "getRoomAt";
    static final String EMPTY_OUTSIDE_AT = "getEmptyOutsideAt";
    static final String AT_DESC = "(III)Lzombie/iso/RoomDef;";
    private static final String LOCK = "java/util/concurrent/locks/ReentrantLock";

    public MetaGridRoomLockPatch() {
        super(TARGET_INTERNAL.replace('/', '.'));
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        try {
            byte[] woven = super.transform(rawClass);
            requireLocked(woven, BY_ID, BY_ID_DESC);
            requireLocked(woven, ROOM_AT, AT_DESC);
            requireLocked(woven, EMPTY_OUTSIDE_AT, AT_DESC);
            return woven;
        } catch (RuntimeException e) {
            LOGGER.error("MetaGridRoomLockPatch: {}; leaving IsoMetaGrid vanilla", e.getMessage());
            return rawClass;
        }
    }

    static void requireLocked(byte[] woven, String method, String descriptor) {
        WeaveCheck.require(woven, method, descriptor, LOCK, "lock", 1);
        if (WeaveCheck.count(woven, method, descriptor, LOCK, "unlock") < 1) {
            throw new IllegalStateException(method + " takes the lock but never releases it");
        }
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                        Advice.to(MetaCellRoomLockAdvice.class)
                                .on(
                                        ElementMatchers.named(BY_ID)
                                                .and(ElementMatchers.takesArguments(long.class))))
                .visit(
                        Advice.to(MetaCellRoomOffMainLockAdvice.class)
                                .on(
                                        ElementMatchers.namedOneOf(ROOM_AT, EMPTY_OUTSIDE_AT)
                                                .and(
                                                        ElementMatchers.takesArguments(
                                                                int.class, int.class, int.class))));
    }
}
