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
 * Client-side tree flush batching. In {@code FBORenderTrees}:
 *
 * <ul>
 *   <li>the three {@code VBORenderer.flush()} calls, the stencil {@code glEnable}/{@code glDisable}
 *       and the two {@code glBlendFunc} calls of {@code renderTree} go to {@link
 *       io.pzstorm.storm.advice.treebatch.StormTreeBatch}, which skips the flush of a tree drawn
 *       without the stencil test and draws the pending batch before immediate GL state changes;
 *   <li>the run calls of {@code renderTexture} ({@code startRun}, {@code setMode}, {@code
 *       setTextureID}, {@code setMinMagFilters}, {@code setDepthTest}, {@code setUserDepth}, {@code
 *       addQuad}, {@code endRun}) go to the helper, which moves the vertices into the space of the
 *       first tree of the batch, folds {@code userDepth} into them and keeps one run open across
 *       consecutive quads of one texture;
 *   <li>{@code render()} resets the helper on entry, and its {@code projectionMatrixStack.pop()}
 *       goes to the helper, which draws what is still pending first.
 * </ul>
 *
 * <p>Why a client bytecode patch: the cost is a private render-thread loop and the GL upload behind
 * it. No Lua, event or server change reaches them.
 *
 * <p>Fails soft at two levels. The class stays vanilla when the woven shape is not exactly the
 * audited one, and at run time the helper latches itself back to a flush per tree on the first
 * throwable.
 *
 * <p>Re-validate on each game update: {@code renderTree} still pushing one model-view matrix per
 * tree, setting depth mask and func, calling {@code glBlendFunc} only for transparent and stencil
 * trees, {@code glEnable(GL_STENCIL_TEST)} only for stencil trees and {@code
 * glDisable(GL_STENCIL_TEST)} for every other tree ahead of its first quad, and flushing once per
 * pass; {@code renderTexture} still recording one quad per run with per-run texture, filters,
 * program and {@code userDepth}; {@code render()} still popping the projection matrix exactly once
 * after the tree loop; {@code VBORenderer.flush} still replaying its runs in order and reading the
 * model-view matrix from the top of the stack per run; {@code VBORenderer.hasRoomFor(int)}; the
 * {@code vboRenderer_PositionColorUV} vertex shader still using the position only through {@code
 * ModelViewProjection} and adding {@code 2 * userDepth} to the clip-space z; the tree projection
 * still being orthographic; the plain passes of {@code renderTexture} still leaving the run's
 * program and uniforms at their defaults.
 */
public class TreeBatchFlushPatch extends StormClassTransformer {

    static final String HELPER = "io.pzstorm.storm.advice.treebatch.StormTreeBatch";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String VBO_RENDERER = "zombie.core.opengl.VBORenderer";
    static final String VBO_RENDERER_INTERNAL = VBO_RENDERER.replace('.', '/');
    static final String MATRIX_STACK = "zombie.core.opengl.MatrixStack";
    static final String MATRIX_STACK_INTERNAL = MATRIX_STACK.replace('.', '/');
    static final String GL11 = "org.lwjgl.opengl.GL11";
    static final String GL11_INTERNAL = GL11.replace('.', '/');

    static final String[] RUN_CALLS = {
        "startRun",
        "setMode",
        "setTextureID",
        "setMinMagFilters",
        "setDepthTest",
        "setUserDepth",
        "addQuad",
        "endRun"
    };

    private static final String RENDER_ADVICE =
            "io.pzstorm.storm.advice.treebatch.TreeBatchRenderAdvice";

    public TreeBatchFlushPatch() {
        super("zombie.iso.fboRenderChunk.FBORenderTrees");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("TreeBatchFlushPatch: {}; leaving FBORenderTrees vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, "renderTree", null, HELPER_INTERNAL, "flush", 3);
        WeaveCheck.require(woven, "renderTree", null, VBO_RENDERER_INTERNAL, "flush", 0);
        WeaveCheck.require(woven, "renderTree", null, HELPER_INTERNAL, "glEnable", 1);
        WeaveCheck.require(woven, "renderTree", null, HELPER_INTERNAL, "glDisable", 1);
        WeaveCheck.require(woven, "renderTree", null, HELPER_INTERNAL, "glBlendFunc", 2);
        WeaveCheck.require(woven, "renderTree", null, GL11_INTERNAL, "glEnable", 0);
        WeaveCheck.require(woven, "renderTree", null, GL11_INTERNAL, "glDisable", 0);
        WeaveCheck.require(woven, "renderTree", null, GL11_INTERNAL, "glBlendFunc", 0);
        for (String call : RUN_CALLS) {
            WeaveCheck.require(woven, "renderTexture", null, HELPER_INTERNAL, call, 1);
            WeaveCheck.require(woven, "renderTexture", null, VBO_RENDERER_INTERNAL, call, 0);
        }
        WeaveCheck.require(woven, "render", "()V", HELPER_INTERNAL, "beginRender", 1);
        WeaveCheck.require(woven, "render", "()V", HELPER_INTERNAL, "endRender", 1);
        WeaveCheck.require(woven, "render", "()V", MATRIX_STACK_INTERNAL, "pop", 0);
        WeaveCheck.require(woven, null, null, VBO_RENDERER_INTERNAL, "flush", 0);
        WeaveCheck.require(woven, null, null, VBO_RENDERER_INTERNAL, "addQuad", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        return builder.visit(
                        MemberSubstitution.relaxed()
                                .method(declared("flush", 0, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "flush"))
                                .method(declared("glEnable", 1, GL11))
                                .replaceWith(helperMethod(helper, "glEnable"))
                                .method(declared("glDisable", 1, GL11))
                                .replaceWith(helperMethod(helper, "glDisable"))
                                .method(declared("glBlendFunc", 2, GL11))
                                .replaceWith(helperMethod(helper, "glBlendFunc"))
                                .on(ElementMatchers.named("renderTree")))
                .visit(
                        MemberSubstitution.relaxed()
                                .method(declared("startRun", 1, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "startRun"))
                                .method(declared("setMode", 1, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "setMode"))
                                .method(declared("setTextureID", 1, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "setTextureID"))
                                .method(declared("setMinMagFilters", 2, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "setMinMagFilters"))
                                .method(declared("setDepthTest", 1, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "setDepthTest"))
                                .method(declared("setUserDepth", 1, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "setUserDepth"))
                                .method(declared("endRun", 0, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "endRun"))
                                .method(declared("addQuad", 24, VBO_RENDERER))
                                .replaceWith(helperMethod(helper, "addQuad"))
                                .on(ElementMatchers.named("renderTexture")))
                .visit(
                        MemberSubstitution.relaxed()
                                .method(declared("pop", 0, MATRIX_STACK))
                                .replaceWith(helperMethod(helper, "endRender"))
                                .on(
                                        ElementMatchers.named("render")
                                                .and(ElementMatchers.takesArguments(0))))
                .visit(
                        Advice.to(typePool.describe(RENDER_ADVICE).resolve(), locator)
                                .on(
                                        ElementMatchers.named("render")
                                                .and(ElementMatchers.takesArguments(0))));
    }

    private static ElementMatcher.Junction<MethodDescription> declared(
            String name, int arguments, String owner) {
        return ElementMatchers.<MethodDescription>named(name)
                .and(ElementMatchers.takesArguments(arguments))
                .and(ElementMatchers.isDeclaredBy(ElementMatchers.named(owner)));
    }

    private static MethodDescription helperMethod(TypeDescription helper, String name) {
        return helper.getDeclaredMethods().filter(ElementMatchers.named(name)).getOnly();
    }
}
