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
 * Client-only. The {@code FBORenderCell} half of retained trees; {@link RetainedTreesPatch} has the
 * design.
 *
 * <ul>
 *   <li>Advice brackets {@code renderTranslucentObjects}, so the helper retains trees only in the
 *       per-frame translucent pass and draws what is still queued when the pass ends or throws.
 *   <li>In {@code renderTranslucent(IsoGridSquare, ObjectRenderLayer)}, the {@code trees.isEmpty()}
 *       test before a non-tree object also sees queued retained trees, so a segment holding only
 *       retained trees still flushes there.
 *   <li>The {@code SpriteRenderer.drawGeneric} tree flushes of both methods go to the helper, which
 *       submits the segment's retained trees first and then vanilla's.
 * </ul>
 *
 * <p>Why a client bytecode patch: vanilla's flush points are inside private render loops with no
 * Lua or event seam, and retained trees must flush at the same points to keep the order against
 * other translucent objects.
 *
 * <p>Fails soft. A changed class shape logs and leaves the class vanilla, and then no tree is
 * retained because the pass bracket is missing.
 *
 * <p>Re-validate on each game update: {@code renderTranslucent(IsoGridSquare, ObjectRenderLayer)}
 * still flushing {@code FBORenderTrees.current} before each non-tree object with exactly one {@code
 * ArrayList.isEmpty} and one {@code drawGeneric}; {@code renderTranslucentObjects} still the only
 * per-frame caller of that method with {@code renderTranslucentOnly} set and still ending with one
 * {@code drawGeneric(FBORenderTrees.current)}; the chunk-texture path still running with {@code
 * renderTranslucentOnly} false.
 */
public class RetainedTreesFlushPatch extends StormClassTransformer {

    static final String TARGET = "zombie.iso.fboRenderChunk.FBORenderCell";
    static final String HELPER = "io.pzstorm.storm.advice.retainedtrees.RetainedTrees";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String SPRITE_RENDERER = "zombie.core.SpriteRenderer";
    static final String SPRITE_RENDERER_INTERNAL = SPRITE_RENDERER.replace('.', '/');
    static final String ARRAY_LIST_INTERNAL = "java/util/ArrayList";
    static final String RENDER_TRANSLUCENT_DESC =
            "(Lzombie/iso/IsoGridSquare;Lzombie/iso/fboRenderChunk/ObjectRenderLayer;)V";
    static final String PASS = "renderTranslucentObjects";
    private static final String PASS_ADVICE =
            "io.pzstorm.storm.advice.retainedtrees.RetainedTreesPassAdvice";

    public RetainedTreesFlushPatch() {
        super(TARGET);
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "RetainedTreesFlushPatch: {}; leaving FBORenderCell vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        String rt = "renderTranslucent";
        WeaveCheck.require(woven, rt, RENDER_TRANSLUCENT_DESC, HELPER_INTERNAL, "treesEmpty", 1);
        WeaveCheck.require(woven, rt, RENDER_TRANSLUCENT_DESC, ARRAY_LIST_INTERNAL, "isEmpty", 0);
        WeaveCheck.require(woven, rt, RENDER_TRANSLUCENT_DESC, HELPER_INTERNAL, "drawGeneric", 1);
        WeaveCheck.require(
                woven, rt, RENDER_TRANSLUCENT_DESC, SPRITE_RENDERER_INTERNAL, "drawGeneric", 0);
        WeaveCheck.require(woven, PASS, null, HELPER_INTERNAL, "drawGeneric", 1);
        WeaveCheck.require(woven, PASS, null, SPRITE_RENDERER_INTERNAL, "drawGeneric", 0);
        WeaveCheck.require(woven, PASS, null, HELPER_INTERNAL, "beginPass", 1);
        WeaveCheck.require(woven, PASS, null, HELPER_INTERNAL, "endPass", 1);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "treesEmpty", 1);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "drawGeneric", 2);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            TypeDescription helper = typePool.describe(HELPER).resolve();
            return builder.visit(
                            MemberSubstitution.relaxed()
                                    .method(declared("isEmpty", 0, "java.util.ArrayList"))
                                    .replaceWith(helperMethod(helper, "treesEmpty"))
                                    .method(declared("drawGeneric", 1, SPRITE_RENDERER))
                                    .replaceWith(helperMethod(helper, "drawGeneric"))
                                    .on(
                                            ElementMatchers.named("renderTranslucent")
                                                    .and(
                                                            ElementMatchers.hasDescriptor(
                                                                    RENDER_TRANSLUCENT_DESC))))
                    .visit(
                            MemberSubstitution.relaxed()
                                    .method(declared("drawGeneric", 1, SPRITE_RENDERER))
                                    .replaceWith(helperMethod(helper, "drawGeneric"))
                                    .on(ElementMatchers.named(PASS)))
                    .visit(
                            Advice.to(typePool.describe(PASS_ADVICE).resolve(), locator)
                                    .on(ElementMatchers.named(PASS)));
        } catch (Throwable t) {
            LOGGER.error("RetainedTreesFlushPatch is off; trees draw as vanilla", t);
            return builder;
        }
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
