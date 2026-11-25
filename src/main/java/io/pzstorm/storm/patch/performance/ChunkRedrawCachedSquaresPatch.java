package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only companion of {@link ChunkRedrawBudgetPatch}.
 *
 * <p>{@code FBORenderLevels.NLevels.invalidate} empties the group's cached square lists (items,
 * corpses, translucent objects, puddles) when {@code FBORenderLevels.clearCachedSquares} is set.
 * Vanilla refills them in the same frame, because the redraw follows at once. A deferred group
 * keeps drawing from those lists, so the patch sends the flag read to {@link
 * io.pzstorm.storm.advice.chunkredraw.ChunkRedrawBudget#clearCachedSquaresOnInvalidate}, which
 * reports false while the budget is active. The redraw itself still clears and refills the lists.
 *
 * <p>Fails soft. A changed class shape logs and leaves the class vanilla, and the helper returns
 * the vanilla flag once the budget is off.
 *
 * <p>Re-validate on each game update: {@code NLevels.invalidate} still reading {@code
 * clearCachedSquares} exactly once, and {@code renderOneLevel} still calling {@code
 * clearCachedSquares(level)} at the start of every redraw.
 */
public class ChunkRedrawCachedSquaresPatch extends StormClassTransformer {

    static final String TARGET = "zombie.iso.fboRenderChunk.FBORenderLevels$NLevels";

    public ChunkRedrawCachedSquaresPatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            boolean hasMethod =
                    !typePool.describe(TARGET)
                            .resolve()
                            .getDeclaredMethods()
                            .filter(
                                    ElementMatchers.named("invalidate")
                                            .and(ElementMatchers.takesArguments(long.class)))
                            .isEmpty();
            boolean hasField =
                    !typePool.describe(ChunkRedrawBudgetPatch.LEVELS)
                            .resolve()
                            .getDeclaredFields()
                            .filter(ElementMatchers.named("clearCachedSquares"))
                            .isEmpty();
            if (!hasMethod || !hasField) {
                LOGGER.error(
                        "ChunkRedrawCachedSquaresPatch is off: FBORenderLevels changed shape."
                                + " Deferred chunk textures lose their per-frame objects for a"
                                + " few frames.");
                return builder;
            }
            MethodDescription replacement =
                    typePool.describe(ChunkRedrawBudgetPatch.HELPER)
                            .resolve()
                            .getDeclaredMethods()
                            .filter(
                                    ElementMatchers.named("clearCachedSquaresOnInvalidate")
                                            .and(ElementMatchers.takesArguments(0)))
                            .getOnly();
            return builder.visit(
                    MemberSubstitution.relaxed()
                            .field(
                                    ElementMatchers.named("clearCachedSquares")
                                            .and(
                                                    ElementMatchers.isDeclaredBy(
                                                            ElementMatchers.named(
                                                                    ChunkRedrawBudgetPatch
                                                                            .LEVELS))))
                            .onRead()
                            .replaceWith(replacement)
                            .on(ElementMatchers.named("invalidate")));
        } catch (Throwable t) {
            LOGGER.error("ChunkRedrawCachedSquaresPatch is off", t);
            return builder;
        }
    }
}
