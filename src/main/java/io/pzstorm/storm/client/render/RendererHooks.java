package io.pzstorm.storm.client.render;

import zombie.core.PerformanceSettings;

/**
 * What a Storm mod that draws the world itself overrides, so Storm's OpenGL render work steps aside
 * or reports to it. Every default keeps the game's own renderer.
 *
 * <p>A mod installs its hooks once, from {@code ZomboidMod.registerEventHandlers()}, before the
 * game starts its threads.
 */
public class RendererHooks {

    private static RendererHooks current = new RendererHooks();

    public static RendererHooks get() {
        return current;
    }

    public static void install(RendererHooks hooks) {
        current = hooks;
    }

    /** True when the game's chunk textures, trees and cutaways are drawn by the mod. */
    public boolean drawsWorld() {
        return false;
    }

    /** True when puddles are drawn by the mod. */
    public boolean drawsPuddles() {
        return false;
    }

    /** True when puddles lie over translucent floors too. */
    public boolean puddlesOnTranslucentFloors() {
        return PerformanceSettings.puddlesQuality >= 2;
    }

    /** True when the two texture upload reports below are wanted. They cost a GL read each. */
    public boolean tracksTextureUploads() {
        return false;
    }

    /** A texture got new contents outside {@code TextureID}. Render thread. */
    public void textureUploaded(int texture) {}

    /**
     * Rows of a texture were uploaded.
     *
     * @param address the first pixel uploaded, in rows of {@code width} pixels
     */
    public void textureRegionUploaded(
            int texture, long address, int width, int x, int y, int w, int h) {}

    /** True when {@link #stormEventsStart} and {@link #stormEventsEnd} bracket event dispatch. */
    public boolean timesStormEvents() {
        return false;
    }

    public long stormEventsStart() {
        return 0L;
    }

    public void stormEventsEnd(long start) {}
}
