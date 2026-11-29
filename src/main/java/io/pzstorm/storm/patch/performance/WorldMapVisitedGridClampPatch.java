package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-side. {@code WorldMapVisited.renderGrid} draws the unvisited-area grid of the world map
 * and the minimap. Its first pass covers the strips of the view outside the visited-data bounds
 * with eight calls to {@code renderGridLinesVertical} / {@code renderGridLinesHorizontal}. Four of
 * them loop over the whole world along the strip without checking that the strip exists, so a view
 * inside the bounds still submits one off-screen line per grid step: about 16,000 lines a frame on
 * a 501-cell world, a quarter of the render thread for a 204 px minimap. This patch brackets {@code
 * renderGrid} with the visible cell range and puts enter advice on the two line methods that skips
 * an empty strip and clamps the loop of a real one to the visible cells. See {@link
 * io.pzstorm.storm.advice.worldmap.StormWorldMapGridClamp}.
 *
 * <p>The pass inside the bounds loops over the whole world too, because {@code renderGrid} is
 * handed the world's bounds and not the view's. The enter advice gives the grid to {@link
 * io.pzstorm.storm.advice.worldmap.StormWorldMapGridView}, which draws the same lines for the steps
 * the widget can show and skips the game's body. The cheaper tiers cannot reach those loops.
 *
 * <p>Fails soft: the class stays vanilla unless all three methods carry their advice and {@code
 * renderGrid} still makes the audited eight calls.
 *
 * <p>PZ-update re-validation: both line methods keeping the argument order {@code (renderX,
 * renderY, minX, minY, maxX, maxY, worldScale, mult, r, g, b, a)} in grid units of 32 squares, with
 * vertical stepping {@code minX..maxX} and horizontal stepping {@code minY..maxY}; {@code
 * renderGrid} still receiving the visible range in cells as arguments 2 to 5 and being the only
 * caller of both line methods. {@code StormWorldMapGridView.draw} is a copy of the body of {@code
 * renderGrid}, so any change to that body (zoom steps, line endpoints, texture coordinates, the
 * {@code UVOffset} uniform, the fields {@code gridColor}, {@code textureId}, {@code textureW},
 * {@code textureH}, {@code gridShaderProgram}) has to be carried over.
 */
public class WorldMapVisitedGridClampPatch extends StormClassTransformer {

    static final String TARGET_INTERNAL = "zombie/worldMap/WorldMapVisited";
    static final String HELPER_INTERNAL = "io/pzstorm/storm/advice/worldmap/StormWorldMapGridClamp";
    static final String VIEW_INTERNAL = "io/pzstorm/storm/advice/worldmap/StormWorldMapGridView";
    static final String RENDER_GRID_DESCRIPTOR = "(FFIIIIFF)V";
    static final String LINES_DESCRIPTOR = "(FFIIIIFIFFFF)V";
    static final String VERTICAL = "renderGridLinesVertical";
    static final String HORIZONTAL = "renderGridLinesHorizontal";

    private static final String ADVICE_PACKAGE = "io.pzstorm.storm.advice.worldmap.";

    public WorldMapVisitedGridClampPatch() {
        super("zombie.worldMap.WorldMapVisited");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "WorldMapVisitedGridClampPatch: {}; leaving WorldMapVisited vanilla",
                    e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        String grid = "renderGrid";
        WeaveCheck.require(woven, grid, RENDER_GRID_DESCRIPTOR, TARGET_INTERNAL, VERTICAL, 4);
        WeaveCheck.require(woven, grid, RENDER_GRID_DESCRIPTOR, TARGET_INTERNAL, HORIZONTAL, 4);
        WeaveCheck.require(woven, null, null, TARGET_INTERNAL, VERTICAL, 4);
        WeaveCheck.require(woven, null, null, TARGET_INTERNAL, HORIZONTAL, 4);
        WeaveCheck.require(woven, grid, RENDER_GRID_DESCRIPTOR, HELPER_INTERNAL, "begin", 1);
        WeaveCheck.require(woven, grid, RENDER_GRID_DESCRIPTOR, VIEW_INTERNAL, "draw", 1);
        if (WeaveCheck.count(woven, grid, RENDER_GRID_DESCRIPTOR, HELPER_INTERNAL, "end") < 1) {
            throw new IllegalStateException("renderGrid does not close the grid view");
        }
        WeaveCheck.require(woven, VERTICAL, LINES_DESCRIPTOR, HELPER_INTERNAL, "startX", 1);
        WeaveCheck.require(woven, VERTICAL, LINES_DESCRIPTOR, HELPER_INTERNAL, "endX", 1);
        WeaveCheck.require(woven, HORIZONTAL, LINES_DESCRIPTOR, HELPER_INTERNAL, "startY", 1);
        WeaveCheck.require(woven, HORIZONTAL, LINES_DESCRIPTOR, HELPER_INTERNAL, "endY", 1);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                        Advice.to(
                                        typePool.describe(ADVICE_PACKAGE + "WorldMapGridViewAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named("renderGrid")
                                                .and(ElementMatchers.takesArguments(8))))
                .visit(
                        Advice.to(
                                        typePool.describe(
                                                        ADVICE_PACKAGE
                                                                + "WorldMapGridLinesVerticalAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named(VERTICAL)
                                                .and(ElementMatchers.takesArguments(12))))
                .visit(
                        Advice.to(
                                        typePool.describe(
                                                        ADVICE_PACKAGE
                                                                + "WorldMapGridLinesHorizontalAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named(HORIZONTAL)
                                                .and(ElementMatchers.takesArguments(12))));
    }
}
