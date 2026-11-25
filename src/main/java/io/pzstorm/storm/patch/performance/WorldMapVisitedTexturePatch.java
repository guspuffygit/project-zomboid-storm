package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. The world map and minimap share one visited texture with a texel per 32 squares,
 * which is 4096 x 4096 on a 501-cell world. {@code WorldMapVisited.updateTextureData} rewrites the
 * changed rectangle a byte at a time on the game thread, and {@code updateVisitedTexture} then
 * uploads all 64 MB on the render thread for any change. This replaces the fill with {@code
 * StormVisitedTexture.fill} and routes the upload to {@code StormVisitedTexture.upload}, which
 * sends only the changed rectangle.
 *
 * <p>Fail-soft: the class stays vanilla unless the fill carries its advice and the upload makes
 * exactly one helper call. A fill the helper refuses runs the vanilla body and forces a full
 * upload.
 *
 * <p>PZ-update re-validation: {@code updateTextureData(ByteBuffer, int)} still writing texels
 * {@code (known ? 0 : -1, visited ? 0 : -1, -1, -1)} at a one-texel pad from the {@code visited}
 * bits, two bits per unit and four units per byte with {@code span} bytes per row; the fields
 * {@code changed}, {@code changeX1..changeY2}, {@code visited} and {@code span}; {@code
 * updateVisitedTexture} still binding the texture and making one {@code glTexImage2D} call, and
 * {@code textureBuffer} being written nowhere else but {@code setBounds}, which allocates a new
 * one.
 */
public class WorldMapVisitedTexturePatch extends StormClassTransformer {

    static final String FILL = "updateTextureData";
    static final String UPLOAD = "updateVisitedTexture";
    static final String HELPER = "io.pzstorm.storm.advice.client.mainthread.StormVisitedTexture";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String ADVICE =
            "io.pzstorm.storm.advice.client.mainthread.VisitedTextureFillAdvice";
    static final String GL = "org.lwjgl.opengl.GL11";
    static final String GL_INTERNAL = GL.replace('.', '/');

    public WorldMapVisitedTexturePatch() {
        super("zombie.worldMap.WorldMapVisited");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        try {
            requireVanilla(rawClass);
            byte[] woven = super.transform(rawClass);
            requireShape(woven);
            return woven;
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "WorldMapVisitedTexturePatch: {}; leaving the visited texture vanilla",
                    e.getMessage());
            return rawClass;
        }
    }

    static void requireVanilla(byte[] raw) {
        WeaveCheck.require(raw, UPLOAD, null, GL_INTERNAL, "glTexImage2D", 1);
        WeaveCheck.require(raw, null, null, GL_INTERNAL, "glTexImage2D", 1);
        WeaveCheck.require(raw, FILL, null, "java/nio/ByteBuffer", "put", 4);
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, FILL, null, HELPER_INTERNAL, "fill", 1);
        WeaveCheck.require(woven, UPLOAD, null, HELPER_INTERNAL, "upload", 1);
        WeaveCheck.require(woven, UPLOAD, null, GL_INTERNAL, "glTexImage2D", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        MethodDescription upload =
                helper.getDeclaredMethods().filter(ElementMatchers.named("upload")).getOnly();
        return builder.visit(
                        Advice.to(typePool.describe(ADVICE).resolve(), locator)
                                .on(ElementMatchers.named(FILL)))
                .visit(
                        MemberSubstitution.relaxed()
                                .method(
                                        ElementMatchers.<MethodDescription>named("glTexImage2D")
                                                .and(
                                                        ElementMatchers.isDeclaredBy(
                                                                ElementMatchers.named(GL))))
                                .replaceWith(upload)
                                .on(ElementMatchers.named(UPLOAD)));
    }
}
