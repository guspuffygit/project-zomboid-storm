package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-side. On every redraw of the world map or the minimap, {@code
 * WorldMapRenderer$Drawer.filterFeatures()} tests every feature of every cell in view against every
 * style layer. With the minimap open in a town that is a large part of an interface redraw. This
 * patch skips the filter while its inputs hold ({@link
 * io.pzstorm.storm.advice.worldmap.StormWorldMapFilterKeep}). The loops are inside the drawer, so
 * the cheaper tiers cannot reach them.
 *
 * <p>Fails soft: the class stays as it was handed in unless {@code filterFeatures()} carries its
 * check.
 *
 * <p>PZ-update re-validation: {@code filterFeatures()} still reading nothing but the rasterized
 * cells, {@code WorldMapVisited.isCellVisible}, the ready {@code WorldMapData} cells and their
 * feature lists, the style layers with {@code ignoreFeatures()}, {@code minZoom} and {@code
 * filter}, and still being the only writer of {@code renderCells}, {@code renderCellLookup} and
 * {@code renderLayersForStyleLayer}; {@code isCellVisible} still equal to {@code isKnown ||
 * isVisited} over the cell; {@code cell.priority} still assigned only there.
 */
public class WorldMapFeatureViewPatch extends StormClassTransformer {

    static final String TARGET_INTERNAL = "zombie/worldMap/WorldMapRenderer$Drawer";
    static final String KEEP_INTERNAL = "io/pzstorm/storm/advice/worldmap/StormWorldMapFilterKeep";
    static final String FILTER = "filterFeatures";
    static final String FILTER_DESCRIPTOR = "()V";

    private static final String ADVICE_PACKAGE = "io.pzstorm.storm.advice.worldmap.";

    public WorldMapFeatureViewPatch() {
        super("zombie.worldMap.WorldMapRenderer$Drawer");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "WorldMapFeatureViewPatch: {}; leaving WorldMapRenderer$Drawer without it",
                    e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, FILTER, FILTER_DESCRIPTOR, KEEP_INTERNAL, "keep", 1);
        WeaveCheck.require(woven, null, null, KEEP_INTERNAL, "keep", 1);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(
                                typePool.describe(ADVICE_PACKAGE + "WorldMapFilterKeepAdvice")
                                        .resolve(),
                                locator)
                        .on(ElementMatchers.named(FILTER).and(ElementMatchers.takesArguments(0))));
    }
}
