package io.pzstorm.storm.advice.client.mainthread;

import java.nio.ByteBuffer;
import net.bytebuddy.asm.Advice;

/** Replaces the body of {@code WorldMapVisited.updateTextureData} with the bulk fill. */
public class VisitedTextureFillAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.FieldValue(value = "changed", readOnly = false) boolean changed,
            @Advice.FieldValue(value = "changeX1", readOnly = false) int changeX1,
            @Advice.FieldValue(value = "changeY1", readOnly = false) int changeY1,
            @Advice.FieldValue(value = "changeX2", readOnly = false) int changeX2,
            @Advice.FieldValue(value = "changeY2", readOnly = false) int changeY2,
            @Advice.FieldValue("visited") byte[] visited,
            @Advice.FieldValue("span") int span,
            @Advice.Argument(0) ByteBuffer texture,
            @Advice.Argument(1) int textureSpan) {
        if (!changed
                || !StormVisitedTexture.fill(
                        visited,
                        span,
                        texture,
                        textureSpan,
                        changeX1,
                        changeY1,
                        changeX2,
                        changeY2)) {
            return false;
        }
        changed = false;
        changeX1 = Integer.MAX_VALUE;
        changeY1 = Integer.MAX_VALUE;
        changeX2 = Integer.MIN_VALUE;
        changeY2 = Integer.MIN_VALUE;
        return true;
    }

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.Enter boolean filled, @Advice.Return(readOnly = false) boolean result) {
        if (filled) {
            result = true;
        }
    }
}
