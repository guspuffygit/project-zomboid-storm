package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatcher;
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
 * <p>A level-0 chunk texture cuts off jumbo trees that reach past it. Inside {@code renderOneLevel}
 * the call to {@code FBORenderChunkManager.endRenderChunkLevel} goes to {@link
 * io.pzstorm.storm.advice.treebake.TreeBakeNeighbours}, which draws the overflowing trees of
 * neighbouring chunks into the texture before it closes.
 *
 * <p>Why a client bytecode patch: the decision is one Java method with no Lua or event seam.
 *
 * <p>Fails soft. A changed class shape logs and leaves the class vanilla, and a throwable in the
 * helper latches baking off.
 *
 * <p>Re-validate on each game update: {@code isTreeRenderedEveryFrame(IsoObject)} still the only
 * switch between the two tree paths; {@code checkChunksWithTrees(int)} still called once a frame
 * before the chunks draw; {@code renderOneLevel} still drawing {@code FBORenderTrees.current} into
 * the chunk texture; {@code endRenderChunkLevel(IsoChunk, int, float, boolean)} still called at the
 * end of each level with the texture still bound and {@code clearDirty} true only after a redraw;
 * the level-0 texture still 1024 px wide and reaching 480 px above the chunk's north corner and 544
 * px below it; jumbo sprite sizes still those in {@code IsoTree.renderInner}; {@code
 * IsoTree.getRenderSquare} still the only owner override; {@code IsoTree.cutawayAlpha} still the
 * only state {@code IsoTree.render} steps besides {@code fadeAlpha}; {@code DIRTY_TREES} still
 * 4096.
 */
public class TreeBakePatch extends StormClassTransformer {

    static final String TARGET = "zombie.iso.fboRenderChunk.FBORenderCell";
    static final String MANAGER = "zombie.iso.fboRenderChunk.FBORenderChunkManager";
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
            boolean hasLevelPass =
                    !methods.filter(ElementMatchers.named("renderOneLevel")).isEmpty();
            MethodList<MethodDescription.InDefinedShape> managerMethods =
                    typePool.describe(MANAGER).resolve().getDeclaredMethods();
            boolean hasLevelEnd = managerMethods.filter(endRenderChunkLevel()).size() == 1;
            boolean hasCachingTest =
                    managerMethods
                                    .filter(
                                            ElementMatchers.named("isCaching")
                                                    .and(ElementMatchers.takesArguments(0)))
                                    .size()
                            == 1;
            if (!hasSwitch
                    || !hasFrameHook
                    || !hasChangeCheck
                    || !hasLevelPass
                    || !hasLevelEnd
                    || !hasCachingTest) {
                LOGGER.error(
                        "TreeBakePatch is off: FBORenderCell or FBORenderChunkManager changed"
                                + " shape. Trees draw every frame as vanilla.");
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
                                                                    int.class))))
                    .visit(
                            MemberSubstitution.relaxed()
                                    .method(
                                            endRenderChunkLevel()
                                                    .and(
                                                            ElementMatchers.isDeclaredBy(
                                                                    ElementMatchers.named(
                                                                            MANAGER))))
                                    .replaceWith(
                                            typePool.describe(PKG + "TreeBakeNeighbours")
                                                    .resolve()
                                                    .getDeclaredMethods()
                                                    .filter(
                                                            ElementMatchers.named(
                                                                            "endRenderChunkLevel")
                                                                    .and(
                                                                            ElementMatchers
                                                                                    .takesArguments(
                                                                                            5)))
                                                    .getOnly())
                                    .on(ElementMatchers.named("renderOneLevel")));
        } catch (Throwable t) {
            LOGGER.error("TreeBakePatch is off; trees draw every frame as vanilla", t);
            return builder;
        }
    }

    private static ElementMatcher.Junction<MethodDescription> endRenderChunkLevel() {
        return ElementMatchers.named("endRenderChunkLevel")
                .and(ElementMatchers.takesArguments(4))
                .and(ElementMatchers.takesArgument(1, int.class))
                .and(ElementMatchers.takesArgument(2, float.class))
                .and(ElementMatchers.takesArgument(3, boolean.class));
    }
}
