package io.pzstorm.storm.advice.zombiesimlevel;

import io.pzstorm.storm.logging.StormLogger;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoMovingObject;

/**
 * Decides whether a client zombie takes its minimum simulation level without the vanilla distance
 * and FPS ladder.
 *
 * <p>{@code IsoWorld.sceneCullZombies} flags a zombie scene-culled only when it loses a model it
 * had. A zombie that never had one keeps the default flag, so {@code MovingObjectUpdateScheduler}
 * rates it as a rendered object. This class gives a zombie its minimum level when it has no active
 * model and its alpha and target alpha are zero for every local player, which is the level vanilla
 * already gives a scene-culled zombie.
 */
public final class UnseenZombieSimLevel {

    public static final String ENABLED_PROPERTY = "storm.clientperf.unseenZombieSimLevel";

    private static volatile boolean enabled =
            Boolean.parseBoolean(System.getProperty(ENABLED_PROPERTY, "true"));

    private UnseenZombieSimLevel() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    /** Returns the level to use, or {@code null} to run the vanilla body. */
    public static UpdateSchedulerSimulationLevel levelFor(Object object) {
        if (!enabled || !(object instanceof IsoZombie)) {
            return null;
        }
        try {
            IsoZombie zombie = (IsoZombie) object;
            if (zombie.isSceneCulled() || zombie.hasActiveModel()) {
                return null;
            }
            for (int playerIndex = 0; playerIndex < IsoPlayer.numPlayers; playerIndex++) {
                if (IsoPlayer.players[playerIndex] != null
                        && !zombie.isAlphaAndTargetZero(playerIndex)) {
                    return null;
                }
            }
            return ((IsoMovingObject) zombie).getMinimumSimulationLevel();
        } catch (Throwable t) {
            enabled = false;
            StormLogger.LOGGER.error("UnseenZombieSimLevel failed; reverting to vanilla levels", t);
            return null;
        }
    }
}
