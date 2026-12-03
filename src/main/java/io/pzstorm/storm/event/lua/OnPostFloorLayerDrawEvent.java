package io.pzstorm.storm.event.lua;

import io.pzstorm.storm.event.core.LuaEvent;

/**
 * Triggered after a floor layer is rendered in the dedicated server's {@code -gui} window. The game
 * client's renderer never fires it.
 */
@SuppressWarnings({"WeakerAccess", "unused"})
public class OnPostFloorLayerDrawEvent implements LuaEvent {

    /** The Z-index of the layer which was rendered. */
    public final Integer zIndex;

    public OnPostFloorLayerDrawEvent(Integer zIndex) {
        this.zIndex = zIndex;
    }
}
