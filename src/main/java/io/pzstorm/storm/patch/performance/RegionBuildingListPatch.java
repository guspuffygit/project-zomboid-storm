package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. Makes {@code WorldRegionToMetaGrid.allWorldRegions} an {@code IndexedRegionList}, so
 * discarding a building looks each of its regions up by hash instead of searching the list.
 *
 * <p>Fail-soft: a weave that does not add one extra write per field leaves the class vanilla.
 * Re-validate on a game update that {@code allWorldRegions} is still an {@code ArrayList} the
 * rebuild only adds to, removes from by element, searches, clears and walks to mark chunks dirty,
 * and that {@code freeSquares} still holds square indexes 0 to 63 of one chunk level.
 */
public class RegionBuildingListPatch extends StormClassTransformer {

    static final String TARGET_INTERNAL =
            "zombie/iso/areas/isoregion/metagrid/WorldRegionToMetaGrid";
    static final String FIELD = "allWorldRegions";
    static final String SQUARES = "freeSquares";
    static final String REBUILD = "clientProcessBuildings";
    static final String CREATE = "createBuildingsFromRegions";
    static final String SPREAD_INTERNAL =
            "io/pzstorm/storm/advice/client/regionbuildings/StormRebuildSpread";
    private static final String CREATE_ADVICE =
            "io.pzstorm.storm.advice.client.regionbuildings.RegionCreateSkipAdvice";
    private static final String SCOPE_ADVICE =
            "io.pzstorm.storm.advice.client.regionbuildings.RegionRebuildScopeAdvice";
    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.regionbuildings.RegionListAdvice";

    public RegionBuildingListPatch() {
        super(TARGET_INTERNAL.replace('/', '.'));
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        try {
            byte[] woven = super.transform(rawClass);
            WeaveCheck.requireFieldWrites(woven, "<init>", null, TARGET_INTERNAL, FIELD, 2);
            WeaveCheck.requireFieldWrites(woven, "<init>", null, TARGET_INTERNAL, SQUARES, 2);
            WeaveCheck.require(woven, REBUILD, null, SPREAD_INTERNAL, "enterRebuild", 1);
            WeaveCheck.require(woven, REBUILD, null, SPREAD_INTERNAL, "exitRebuild", 1);
            WeaveCheck.require(woven, CREATE, null, SPREAD_INTERNAL, "skipCreate", 1);
            return woven;
        } catch (RuntimeException e) {
            LOGGER.error(
                    "RegionBuildingListPatch: {}; leaving WorldRegionToMetaGrid vanilla",
                    e.getMessage());
            return rawClass;
        }
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                        Advice.to(typePool.describe(ADVICE).resolve(), locator)
                                .on(ElementMatchers.isConstructor()))
                .visit(
                        Advice.to(typePool.describe(SCOPE_ADVICE).resolve(), locator)
                                .on(ElementMatchers.named(REBUILD)))
                .visit(
                        Advice.to(typePool.describe(CREATE_ADVICE).resolve(), locator)
                                .on(ElementMatchers.named(CREATE)));
    }
}
