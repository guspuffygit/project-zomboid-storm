package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-side. {@code WorldMapRenderer$Drawer.fillPolygon} opens and closes its own {@code
 * VBORenderer} run for every polygon feature of every visible cell, on the world map and the
 * minimap. Each run pays a shader bind, a matrix and a depth uniform upload and one draw call. A
 * 204 px minimap over a residential area submitted 993 runs for 2,264 triangles a frame, about 12%
 * of the render thread. This patch brackets {@code Drawer.renderVisibleCells} and redirects the
 * {@code startRun} / {@code endRun} calls of both {@code fillPolygon} overloads to {@link
 * io.pzstorm.storm.advice.worldmap.StormWorldMapPolygonBatch}, so the untextured fills of one style
 * layer share one run. Vertices, colours and draw order are unchanged.
 *
 * <p>Fails soft: the class stays vanilla unless both overloads hold exactly the audited run calls,
 * all redirected, and {@code renderVisibleCells} carries its bracket.
 *
 * <p>PZ-update re-validation: the untextured {@code fillPolygon} still making one {@code startRun}
 * and two {@code endRun} calls with {@code formatPositionColor} and no other run state than {@code
 * setMode(4)}; the textured overload still making one of each; {@code
 * WorldMapPolygonStyleLayer.render} still being the only caller of both and drawing nothing else;
 * {@code WorldMapStyleLayer.renderCell} still a no-op for polygon layers; {@code
 * Drawer.renderVisibleCells} still the only path that renders polygon features.
 */
public class WorldMapPolygonBatchPatch extends StormClassTransformer {

    static final String HELPER = "io.pzstorm.storm.advice.worldmap.StormWorldMapPolygonBatch";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String VBO_RENDERER = "zombie.core.opengl.VBORenderer";
    static final String VBO_RENDERER_INTERNAL = VBO_RENDERER.replace('.', '/');
    static final String FILL = "fillPolygon";
    static final String VISIBLE_CELLS = "renderVisibleCells";
    static final String VISIBLE_CELLS_DESCRIPTOR = "(Lzombie/worldMap/styles/WorldMapStyleLayer;)V";

    private static final String FILL_PREFIX =
            "(Lzombie/worldMap/styles/WorldMapStyleLayer$RenderArgs;"
                    + "Lzombie/worldMap/WorldMapFeature;"
                    + "Lzombie/worldMap/styles/WorldMapStyleLayer$RGBAf;";
    static final String FILL_DESCRIPTOR = FILL_PREFIX + ")V";
    static final String FILL_TEXTURED_DESCRIPTOR =
            FILL_PREFIX
                    + "Lzombie/core/textures/Texture;F"
                    + "Lzombie/worldMap/styles/WorldMapStyleLayer$TextureScaling;)V";

    public WorldMapPolygonBatchPatch() {
        super("zombie.worldMap.WorldMapRenderer$Drawer");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "WorldMapPolygonBatchPatch: {}; leaving WorldMapRenderer$Drawer unpatched",
                    e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        String vbo = VBO_RENDERER_INTERNAL;
        WeaveCheck.require(woven, FILL, FILL_DESCRIPTOR, HELPER_INTERNAL, "startRun", 1);
        WeaveCheck.require(woven, FILL, FILL_DESCRIPTOR, HELPER_INTERNAL, "endRun", 2);
        WeaveCheck.require(woven, FILL, FILL_TEXTURED_DESCRIPTOR, HELPER_INTERNAL, "startRun", 1);
        WeaveCheck.require(woven, FILL, FILL_TEXTURED_DESCRIPTOR, HELPER_INTERNAL, "endRun", 1);
        WeaveCheck.require(woven, FILL, null, vbo, "startRun", 0);
        WeaveCheck.require(woven, FILL, null, vbo, "endRun", 0);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "startRun", 2);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "endRun", 3);
        WeaveCheck.require(
                woven, VISIBLE_CELLS, VISIBLE_CELLS_DESCRIPTOR, HELPER_INTERNAL, "begin", 1);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "begin", 1);
        if (WeaveCheck.count(woven, VISIBLE_CELLS, VISIBLE_CELLS_DESCRIPTOR, HELPER_INTERNAL, "end")
                < 1) {
            throw new IllegalStateException("renderVisibleCells does not close the polygon batch");
        }
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        ElementMatcher.Junction<MethodDescription> onVbo =
                ElementMatchers.isPublic()
                        .and(ElementMatchers.isDeclaredBy(ElementMatchers.named(VBO_RENDERER)));
        return builder.visit(
                        MemberSubstitution.relaxed()
                                .method(
                                        ElementMatchers.named("startRun")
                                                .and(ElementMatchers.takesArguments(1))
                                                .and(onVbo))
                                .replaceWith(helperMethod(helper, "startRun", 2))
                                .on(ElementMatchers.named(FILL)))
                .visit(
                        MemberSubstitution.relaxed()
                                .method(
                                        ElementMatchers.named("endRun")
                                                .and(ElementMatchers.takesArguments(0))
                                                .and(onVbo))
                                .replaceWith(helperMethod(helper, "endRun", 1))
                                .on(ElementMatchers.named(FILL)))
                .visit(
                        Advice.to(
                                        typePool.describe(
                                                        "io.pzstorm.storm.advice.worldmap."
                                                                + "WorldMapPolygonLayerAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named(VISIBLE_CELLS)
                                                .and(ElementMatchers.takesArguments(1))));
    }

    private static MethodDescription helperMethod(TypeDescription helper, String name, int args) {
        return helper.getDeclaredMethods()
                .filter(ElementMatchers.named(name).and(ElementMatchers.takesArguments(args)))
                .getOnly();
    }
}
