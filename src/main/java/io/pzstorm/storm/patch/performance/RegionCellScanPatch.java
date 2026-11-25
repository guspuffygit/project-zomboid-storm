package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. During a client building rebuild, {@code DataRoot.getIsoWorldRegionsInCell} returns
 * the scan {@code StormRegionScan} remembered for a cell instead of walking the cell again.
 *
 * <p>A rebuild scans each changed cell and its eight neighbours twice, so on a join most scans
 * repeat a cell already scanned. A weave whose call counts differ from the audited shape leaves the
 * class vanilla.
 *
 * <p>Re-validate on a game update: {@code getIsoWorldRegionsInCell} still taking (cellX, cellY,
 * list) and returning that list filled only from the cell's data; {@code
 * WorldRegionToMetaGrid.clientProcessBuildings} still never changing which regions a cell holds.
 */
public class RegionCellScanPatch extends StormClassTransformer {

    static final String HELPER = "io.pzstorm.storm.advice.client.regionbuildings.StormRegionScan";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String METHOD = "getIsoWorldRegionsInCell";
    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.regionbuildings.RegionCellScanAdvice";

    public RegionCellScanPatch() {
        super("zombie.iso.areas.isoregion.data.DataRoot");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("RegionCellScanPatch: {}; leaving DataRoot vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, METHOD, null, HELPER_INTERNAL, "serve", 1);
        WeaveCheck.require(woven, METHOD, null, HELPER_INTERNAL, "store", 1);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(ElementMatchers.named(METHOD)));
    }
}
