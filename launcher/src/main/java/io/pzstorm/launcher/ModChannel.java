package io.pzstorm.launcher;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Mod builds published to the CDN. A workshop mod whose {@code mod.info} carries a {@code
 * stormSource} line can be newer on the CDN than on the workshop. The highest version among the
 * workshop copy, the downloaded builds and the published build loads, and the workshop copy wins a
 * tie.
 *
 * <p>Every failure leaves the workshop copy or a higher downloaded build in place, and never stops
 * the launch.
 */
final class ModChannel {

    /** The only place a mod may be fetched from. */
    static final String TRUSTED_PREFIX = "https://guspuffy.com/storm/mods/";

    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration MANIFEST_TIMEOUT = Duration.ofSeconds(8);
    private static final Duration BUILD_TIMEOUT = Duration.ofMinutes(2);

    private final String prefix;
    private final Path zomboidDir;
    private final ModBuildStore store;
    private final Duration manifestTimeout;
    private final Duration buildTimeout;

    ModChannel() {
        this(TRUSTED_PREFIX, LauncherPaths.zomboidDir(), MANIFEST_TIMEOUT, BUILD_TIMEOUT);
    }

    ModChannel(String prefix, Path zomboidDir, Duration manifestTimeout, Duration buildTimeout) {
        this.prefix = prefix;
        this.zomboidDir = zomboidDir;
        this.store = new ModBuildStore(zomboidDir.resolve("storm").resolve("mods"));
        this.manifestTimeout = manifestTimeout;
        this.buildTimeout = buildTimeout;
    }

    /**
     * Updates the joined server's mods from the CDN. Returns the folder of mods the game has to
     * load in place of their workshop copies, or null. Never throws.
     */
    static Path prepareJoin(LauncherConfig config, JoinFlow.ServerRequirements required) {
        List<String> items =
                required.workshopItems == null
                        ? new ArrayList<>()
                        : new ArrayList<>(required.workshopItems);
        List<String> mods =
                required.mods == null ? new ArrayList<>() : new ArrayList<>(required.mods);
        for (ClientMods.Entry entry : ClientMods.active(config)) {
            // the player's own mods get their CDN builds on every server, and an empty item
            // list already searches every installed item
            if (!items.isEmpty()) {
                items.add(entry.workshopItem());
            }
            mods.add(entry.modId());
        }
        if (mods.isEmpty()) {
            return null;
        }
        return prepare(config, items, mods);
    }

    /**
     * Returns the folder of already downloaded mods that are higher than their workshop copies, or
     * null. Fetches nothing. Never throws.
     */
    static Path preparePlainStart(LauncherConfig config) {
        return prepare(config, null, null);
    }

    private static Path prepare(
            LauncherConfig config, List<String> serverItems, List<String> serverMods) {
        try {
            Path gameDir = config.resolveGameDir();
            Path bootstrapDir = config.resolveBootstrapDir(gameDir);
            if (bootstrapDir == null) {
                return null;
            }
            Path workshopDir = GameLaunch.workshopContentDir(config, bootstrapDir);
            StormInstallVersion.Installed storm = StormInstallVersion.find(bootstrapDir);
            if (workshopDir == null || storm == null) {
                return null;
            }
            ModBuild.Target target =
                    new ModBuild.Target(
                            storm.pzVersion(),
                            storm.stormVersion(),
                            platform(config.resolveJvm(gameDir)));
            ModChannel channel = new ModChannel();
            return serverMods == null
                    ? channel.plainStart(workshopDir, target)
                    : channel.join(workshopDir, serverItems, serverMods, target);
        } catch (Exception e) {
            Log.warn("Mod updates from the CDN are off for this launch: " + e);
            return null;
        }
    }

    Path join(
            Path workshopDir,
            Collection<String> serverItems,
            Collection<String> serverMods,
            ModBuild.Target target) {
        Collection<String> items =
                serverItems.isEmpty() ? ModCopy.workshopItemIds(workshopDir) : serverItems;
        Map<String, ModCopy> copies =
                ModCopy.inWorkshopItems(workshopDir, items, target.pzVersion());
        Set<String> enabled = new HashSet<>();
        for (String mod : serverMods) {
            enabled.add(mod.replace("\\", "").trim());
        }
        copies.keySet().retainAll(enabled);
        return select(copies, target, true);
    }

    Path plainStart(Path workshopDir, ModBuild.Target target) {
        if (store.isEmpty()) {
            return null;
        }
        List<String> items = ModCopy.workshopItemIds(workshopDir);
        return select(
                ModCopy.inWorkshopItems(workshopDir, items, target.pzVersion()), target, false);
    }

    private Path select(Map<String, ModCopy> copies, ModBuild.Target target, boolean fetch) {
        copies.values().removeIf(copy -> copy.source() == null);
        if (copies.isEmpty()) {
            return null;
        }
        Set<String> local = ModCopy.localIds(zomboidDir, target.pzVersion());
        SortedMap<String, ModBuild> winners = new TreeMap<>();
        for (ModCopy copy : copies.values()) {
            if (!isEligible(copy, local)) {
                continue;
            }
            String installed = copy.hasJar() ? copy.version() : null;
            if (fetch) {
                update(copy.id(), installed, target);
                if (Thread.currentThread().isInterrupted()) {
                    return null;
                }
            }
            ModBuild downloaded = store.best(copy.id(), target);
            if (downloaded != null && isHigher(downloaded.version(), installed)) {
                winners.put(copy.id(), downloaded);
            }
        }
        Path set = assemble(winners, target);
        store.sweep(set);
        return set;
    }

    private boolean isEligible(ModCopy copy, Set<String> local) {
        if (local.contains(copy.id())) {
            Log.info(
                    copy.id()
                            + " has a copy in the Zomboid mods or Workshop folder, so the launcher"
                            + " leaves it alone.");
            return false;
        }
        if (!isTrustedSource(copy)) {
            Log.warn(copy.id() + " names an update source that is not allowed: " + copy.source());
            return false;
        }
        if (copy.hasJar() && !ModCopy.isVersion(copy.version())) {
            Log.warn(
                    copy.id()
                            + " has no usable modversion, so its workshop copy loads: "
                            + copy.version());
            return false;
        }
        return true;
    }

    private boolean isTrustedSource(ModCopy copy) {
        if (!ModBuild.isModId(copy.id())) {
            return false;
        }
        String expected = prefix + copy.id();
        return copy.source().equals(expected) || copy.source().equals(expected + "/");
    }

    private void update(String modId, String installed, ModBuild.Target target) {
        try {
            ModBuild published = published(modId, target);
            if (published == null || !isHigher(published.version(), installed)) {
                return;
            }
            ModBuild downloaded = store.best(modId, target);
            if (downloaded != null && !isHigher(published.version(), downloaded.version())) {
                return;
            }
            Log.info("Downloading " + modId + " " + published.version() + "...");
            long deadline = System.nanoTime() + buildTimeout.toNanos();
            try (HttpClient client = client()) {
                try {
                    store.download(
                            modId,
                            published,
                            (file, tmp) -> fetchFile(client, modId, file, tmp, deadline));
                } finally {
                    client.shutdownNow();
                }
            }
            Log.info(modId + " " + published.version() + " downloaded.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.warn("Could not update " + modId + " from the CDN: " + e);
        }
    }

    private ModBuild published(String modId, ModBuild.Target target)
            throws IOException, InterruptedException {
        HttpRequest request =
                HttpRequest.newBuilder(URI.create(prefix + modId + "/manifest.json"))
                        .header("Cache-Control", "no-cache")
                        .build();
        byte[] body;
        try (HttpClient client = client()) {
            try {
                body =
                        send(
                                client,
                                request,
                                HttpResponse.BodyHandlers.limiting(
                                        HttpResponse.BodyHandlers.ofByteArray(),
                                        MAX_MANIFEST_BYTES),
                                manifestTimeout);
            } finally {
                client.shutdownNow();
            }
        }
        ModBuild best = null;
        for (ModBuild build : ModBuild.parse(modId, new String(body, StandardCharsets.UTF_8))) {
            if (build.suits(target)
                    && (best == null || CdnUpdate.isNewer(build.version(), best.version()))) {
                best = build;
            }
        }
        return best;
    }

    private void fetchFile(
            HttpClient client, String modId, ModBuild.FileEntry file, Path tmp, long deadline)
            throws IOException, InterruptedException {
        HttpRequest request =
                HttpRequest.newBuilder(URI.create(prefix + modId + "/files/" + file.sha256()))
                        .build();
        send(
                client,
                request,
                HttpResponse.BodyHandlers.limiting(
                        HttpResponse.BodyHandlers.ofFile(
                                tmp,
                                StandardOpenOption.WRITE,
                                StandardOpenOption.TRUNCATE_EXISTING),
                        file.size()),
                Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
    }

    /** Bounds the body too. HttpRequest.timeout only covers the wait for the headers. */
    private static <T> T send(
            HttpClient client,
            HttpRequest request,
            HttpResponse.BodyHandler<T> handler,
            Duration timeout)
            throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<T>> pending = client.sendAsync(request, handler);
        try {
            HttpResponse<T> response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode() + " from " + request.uri());
            }
            return response.body();
        } catch (TimeoutException e) {
            throw new IOException("Timed out reading " + request.uri());
        } catch (ExecutionException e) {
            throw new IOException("Could not read " + request.uri() + ": " + e.getCause());
        } finally {
            pending.cancel(true);
        }
    }

    private static HttpClient client() {
        return HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
    }

    private Path assemble(SortedMap<String, ModBuild> winners, ModBuild.Target target) {
        if (winners.isEmpty()) {
            return null;
        }
        try {
            Path set = store.assemble(winners, target.pzVersion());
            winners.forEach(
                    (id, build) -> Log.info(id + " " + build.version() + " loads from " + set));
            return set;
        } catch (IOException | RuntimeException e) {
            Log.warn("Could not prepare " + winners.keySet() + ": " + e);
            return null;
        }
    }

    /** A null {@code installed} means no copy can load, so any build is higher. */
    private static boolean isHigher(String candidate, String installed) {
        return installed == null || CdnUpdate.isNewer(candidate, installed);
    }

    /** The game JVM's platform. A Windows JVM can be started from WSL. */
    static String platform(Path jvm) {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String os =
                GameLaunch.isWindowsJvm(jvm)
                        ? "windows"
                        : osName.contains("mac") ? "macos" : "linux";
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return os + "-" + (arch.equals("aarch64") || arch.equals("arm64") ? "arm64" : "x64");
    }
}
