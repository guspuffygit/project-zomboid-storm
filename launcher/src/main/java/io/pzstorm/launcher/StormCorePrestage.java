package io.pzstorm.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Downloads the CDN-published Storm core into the stage area the game's bootstrap reads, so the
 * launcher holds the core the game will load before the game has booted on it. The decision mirrors
 * {@code io.pzstorm.storm.StormCoreUpdate#resolve}: a release item jar, a strictly higher published
 * stormVersion for the same PZ build, and a published hash that differs from the item jar. The
 * bootstrap then finds {@code stage/<hash>/storm.jar} already verified and skips its own download.
 *
 * <p>Stale stage dirs are left for the bootstrap to sweep, because a running game maps its jar.
 */
public final class StormCorePrestage {

    /** Keep in sync with {@code io.pzstorm.storm.StormCoreUpdate#JAR_NAME}. */
    static final String JAR_NAME = "storm.jar";

    private StormCorePrestage() {}

    /** True when a newer core was downloaded and staged by this call. Never throws. */
    public static boolean run(Path bootstrapDir) {
        return run(bootstrapDir, JoinFlow.CORE_CDN_URL_TEMPLATE);
    }

    static boolean run(Path bootstrapDir, String urlTemplate) {
        try {
            StormInstallVersion.Installed item = StormInstallVersion.itemJar(bootstrapDir);
            if (item == null) {
                return false;
            }
            StaleStormJarCleanup.JarVersion local =
                    StaleStormJarCleanup.parse(item.jar().getFileName().toString());
            if (local == null || local.snapshot()) {
                return false;
            }
            String url = String.format(urlTemplate, local.pzVersion());
            CdnUpdate.Remote remote = CdnUpdate.fetch(url);
            if (remote == null || !CdnUpdate.isNewer(remote.version(), local.stormVersion())) {
                return false;
            }
            if (remote.sha256().equalsIgnoreCase(Sha256.of(item.jar()))) {
                return false;
            }
            Path staged = stagedPath(remote.sha256());
            if (Files.isRegularFile(staged)
                    && Sha256.of(staged).equalsIgnoreCase(remote.sha256())) {
                return false;
            }
            Log.info(
                    "Downloading Storm core "
                            + remote.version()
                            + " (workshop item has "
                            + local.stormVersion()
                            + ")...");
            Path target = download(url, remote.sha256());
            Log.info("Storm core " + remote.version() + " staged at " + target);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            Log.warn("Storm core pre-download failed — the game will fetch it at boot: " + e);
            return false;
        }
    }

    /** Keep in sync with {@code io.pzstorm.storm.StormCoreUpdate#stageDir}. */
    static Path stageDir() {
        return LauncherPaths.zomboidDir().resolve("storm").resolve("core").resolve("stage");
    }

    /** Keep in sync with {@code io.pzstorm.storm.StormCoreUpdate#stagedPath}. */
    static Path stagedPath(String sha256) {
        return stageDir().resolve(sha256.substring(0, 16)).resolve(JAR_NAME);
    }

    private static Path download(String url, String expectedSha256)
            throws IOException, InterruptedException {
        Files.createDirectories(stageDir());
        Path tmp = Files.createTempFile(stageDir(), ".download-", ".jar");
        try {
            CdnUpdate.downloadVerified(url, expectedSha256, tmp);
            return stage(tmp, expectedSha256);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** A racing game bootstrap stages the same bytes; the loser of the rename uses the winner's. */
    private static Path stage(Path verified, String sha256) throws IOException {
        Path target = stagedPath(sha256);
        if (Files.isRegularFile(target) && !Sha256.of(target).equalsIgnoreCase(sha256)) {
            LauncherStage.deleteRecursively(target.getParent());
        }
        if (Files.isRegularFile(target)) {
            return target;
        }
        Path tmpDir = Files.createTempDirectory(stageDir(), ".tmp-");
        Files.copy(verified, tmpDir.resolve(JAR_NAME), StandardCopyOption.REPLACE_EXISTING);
        try {
            LauncherStage.move(tmpDir, target.getParent());
        } catch (IOException e) {
            LauncherStage.deleteRecursively(tmpDir);
            if (!Files.isRegularFile(target)) {
                throw e;
            }
        }
        return target;
    }
}
