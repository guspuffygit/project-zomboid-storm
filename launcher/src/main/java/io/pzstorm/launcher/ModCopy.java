package io.pzstorm.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * One mod folder on disk, read the way {@code io.pzstorm.storm.core.StormModLoader} reads it: the
 * highest version folder the game accepts, its {@code mod.info} (or the root one), and whether a
 * jar sits directly in that folder.
 */
record ModCopy(String id, String version, String source, boolean hasJar, Path dir) {

    /** Names where the mod's newer builds are published. */
    static final String SOURCE_KEY = "stormSource";

    private static final Pattern VERSION_FOLDER =
            Pattern.compile("^(\\d{1,6})(?:\\.(\\d{1,6}))?(?:\\.\\d+)?$");
    private static final Pattern VERSION = Pattern.compile("\\d{1,9}(?:\\.\\d{1,9})*");

    static boolean isVersion(String version) {
        return version != null && VERSION.matcher(version).matches();
    }

    /** Null when Storm would not catalog the folder as a mod. */
    static ModCopy read(Path modDir, String pzVersion) throws IOException {
        if (!Files.isDirectory(modDir.resolve("common"))) {
            return null;
        }
        Path versionDir = bestVersionDir(modDir, pzVersion);
        Path info = versionDir == null ? null : versionDir.resolve("mod.info");
        if (info == null || !Files.isRegularFile(info)) {
            info = modDir.resolve("mod.info");
        }
        if (!Files.isRegularFile(info)) {
            return null;
        }
        Map<String, String> values = parseInfo(info);
        String id = values.get("id");
        if (id == null || !values.containsKey("name")) {
            return null;
        }
        return new ModCopy(
                id,
                values.get("modversion"),
                values.get(SOURCE_KEY),
                versionDir != null && containsJar(versionDir),
                modDir);
    }

    /**
     * Mod id to copy, over the {@code mods/} folders of the given workshop items. Storm picks among
     * items that share a mod id by folder order, so the highest version stands for all of them.
     */
    static Map<String, ModCopy> inWorkshopItems(
            Path workshopDir, Collection<String> itemIds, String pzVersion) {
        Map<String, ModCopy> copies = new LinkedHashMap<>();
        for (String itemId : itemIds) {
            for (Path modDir : subdirectories(workshopDir.resolve(itemId).resolve("mods"))) {
                ModCopy copy = readOrNull(modDir, pzVersion);
                if (copy != null) {
                    copies.merge(copy.id(), copy, ModCopy::higher);
                }
            }
        }
        return copies;
    }

    static List<String> workshopItemIds(Path workshopDir) {
        return subdirectories(workshopDir).stream()
                .map(dir -> dir.getFileName().toString())
                .toList();
    }

    /** Ids of the mods in {@code <Zomboid>/mods} and {@code <Zomboid>/Workshop}. */
    static Set<String> localIds(Path zomboidDir, String pzVersion) {
        List<Path> modDirs = new ArrayList<>(subdirectories(zomboidDir.resolve("mods")));
        for (Path project : subdirectories(zomboidDir.resolve("Workshop"))) {
            modDirs.addAll(subdirectories(project.resolve("Contents").resolve("mods")));
            modDirs.addAll(subdirectories(project.resolve("mods")));
        }
        Set<String> ids = new HashSet<>();
        for (Path modDir : modDirs) {
            ModCopy copy = readOrNull(modDir, pzVersion);
            if (copy != null) {
                ids.add(copy.id());
            }
        }
        return ids;
    }

    private static ModCopy higher(ModCopy a, ModCopy b) {
        if (a.hasJar() != b.hasJar()) {
            return a.hasJar() ? a : b;
        }
        return CdnUpdate.isNewer(b.version(), a.version()) ? b : a;
    }

    private static ModCopy readOrNull(Path modDir, String pzVersion) {
        try {
            return read(modDir, pzVersion);
        } catch (IOException | RuntimeException e) {
            Log.warn("Could not read the mod in " + modDir + ": " + e);
            return null;
        }
    }

    private static Map<String, String> parseInfo(Path info) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        new String(Files.readAllBytes(info), StandardCharsets.UTF_8)
                .lines()
                .map(line -> line.split("=", 2))
                .filter(parts -> parts.length == 2)
                .forEach(parts -> values.putIfAbsent(parts[0].trim(), parts[1].trim()));
        return values;
    }

    private static Path bestVersionDir(Path modDir, String pzVersion) throws IOException {
        Matcher game = VERSION_FOLDER.matcher(pzVersion);
        if (!game.matches()) {
            return null;
        }
        long limit = folderOrder(game);
        Path best = null;
        long bestOrder = -1;
        for (Path dir : subdirectories(modDir)) {
            Matcher folder = VERSION_FOLDER.matcher(dir.getFileName().toString());
            if (!folder.matches()) {
                continue;
            }
            long order = folderOrder(folder);
            if (order <= limit && order > bestOrder) {
                best = dir;
                bestOrder = order;
            }
        }
        return best;
    }

    private static long folderOrder(Matcher folder) {
        long minor = folder.group(2) == null ? 0 : Long.parseLong(folder.group(2));
        return Long.parseLong(folder.group(1)) * 1_000_000L + minor;
    }

    private static boolean containsJar(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.anyMatch(
                    file ->
                            file.getFileName().toString().endsWith(".jar")
                                    && Files.isRegularFile(file));
        }
    }

    private static List<Path> subdirectories(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.filter(Files::isDirectory).sorted().toList();
        } catch (IOException e) {
            Log.warn("Could not list " + dir + ": " + e);
            return List.of();
        }
    }
}
