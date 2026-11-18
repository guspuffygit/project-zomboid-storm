package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.zomboid.OnLoadModsEvent;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import zombie.ZomboidFileSystem;
import zombie.gameStates.ChooseGameInfo;

/**
 * Reads every animation set and action group file on a background thread while the game loads.
 *
 * <p>{@link AnimSetPreload} parses thousands of small XML files on the game thread, which is slow
 * when the OS file cache is cold. This thread pays the cold reads early, so the parse finds the
 * files cached. It touches no game state.
 */
public final class AnimSetFileWarmup {

    private static final String[] FOLDERS = {"media/AnimSets", "media/actiongroups"};
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    private AnimSetFileWarmup() {}

    @SubscribeEvent
    public static void onLoadMods(OnLoadModsEvent event) {
        try {
            if (!RUNNING.compareAndSet(false, true)) {
                return;
            }
            List<File> roots = new ArrayList<>();
            roots.add(ZomboidFileSystem.instance.base.canonicalFile);
            List<String> mods = event.getActiveMods();
            for (int i = 0; mods != null && i < mods.size(); i++) {
                ChooseGameInfo.Mod mod = ChooseGameInfo.getAvailableModDetails(mods.get(i));
                if (mod != null) {
                    roots.add(new File(mod.getCommonDir()));
                    roots.add(new File(mod.getVersionDir()));
                }
            }
            Thread thread = new Thread(new Warmup(roots), "StormAnimSetFileWarmup");
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            thread.start();
        } catch (Throwable t) {
            RUNNING.set(false);
            LOGGER.warn("Animation file warmup did not start; the preload reads cold files", t);
        }
    }

    private static final class Warmup implements Runnable {

        private final List<File> roots;
        private final byte[] buffer = new byte[64 * 1024];
        private int files;

        Warmup(List<File> roots) {
            this.roots = roots;
        }

        @Override
        public void run() {
            try {
                long start = System.nanoTime();
                for (File root : roots) {
                    for (String folder : FOLDERS) {
                        read(new File(root, folder));
                    }
                }
                LOGGER.info(
                        "Warmed {} animation files in {} ms",
                        files,
                        (System.nanoTime() - start) / 1_000_000L);
            } catch (Throwable t) {
                LOGGER.warn("Animation file warmup stopped early", t);
            } finally {
                RUNNING.set(false);
            }
        }

        private void read(File file) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    read(child);
                }
                return;
            }
            if (!file.getName().endsWith(".xml")) {
                return;
            }
            try (InputStream in = new FileInputStream(file)) {
                while (in.read(buffer) >= 0) {}
                files++;
            } catch (Exception ignored) {
                // The preload reads the file itself.
            }
        }
    }
}
