package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import java.io.InputStream;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. {@code IsoRegions.update} asks {@code StormRebuildSpread.swapDue} whether to swap in
 * the region worker's root, so the building rebuild that follows a swap is prepared over several
 * frames first. See {@code StormRebuildSpread} for the mechanism.
 *
 * <p>{@code StormRebuildSpread} repeats the loop of {@code createBuildingsFromRegions} and the call
 * order of {@code clientProcessBuildings}, so this patch only weaves while both still make the
 * audited calls. Any mismatch leaves {@code IsoRegions} vanilla and the rebuild in one frame.
 *
 * <p>Re-validate on a game update: the region worker still waits while {@code
 * isRequestingBufferSwap} is set; {@code clientProcessBuildings} still removes for every changed
 * cell and its neighbours, clears {@code done}, {@code added}, {@code allWorldRegions} and the
 * lists of {@code buildingsByLevel} and {@code buildingToRegions}, then creates in the same cell
 * order; {@code createBuildingsFromRegions} still has the body {@code
 * StormRebuildSpread.createNext} repeats; {@code removeUserDefinedBuildingsFromCell} still only
 * clears and marks the scanned regions that have a building.
 */
public class RegionSwapSpreadPatch extends StormClassTransformer {

    static final String TARGET_INTERNAL = "zombie/iso/areas/isoregion/IsoRegions";
    static final String GRID = RegionBuildingListPatch.TARGET_INTERNAL;
    static final String REGION = "zombie/iso/areas/isoregion/regions/IsoWorldRegion";
    static final String HELPER =
            "io.pzstorm.storm.advice.client.regionbuildings.StormRebuildSpread";
    static final String ATOMIC = "java.util.concurrent.atomic.AtomicBoolean";

    public RegionSwapSpreadPatch() {
        super(TARGET_INTERNAL.replace('/', '.'));
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        try {
            requireAuditedRebuild(gridBytes());
            byte[] woven = super.transform(rawClass);
            requireShape(woven);
            return woven;
        } catch (Exception e) {
            LOGGER.error("RegionSwapSpreadPatch: {}; leaving IsoRegions vanilla", e.getMessage());
            return rawClass;
        }
    }

    private static byte[] gridBytes() throws Exception {
        String resource = GRID + ".class";
        ClassLoader loader = RegionSwapSpreadPatch.class.getClassLoader();
        InputStream is = loader == null ? null : loader.getResourceAsStream(resource);
        if (is == null) {
            is = ClassLoader.getSystemResourceAsStream(resource);
        }
        if (is == null) {
            throw new IllegalStateException("cannot read WorldRegionToMetaGrid to audit it");
        }
        try (InputStream in = is) {
            return in.readAllBytes();
        }
    }

    static void requireAuditedRebuild(byte[] grid) {
        String rebuild = RegionBuildingListPatch.REBUILD;
        String create = RegionBuildingListPatch.CREATE;
        WeaveCheck.require(grid, rebuild, null, GRID, "removeUserDefinedBuildingsFromCell", 2);
        WeaveCheck.require(grid, rebuild, null, GRID, create, 2);
        WeaveCheck.require(grid, rebuild, null, "java/util/HashSet", "clear", 2);
        WeaveCheck.require(grid, rebuild, null, "java/util/ArrayList", "clear", 5);
        WeaveCheck.require(grid, create, null, TARGET_INTERNAL, "getIsoWorldRegionsInCell", 1);
        WeaveCheck.require(grid, create, null, REGION, "isEnclosed", 1);
        WeaveCheck.require(grid, create, null, REGION, "getRoofedPercentage", 1);
        WeaveCheck.require(grid, create, null, REGION, "getBuildingDef", 1);
        WeaveCheck.require(grid, create, null, GRID, "regionToBuildingDef", 1);
        WeaveCheck.require(grid, create, null, "zombie/iso/BuildingDef", "getMinLevel", 1);
        WeaveCheck.require(grid, create, null, "java/util/HashSet", "contains", 2);
        WeaveCheck.require(grid, create, null, "java/util/HashSet", "add", 1);
        String remove = "removeUserDefinedBuildingsFromCell";
        WeaveCheck.require(grid, remove, null, TARGET_INTERNAL, "getIsoWorldRegionsInCell", 1);
        WeaveCheck.require(grid, remove, null, REGION, "getBuildingDef", 1);
        WeaveCheck.require(grid, remove, null, REGION, "setBuildingDef", 1);
        WeaveCheck.require(grid, remove, null, GRID, "markRegionChunksDirty", 1);
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, "update", null, HELPER.replace('.', '/'), "swapDue", 1);
        WeaveCheck.require(woven, "update", null, ATOMIC.replace('.', '/'), "get", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        MethodDescription swapDue =
                helper.getDeclaredMethods().filter(ElementMatchers.named("swapDue")).getOnly();
        return builder.visit(
                MemberSubstitution.relaxed()
                        .method(
                                ElementMatchers.<MethodDescription>named("get")
                                        .and(ElementMatchers.takesArguments(0))
                                        .and(
                                                ElementMatchers.isDeclaredBy(
                                                        ElementMatchers.named(ATOMIC))))
                        .replaceWith(swapDue)
                        .on(
                                ElementMatchers.named("update")
                                        .and(ElementMatchers.takesArguments(0))));
    }
}
