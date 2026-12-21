package io.pzstorm.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Storm mods the player runs on their own client, whatever the server lists. The launcher downloads
 * each mod's workshop item and tells Storm to load the mod's java next to the server's mods. The
 * game's own mod list still comes from the server, so the game loads none of these mods' Lua or
 * media files.
 */
public final class ClientMods {

    /** One mod of one workshop item. */
    public record Entry(String workshopItem, String modId) {

        public String line() {
            return workshopItem + " " + modId;
        }
    }

    /**
     * Mod ids a client loads on top of the server's list. Keep in sync with {@code
     * io.pzstorm.storm.core.StormWorkshopModGate#CLIENT_MODS_PROPERTY}.
     */
    public static final String PROPERTY = "storm.workshop.mods.client";

    /** The first Storm core that reads {@link #PROPERTY}. */
    public static final String MIN_STORM = "2.17.11";

    /** ProjectZomboid64.exe dies on a single argument of about 1 KB. */
    static final int MAX_ARG_LENGTH = 900;

    private static final Pattern LINE = Pattern.compile("(\\d+)[\\s=:,]+([^;]+)");

    private ClientMods() {}

    /** Reads a {@code <workshop id> <mod id>} line, or returns null when it is not one. */
    public static Entry parse(String line) {
        Matcher matcher = LINE.matcher(line.trim());
        if (!matcher.matches()) {
            return null;
        }
        String modId = matcher.group(2).trim();
        return modId.isEmpty() ? null : new Entry(matcher.group(1), modId);
    }

    /** The player's own list, then the mods the launcher's options turn on. No mod id twice. */
    public static List<Entry> active(LauncherConfig config) {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String line : config.clientMods) {
            Entry entry = parse(line);
            if (entry != null && seen.add(entry.modId())) {
                entries.add(entry);
            }
        }
        if (config.vulkanRenderer && seen.add(VulkanRenderer.MOD.modId())) {
            entries.add(VulkanRenderer.MOD);
        }
        return entries;
    }

    /** Null when the Storm that will load reads the client mod list, else why it cannot. */
    static String blocker(StormInstallVersion.Installed storm) {
        if (storm == null || storm.snapshot()) {
            return null;
        }
        if (StaleStormJarCleanup.compareDottedNumeric(storm.stormVersion(), MIN_STORM) >= 0) {
            return null;
        }
        return "Client mods need Storm "
                + MIN_STORM
                + " or newer and this install has "
                + storm.stormVersion()
                + ", so the game starts without them.";
    }

    /**
     * The {@code -D} argument that loads {@code entries}, or null for none. Mods that would push
     * the argument past {@link #MAX_ARG_LENGTH} are left out and named in {@code warnings}.
     */
    static String launchArg(List<Entry> entries, List<String> warnings) {
        StringBuilder arg = new StringBuilder("-D" + PROPERTY + "=");
        int prefix = arg.length();
        List<String> dropped = new ArrayList<>();
        for (Entry entry : entries) {
            int separator = arg.length() > prefix ? 1 : 0;
            if (arg.length() + separator + entry.modId().length() > MAX_ARG_LENGTH) {
                dropped.add(entry.modId());
                continue;
            }
            if (separator == 1) {
                arg.append(';');
            }
            arg.append(entry.modId());
        }
        if (!dropped.isEmpty()) {
            warnings.add("The client mod list is too long, so these mods do not load: " + dropped);
        }
        return arg.length() > prefix ? arg.toString() : null;
    }

    /**
     * Subscribes to and downloads every workshop item that is missing, and with {@code
     * checkForUpdate} also the ones the workshop has a newer version of. A join leaves updates to
     * its own stale scan. Never stops a launch, because the game runs without these mods.
     */
    public static void ensureInstalled(LauncherConfig config, boolean checkForUpdate)
            throws InterruptedException {
        List<Entry> entries = active(config);
        if (entries.isEmpty()) {
            return;
        }
        try {
            Set<String> wanted = new LinkedHashSet<>();
            Set<String> installed = new LinkedHashSet<>();
            for (Entry entry : entries) {
                (isInstalled(config, entry) ? installed : wanted).add(entry.workshopItem());
            }
            installed.removeAll(wanted);
            if (checkForUpdate && !installed.isEmpty()) {
                WorkshopStaleScan.Scan scan =
                        WorkshopStaleScan.run(config, new ArrayList<>(installed));
                for (String item : installed) {
                    if (!scan.isCurrent(item)) {
                        wanted.add(item);
                    }
                }
            }
            if (wanted.isEmpty()) {
                return;
            }
            Log.info("Getting client mods (workshop items " + wanted + ") ...");
            WorkshopUpdate.Result result = WorkshopUpdate.run(config, new ArrayList<>(wanted));
            if (!result.allOk) {
                Log.warn(
                        "Steam did not finish the client mod download. The game starts with"
                                + " what is installed.");
            }
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            Log.warn("Could not get the client mods: " + e);
        }
    }

    static boolean isInstalled(LauncherConfig config, Entry entry) {
        Path dir = WorkshopStaleScan.findItemContentDir(config, entry.workshopItem());
        return dir != null && Files.isDirectory(dir.resolve("mods").resolve(entry.modId()));
    }
}
