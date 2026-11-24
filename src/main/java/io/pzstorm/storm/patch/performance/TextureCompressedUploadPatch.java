package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import java.nio.ByteBuffer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Sends the {@code glTexImage2D} calls of {@code TextureID.generateHwId} to {@code
 * StormTextureCompress}, which uploads DXT5 blocks encoded in Java instead of letting the driver
 * compress RGBA pixels during the call.
 *
 * <p>Client only. A weave whose call counts differ from the audited shape leaves the class vanilla.
 *
 * <p>Re-validate on a game update: {@code generateHwId} still making exactly three {@code
 * GL11.glTexImage2D} calls with a {@code ByteBuffer}; the compressed internal format still being
 * 34030 with pixel format 6408 and type 5121; {@code ImageData.data} still holding the top mip
 * level that {@code generateHwId} uploads.
 */
public class TextureCompressedUploadPatch extends StormClassTransformer {

    static final String HELPER =
            "io.pzstorm.storm.advice.client.texturecompress.StormTextureCompress";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String GL11 = "org.lwjgl.opengl.GL11";
    static final String GL11_INTERNAL = GL11.replace('.', '/');
    static final int UPLOAD_CALLS = 3;

    public TextureCompressedUploadPatch() {
        super("zombie.core.textures.TextureID");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "TextureCompressedUploadPatch: {}; leaving TextureID vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, "generateHwId", null, HELPER_INTERNAL, "upload", UPLOAD_CALLS);
        WeaveCheck.require(woven, "generateHwId", null, GL11_INTERNAL, "glTexImage2D", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        MethodDescription upload =
                helper.getDeclaredMethods().filter(ElementMatchers.named("upload")).getOnly();
        return builder.visit(
                MemberSubstitution.relaxed()
                        .method(
                                ElementMatchers.<MethodDescription>named("glTexImage2D")
                                        .and(ElementMatchers.takesArguments(9))
                                        .and(ElementMatchers.takesArgument(8, ByteBuffer.class))
                                        .and(
                                                ElementMatchers.isDeclaredBy(
                                                        ElementMatchers.named(GL11))))
                        .replaceWith(upload)
                        .on(ElementMatchers.named("generateHwId")));
    }
}
