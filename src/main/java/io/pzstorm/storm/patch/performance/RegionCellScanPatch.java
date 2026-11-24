package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. Sends the duplicate check of {@code DataRoot.getIsoWorldRegionsInCell} to {@code
 * StormRegionScan}, which answers from a hash set instead of searching the result list.
 *
 * <p>The client's building rebuild spent about two thirds of its long frames in that search. A
 * weave whose call counts differ from the audited shape leaves the class vanilla.
 *
 * <p>Re-validate on a game update: {@code getIsoWorldRegionsInCell} still clearing its list first,
 * still making exactly one {@code ArrayList.contains} call, and still adding exactly the regions
 * that call reports as absent; {@code IsoWorldRegion} still not overriding {@code equals}.
 */
public class RegionCellScanPatch extends StormClassTransformer {

    static final String HELPER = "io.pzstorm.storm.advice.client.regionbuildings.StormRegionScan";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String METHOD = "getIsoWorldRegionsInCell";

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
        WeaveCheck.require(woven, METHOD, null, HELPER_INTERNAL, "contains", 1);
        WeaveCheck.require(woven, METHOD, null, "java/util/ArrayList", "contains", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        MethodDescription contains =
                helper.getDeclaredMethods().filter(ElementMatchers.named("contains")).getOnly();
        return builder.visit(
                MemberSubstitution.relaxed()
                        .method(
                                ElementMatchers.<MethodDescription>named("contains")
                                        .and(ElementMatchers.takesArguments(1))
                                        .and(
                                                ElementMatchers.isDeclaredBy(
                                                        ElementMatchers.named(
                                                                "java.util.ArrayList"))))
                        .replaceWith(contains)
                        .on(ElementMatchers.named(METHOD)));
    }
}
