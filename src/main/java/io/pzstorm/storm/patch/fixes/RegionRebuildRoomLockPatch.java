package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.advice.metacellroomlock.MetaCellRoomLock;
import io.pzstorm.storm.advice.metacellroomlock.MetaCellRoomLockAdvice;
import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. Holds {@link MetaCellRoomLock#LOCK} for the whole of {@code
 * WorldRegionToMetaGrid.clientProcessBuildings}, so every write the building rebuild makes to the
 * meta cells and meta chunks finishes before a chunk-loading thread reads them through the lookups
 * {@link MetaGridRoomLockPatch} locks. Fail-soft like that patch.
 *
 * <p>Re-validate on a game update that {@code clientProcessBuildings} is still the runtime entry
 * for the client rebuild and still never waits on the World Streamer.
 */
public class RegionRebuildRoomLockPatch extends StormClassTransformer {

    static final String TARGET_INTERNAL =
            "zombie/iso/areas/isoregion/metagrid/WorldRegionToMetaGrid";
    static final String REBUILD = "clientProcessBuildings";
    static final String REBUILD_DESC = "(Ljava/util/ArrayList;)V";

    public RegionRebuildRoomLockPatch() {
        super(TARGET_INTERNAL.replace('/', '.'));
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        try {
            byte[] woven = super.transform(rawClass);
            MetaGridRoomLockPatch.requireLocked(woven, REBUILD, REBUILD_DESC);
            return woven;
        } catch (RuntimeException e) {
            LOGGER.error(
                    "RegionRebuildRoomLockPatch: {}; leaving WorldRegionToMetaGrid vanilla",
                    e.getMessage());
            return rawClass;
        }
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(MetaCellRoomLockAdvice.class).on(ElementMatchers.named(REBUILD)));
    }
}
