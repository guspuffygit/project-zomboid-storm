package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Draws opaque trees into chunk textures in place of one draw per tree per frame.
 *
 * <p>{@code FBORenderCell.isTreeRenderedEveryFrame} returns true for every tree, so each tree on
 * screen goes through the per-frame translucent pass. Exit advice returns false while {@link
 * io.pzstorm.storm.advice.treebake.TreeBake#baking} is set, and vanilla's own baked-tree path takes
 * over: the chunk redraw draws the tree, and {@code checkTreeTranslucency} redraws the chunk when a
 * tree starts or stops being see-through. Entry advice on {@code checkChunksWithTrees} picks the
 * mode once a frame.
 *
 * <p>Why a client bytecode patch: the decision is one Java method with no Lua or event seam.
 *
 * <p>Fails soft. A changed class shape logs and leaves the class vanilla, and a throwable in the
 * helper latches baking off.
 *
 * <p>Re-validate on each game update: {@code isTreeRenderedEveryFrame(IsoObject)} still the only
 * switch between the two tree paths; {@code checkChunksWithTrees(int)} still called once a frame
 * before the chunks draw; {@code renderOneLevel} still drawing {@code FBORenderTrees.current} into
 * the chunk texture; {@code DIRTY_TREES} still 4096.
 */
public class TreeBakePatch extends StormClassTransformer {

    static final String TARGET = "zombie.iso.fboRenderChunk.FBORenderCell";
    private static final String PKG = "io.pzstorm.storm.advice.treebake.";

    public TreeBakePatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            MethodList<MethodDescription.InDefinedShape> methods =
                    typePool.describe(TARGET).resolve().getDeclaredMethods();
            boolean hasSwitch =
                    methods.filter(
                                            ElementMatchers.named("isTreeRenderedEveryFrame")
                                                    .and(ElementMatchers.takesArguments(1))
                                                    .and(ElementMatchers.returns(boolean.class)))
                                    .size()
                            == 1;
            boolean hasFrameHook =
                    methods.filter(
                                            ElementMatchers.named("checkChunksWithTrees")
                                                    .and(ElementMatchers.takesArguments(int.class)))
                                    .size()
                            == 1;
            boolean hasChangeCheck =
                    !methods.filter(ElementMatchers.named("checkTreeTranslucency")).isEmpty();
            if (!hasSwitch || !hasFrameHook || !hasChangeCheck) {
                LOGGER.error(
                        "TreeBakePatch is off: FBORenderCell changed shape. Trees draw every"
                                + " frame as vanilla.");
                return builder;
            }
            return builder.visit(
                            Advice.to(
                                            typePool.describe(PKG + "TreeEveryFrameAdvice")
                                                    .resolve(),
                                            locator)
                                    .on(
                                            ElementMatchers.named("isTreeRenderedEveryFrame")
                                                    .and(ElementMatchers.takesArguments(1))))
                    .visit(
                            Advice.to(
                                            typePool.describe(PKG + "TreeBakeFrameAdvice")
                                                    .resolve(),
                                            locator)
                                    .on(
                                            ElementMatchers.named("checkChunksWithTrees")
                                                    .and(
                                                            ElementMatchers.takesArguments(
                                                                    int.class))));
        } catch (Throwable t) {
            LOGGER.error("TreeBakePatch is off; trees draw every frame as vanilla", t);
            return builder;
        }
    }
}
