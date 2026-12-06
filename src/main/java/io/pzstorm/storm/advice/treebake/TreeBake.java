package io.pzstorm.storm.advice.treebake;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.client.render.RendererHooks;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * Decides whether trees are drawn into chunk textures or one by one every frame.
 *
 * <p>Vanilla draws every tree every frame, because {@code FBORenderCell.isTreeRenderedEveryFrame}
 * returns true for any tree. The rest of the baked-tree path is still in the game: a chunk redraw
 * draws opaque trees into the texture, and {@code checkTreeTranslucency} redraws a chunk when one
 * of its trees starts or stops fading or enters or leaves the see-through circle around the player.
 * While {@link #baking} is true the advice makes {@code isTreeRenderedEveryFrame} return false,
 * which turns that path back on.
 *
 * <p>Baking is off in a vehicle unless {@link #bakeInVehicle} is set. A vehicle makes every tree
 * inside the see-through circle translucent, so a moving car would redraw the chunks around it on
 * most frames. Baking is also off with wind sprite effects on, where vanilla animates every tree,
 * and in split screen.
 *
 * <p>A chunk classifies its trees when it redraws, so a mode change marks every loaded chunk for a
 * tree redraw. Until a chunk redraws it keeps drawing whichever way it last did, and the picture
 * stays whole.
 *
 * <p>{@link TreeBakeNeighbours} draws the parts of jumbo trees that reach past their own chunk
 * texture into the neighbouring textures.
 *
 * <p>All state belongs to MainThread.
 */
public final class TreeBake {

    public static final long DIRTY_TREES = 4096L;

    public static volatile boolean enabled =
            !"false".equalsIgnoreCase(System.getProperty("storm.client.bakeTrees"));
    public static volatile boolean bakeInVehicle;
    public static volatile boolean failed;
    public static volatile boolean baking;
    public static long modeChanges;

    private TreeBake() {}

    public static void frame(int playerIndex) {
        if (failed) {
            return;
        }
        try {
            boolean want = wanted(playerIndex);
            if (want != baking) {
                baking = want;
                modeChanges++;
                TreeBakeNeighbours.clear();
                invalidateTrees(playerIndex);
            }
            TreeBakeNeighbours.frame();
        } catch (Throwable t) {
            failed = true;
            baking = false;
            LOGGER.error("Tree baking is off; trees draw every frame as vanilla", t);
        }
    }

    private static boolean wanted(int playerIndex) {
        if (!enabled || IsoPlayer.numPlayers != 1 || RendererHooks.get().drawsWorld()) {
            return false;
        }
        if (Core.getInstance().getOptionDoWindSpriteEffects()) {
            return false;
        }
        IsoPlayer player = IsoPlayer.getPlayer(playerIndex);
        return player != null && (bakeInVehicle || player.getVehicle() == null);
    }

    private static void invalidateTrees(int playerIndex) {
        IsoChunkMap chunkMap = IsoWorld.instance.currentCell.getChunkMap(playerIndex);
        if (chunkMap == null) {
            return;
        }
        int width = IsoChunkMap.chunkGridWidth;
        for (int y = 0; y < width; y++) {
            for (int x = 0; x < width; x++) {
                IsoChunk chunk = chunkMap.getChunk(x, y);
                if (chunk == null || chunk.minLevel > 0 || chunk.maxLevel < 0) {
                    continue;
                }
                FBORenderLevels levels = chunk.getRenderLevels(playerIndex);
                if (levels != null) {
                    levels.invalidateLevel(0, DIRTY_TREES);
                }
            }
        }
    }

    public static String stats() {
        return "enabled="
                + enabled
                + " bakeInVehicle="
                + bakeInVehicle
                + " baking="
                + baking
                + " failed="
                + failed
                + " modeChanges="
                + modeChanges
                + " neighbourDrawFailed="
                + TreeBakeNeighbours.failed
                + " overflowChunks="
                + TreeBakeNeighbours.entryCount()
                + " borrowedDraws="
                + TreeBakeNeighbours.borrowedDraws
                + " neighbourInvalidations="
                + TreeBakeNeighbours.neighbourInvalidations;
    }
}
