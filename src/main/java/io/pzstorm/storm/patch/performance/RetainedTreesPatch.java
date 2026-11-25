package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.field.FieldDescription;
import net.bytebuddy.description.field.FieldList;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Draws the level-0 trees of the per-frame translucent pass from one retained vertex
 * buffer per chunk, in place of three one-quad runs per tree. This patch holds the {@code
 * FBORenderTrees} half; {@link RetainedTreesFlushPatch} holds the {@code FBORenderCell} half.
 *
 * <ul>
 *   <li>Exit advice on {@code addTree} hands each queued tree to {@link
 *       io.pzstorm.storm.advice.retainedtrees.RetainedTrees}. When the chunk mesh already holds the
 *       tree with the same textures and position, the helper takes it back out of {@code trees},
 *       returns it to {@code s_treePool} and records its colour and the depth stagger vanilla just
 *       stored in {@code depthDone}.
 *   <li>Exit advice on {@code startFrame()} runs the helper's frame start: it latches whether
 *       retaining is allowed this frame, builds up to four dirty chunk meshes and retires chunks
 *       not seen for 300 frames.
 * </ul>
 *
 * <p>Trees with the stencil test, see-through alpha or render effects, trees above level 0, and
 * every tree while wind sprite effects are on or in split screen keep vanilla's path. Trees drawn
 * into chunk textures never reach the helper, so this composes with {@link TreeBakePatch} by taking
 * over only what the per-frame pass still draws.
 *
 * <p>Why a client bytecode patch: the cost is the per-tree GL submit of {@code
 * FBORenderTrees.render} on the render thread. No Lua, event or server change reaches it.
 *
 * <p>Fails soft. A changed class shape logs and leaves the class vanilla. A throwable on either
 * thread or a GL error latches the helper off and every tree draws as vanilla. {@code
 * -Dstorm.client.retainedTrees=false} or {@code RetainedTrees.enabled = false} keeps every tree on
 * vanilla's path.
 *
 * <p>Re-validate on each game update: {@code addTree} still taking (texture, texture2, x, y, z, r,
 * g, b, a, ore, bUseStencil, fadeAlpha, transparent, cutawayAlpha), storing {@code x + 1} and
 * {@code y + 1}, appending exactly one tree to {@code trees} last and keying {@code depthDone} by
 * {@code floor(x) + floor(y) * maxX * 256}; {@code startFrame()} still called once a frame before
 * the translucent pass; {@code renderTree} still drawing a tree without stencil or transparency
 * with depth mask on, {@code GL_LEQUAL}, stencil off and the inherited blend; {@code
 * pushModelViewMatrix} and {@code pushProjectionMatrix} still building the same matrices; {@code
 * calculateDepth} still subtracting the clip z of the tree origin from the square depth and adding
 * {@code 1e-4}, {@code 2e-4 * depthOffset} and {@code 0.0015} as now; {@code renderTreeTextures}
 * and {@code renderTexture} still slicing and placing quads as now; the {@code
 * vboRenderer_PositionColorUV} shaders still adding {@code 2 * userDepth} to clip z and discarding
 * texels under alpha 0.01; {@code IsoTree.render} still leaving highlighted trees out of {@code
 * addTree}.
 */
public class RetainedTreesPatch extends StormClassTransformer {

    static final String TARGET = "zombie.iso.fboRenderChunk.FBORenderTrees";
    static final String HELPER_INTERNAL = "io/pzstorm/storm/advice/retainedtrees/RetainedTrees";
    static final String ADD_TREE_DESC =
            "(Lzombie/core/textures/Texture;Lzombie/core/textures/Texture;FFFFFFF"
                    + "Lzombie/iso/objects/ObjectRenderEffects;ZFZF)V";
    private static final String PKG = "io.pzstorm.storm.advice.retainedtrees.";

    public RetainedTreesPatch() {
        super(TARGET);
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("RetainedTreesPatch: {}; leaving FBORenderTrees vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, "addTree", ADD_TREE_DESC, HELPER_INTERNAL, "onAddTree", 1);
        WeaveCheck.require(woven, "startFrame", "()V", HELPER_INTERNAL, "frame", 1);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "onAddTree", 1);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "frame", 1);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            TypeDescription target = typePool.describe(TARGET).resolve();
            MethodList<MethodDescription.InDefinedShape> methods = target.getDeclaredMethods();
            FieldList<FieldDescription.InDefinedShape> fields = target.getDeclaredFields();
            boolean hasAddTree =
                    methods.filter(
                                            ElementMatchers.named("addTree")
                                                    .and(
                                                            ElementMatchers.hasDescriptor(
                                                                    ADD_TREE_DESC)))
                                    .size()
                            == 1;
            boolean hasStartFrame =
                    methods.filter(
                                            ElementMatchers.named("startFrame")
                                                    .and(ElementMatchers.isStatic())
                                                    .and(ElementMatchers.takesArguments(0)))
                                    .size()
                            == 1;
            boolean hasFields =
                    hasField(fields, "trees", "java.util.ArrayList", false)
                            && hasField(
                                    fields, "depthDone", "gnu.trove.map.hash.TIntIntHashMap", true)
                            && hasField(fields, "s_treePool", "zombie.popman.ObjectPool", true);
            if (!hasAddTree || !hasStartFrame || !hasFields) {
                LOGGER.error(
                        "RetainedTreesPatch is off: FBORenderTrees changed shape. Trees draw as"
                                + " vanilla.");
                return builder;
            }
            return builder.visit(
                            Advice.to(
                                            typePool.describe(PKG + "RetainedTreesAddTreeAdvice")
                                                    .resolve(),
                                            locator)
                                    .on(
                                            ElementMatchers.named("addTree")
                                                    .and(
                                                            ElementMatchers.hasDescriptor(
                                                                    ADD_TREE_DESC))))
                    .visit(
                            Advice.to(
                                            typePool.describe(PKG + "RetainedTreesFrameAdvice")
                                                    .resolve(),
                                            locator)
                                    .on(
                                            ElementMatchers.named("startFrame")
                                                    .and(ElementMatchers.isStatic())
                                                    .and(ElementMatchers.takesArguments(0))));
        } catch (Throwable t) {
            LOGGER.error("RetainedTreesPatch is off; trees draw as vanilla", t);
            return builder;
        }
    }

    private static boolean hasField(
            FieldList<FieldDescription.InDefinedShape> fields,
            String name,
            String type,
            boolean isStatic) {
        FieldList<FieldDescription.InDefinedShape> found =
                fields.filter(ElementMatchers.named(name));
        return found.size() == 1
                && found.getOnly().getType().asErasure().getName().equals(type)
                && found.getOnly().isStatic() == isStatic;
    }
}
