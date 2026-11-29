package io.pzstorm.storm.advice.worldmap;

import net.bytebuddy.asm.Advice;
import zombie.core.opengl.ShaderProgram;
import zombie.core.textures.TextureID;
import zombie.worldMap.styles.WorldMapStyleLayer;

/**
 * Brackets {@code WorldMapVisited.renderGrid(float, float, int, int, int, int, float, float)} with
 * the cell range the grid-line advice clamps to, and hands the grid to {@link
 * StormWorldMapGridView}, which draws it in the game's place when it can bound the widget on the
 * map plane.
 */
public class WorldMapGridViewAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter(
            @Advice.Argument(0) float renderX,
            @Advice.Argument(1) float renderY,
            @Advice.Argument(2) int minX,
            @Advice.Argument(3) int minY,
            @Advice.Argument(4) int maxX,
            @Advice.Argument(5) int maxY,
            @Advice.Argument(6) float worldScale,
            @Advice.Argument(7) float zoomF,
            @Advice.FieldValue("minX") int ownMinX,
            @Advice.FieldValue("minY") int ownMinY,
            @Advice.FieldValue("maxX") int ownMaxX,
            @Advice.FieldValue("maxY") int ownMaxY,
            @Advice.FieldValue("textureId") TextureID textureId,
            @Advice.FieldValue("textureW") int textureW,
            @Advice.FieldValue("textureH") int textureH,
            @Advice.FieldValue("gridColor") WorldMapStyleLayer.RGBAf color,
            @Advice.FieldValue("gridShaderProgram") ShaderProgram program) {
        StormWorldMapGridClamp.begin(minX, minY, maxX, maxY);
        return StormWorldMapGridView.draw(
                renderX,
                renderY,
                minX,
                minY,
                maxX,
                maxY,
                worldScale,
                zoomF,
                ownMinX,
                ownMinY,
                ownMaxX,
                ownMaxY,
                textureId,
                textureW,
                textureH,
                color.r,
                color.g,
                color.b,
                color.a,
                program);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        StormWorldMapGridClamp.end();
    }
}
