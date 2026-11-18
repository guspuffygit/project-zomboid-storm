package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnGameStartEvent;
import java.io.File;
import java.io.FileFilter;
import zombie.ZomboidFileSystem;
import zombie.characters.action.ActionGroup;
import zombie.core.skinnedmodel.advancedanimation.AnimationSet;

/**
 * Loads every animation set and action group behind the loading screen.
 *
 * <p>Vanilla loads a set the first time a character needs it, on the game thread. The first
 * crawler, animal of a new species or seated player then stalls a frame while the set's XML is
 * found and parsed.
 */
public final class AnimSetPreload {

    private static final String ANIM_SETS = "media/AnimSets";

    private AnimSetPreload() {}

    @SubscribeEvent
    public static void onGameStart(OnGameStartEvent event) {
        try {
            long start = System.nanoTime();
            String[] dirs =
                    ZomboidFileSystem.instance.resolveAllDirectories(
                            ANIM_SETS, new AnyFile(), false);
            int loaded = 0;
            for (int i = 0; i < dirs.length; i++) {
                String name = dirs[i].substring(dirs[i].lastIndexOf('/') + 1);
                if (isToolSet(name)) {
                    continue;
                }
                try {
                    AnimationSet.GetAnimationSet(name, false);
                    ActionGroup.getActionGroup(name);
                    loaded++;
                } catch (Throwable t) {
                    LOGGER.warn("Animation set preload skipped " + name, t);
                }
            }
            LOGGER.info(
                    "Preloaded {} animation sets in {} ms",
                    loaded,
                    (System.nanoTime() - start) / 1_000_000L);
        } catch (Throwable t) {
            LOGGER.warn("Animation set preload failed; sets load on first use", t);
        }
    }

    static boolean isToolSet(String name) {
        return name.endsWith("-editor") || name.endsWith("-avatar");
    }

    private static final class AnyFile implements FileFilter {
        @Override
        public boolean accept(File file) {
            return true;
        }
    }
}
