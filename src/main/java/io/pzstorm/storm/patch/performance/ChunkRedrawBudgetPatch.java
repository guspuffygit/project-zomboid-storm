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
 * Client-only. Spreads chunk texture redraws over frames.
 *
 * <p>{@code FBORenderCell.renderOneLevel} redraws every dirty on-screen chunk texture in the frame
 * that finds it dirty. A neighbour chunk loading, a lighting change or a cutaway change dirties
 * many at once, and that frame pays for all of them. The patch sends the dirty test of {@code
 * FBORenderChunkManager.beginRenderChunkLevel} to {@link
 * io.pzstorm.storm.advice.chunkredraw.ChunkRedrawBudget}, which gives redraws a time slice per
 * frame and holds the rest on their previous texture for a bounded number of frames.
 *
 * <p>Why a client bytecode patch: the redraw loop is private Java on the game thread. No Lua, event
 * or server change reaches it.
 *
 * <p>Fails soft. A changed class shape logs and leaves the class vanilla, and a throwable in the
 * helper latches it off.
 *
 * <p>Re-validate on each game update: {@code beginRenderChunkLevel} still calling {@code
 * FBORenderLevels.isDirty(int, float)} exactly once; {@code renderOneLevel} still drawing the
 * previous texture and the cached square lists when that call is false, and still asking for the
 * levels of one chunk back to back; {@code DIRTY_CREATE} still 512 and still set by {@code
 * createFBOForLevel}.
 */
public class ChunkRedrawBudgetPatch extends StormClassTransformer {

    static final String TARGET = "zombie.iso.fboRenderChunk.FBORenderChunkManager";
    static final String LEVELS = "zombie.iso.fboRenderChunk.FBORenderLevels";
    static final String HELPER = "io.pzstorm.storm.advice.chunkredraw.ChunkRedrawBudget";

    public ChunkRedrawBudgetPatch() {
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
                                    ElementMatchers.named("beginRenderChunkLevel")
                                            .and(ElementMatchers.takesArguments(5)))
                            .isEmpty();
            boolean hasCall =
                    !typePool.describe(LEVELS)
                            .resolve()
                            .getDeclaredMethods()
                            .filter(
                                    ElementMatchers.named("isDirty")
                                            .and(
                                                    ElementMatchers.takesArguments(
                                                            int.class, float.class)))
                            .isEmpty();
            if (!hasMethod || !hasCall) {
                LOGGER.error(
                        "ChunkRedrawBudgetPatch is off: FBORenderChunkManager or FBORenderLevels"
                                + " changed shape. Chunk textures redraw as vanilla.");
                return builder;
            }
            MethodDescription replacement =
                    typePool.describe(HELPER)
                            .resolve()
                            .getDeclaredMethods()
                            .filter(
                                    ElementMatchers.named("isDirty")
                                            .and(ElementMatchers.takesArguments(3)))
                            .getOnly();
            return builder.visit(
                    MemberSubstitution.relaxed()
                            .method(
                                    ElementMatchers.named("isDirty")
                                            .and(
                                                    ElementMatchers.takesArguments(
                                                            int.class, float.class))
                                            .and(
                                                    ElementMatchers.isDeclaredBy(
                                                            ElementMatchers.named(LEVELS))))
                            .replaceWith(replacement)
                            .on(ElementMatchers.named("beginRenderChunkLevel")));
        } catch (Throwable t) {
            LOGGER.error("ChunkRedrawBudgetPatch is off; chunk textures redraw as vanilla", t);
            return builder;
        }
    }
}
