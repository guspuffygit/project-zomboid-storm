package io.pzstorm.storm.client;

import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Decides whether a player-built-room rebuild has to relight the loaded area, see {@link
 * io.pzstorm.storm.patch.client.FarBuildingRelightSkipPatch}.
 *
 * <p>Statics are public because the advice body is inlined into {@code WorldRegionToMetaGrid}.
 */
public final class FarBuildingRelightGate {

    public static boolean requested;
    public static long skipped;
    public static long relit;

    private FarBuildingRelightGate() {}

    /** Stands in for {@code LightingJNI.buildingsChanged()} inside the rebuild. */
    public static void defer() {
        requested = true;
    }

    /**
     * True when the rebuild asked for a relight and it re-stamped at least one loaded chunk. A
     * rebuild that threw part way keeps the vanilla relight.
     */
    public static boolean shouldRelight(
            @Nullable List<?> updateChunks, @Nullable Throwable thrown) {
        if (!requested) {
            return false;
        }
        requested = false;
        if (thrown == null && updateChunks != null && updateChunks.isEmpty()) {
            skipped++;
            return false;
        }
        relit++;
        return true;
    }
}
