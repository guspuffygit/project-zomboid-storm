package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.event.core.SubscribeEvent;
import io.pzstorm.storm.event.lua.OnServerWorkshopItemsEvent;
import io.pzstorm.storm.event.zomboid.OnLoadModsEvent;
import io.pzstorm.storm.util.StormEnv;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import zombie.ZomboidFileSystem;
import zombie.core.znet.SteamWorkshop;
import zombie.gameStates.ChooseGameInfo;
import zombie.gameStates.ConnectToServerState;
import zombie.network.GameClient;
import zombie.util.ResettableLazyValue;

/**
 * Pins every server-required mod id to the copy inside the <i>server's own</i> workshop items,
 * making that the copy the client checksums and loads — always.
 *
 * <p>Vanilla resolves a mod id to a folder with a global first-wins walk over <b>every</b>
 * installed workshop item ({@code ZomboidFileSystem.getAllModFolders} → {@code
 * ChooseGameInfo.getModDetails} → {@code setModIdToDir}, a {@code putIfAbsent}). When an unrelated
 * local item — a mega-pack, an old re-upload — ships a mod id the server also requires, Steam's
 * enumeration order decides which copy wins. The loser is silent; the symptom is a join-time
 * checksum kick naming a file inside the wrong item, unfixable from the UI.
 *
 * <p>The authoritative mapping is in the login payload: {@code ConnectToServerState} receives the
 * server's workshop item list in {@code WorkshopInit}, and {@code
 * LuaEventManager.triggerEvent("OnServerWorkshopItems", "Success")} fires on every Steam-mode
 * connect (even with zero items) right after the items are installed/updated and right before
 * {@code CheckMods} resolves mod dirs. This handler captures the item list there, scans each item's
 * {@code mods/} folder for mod ids, hoists those folders to the front of the installed-item search
 * order, and force-writes {@code modIdToDir} so the server's copies win. Re-applied on every {@code
 * OnLoadModsEvent} (fired at {@code loadMods(List)} entry) because connect-time {@code
 * ZomboidFileSystem.Reset()} clears the map and nulls the folder list.
 *
 * <p>Vanilla's {@code validatePrefix} rejects any mod dir outside {@code modFolders}, the cache dir
 * and the game dir, and the {@code ChooseGameInfo.Mod} constructor runs that check. Every pinned
 * dir therefore also goes into {@code modFolders}, and the cached prefix list is rebuilt; see
 * {@link #admitPinnedFolders}.
 *
 * <p>Mods the server requires that live outside its workshop items (Zomboid/mods installs, staged
 * dev folders, translation mods) are untouched — they still resolve through the vanilla walk.
 *
 * <p>When a pin <i>overrides</i> an existing entry, the boot pass (see {@link StormJoinPrewarm})
 * loaded content from the wrong folder; {@link StormFastResetLua} consults {@link
 * #bootResolutionCorrected()} and declines the fast path so the vanilla reload rebuilds from the
 * corrected mapping. Every failure here is soft: vanilla resolution stands and the join proceeds
 * exactly as it would without Storm.
 */
public final class StormServerModDirs {

    /** Server mod-id → mod root dir inside a server workshop item; rebuilt on every connect. */
    private static volatile Map<String, String> serverModDirs = Map.of();

    /**
     * Old mod id → current id, for every {@code renamedFromId} a pinned mod declares; seeded into
     * vanilla's rename map on every pin.
     */
    private static volatile Map<String, String> serverRenames = Map.of();

    /** Install roots of the server's own workshop items — the copies that must win every tie. */
    private static volatile List<Path> serverItemFolders = List.of();

    /**
     * Set when a pin replaced a different existing {@code modIdToDir} entry — the boot-time walk
     * resolved a server mod to a non-server copy, so boot-loaded content is suspect. Sticky for the
     * process: the fast ResetLua path is only ever available to the first connect anyway.
     */
    private static volatile boolean bootResolutionCorrected;

    private StormServerModDirs() {}

    /** True when a boot-time mod-dir resolution had to be corrected at connect time. */
    public static boolean bootResolutionCorrected() {
        return bootResolutionCorrected;
    }

    /**
     * "Success" fires exactly once per Steam-mode connect, after every server item is installed and
     * current, before {@code CheckMods} runs the first connect-time resolution.
     */
    @SubscribeEvent
    public static void onServerWorkshopItems(OnServerWorkshopItemsEvent event) {
        try {
            if (StormEnv.isStormServer() || !"Success".equals(event.state)) {
                return;
            }
            List<Long> itemIds = connectItemIds();
            List<Path> itemFolders = itemInstallFolders(itemIds);
            Pins pins = scanItems(itemFolders);
            Map<String, String> dirs = pins.dirs();
            if (StormEnv.isStormLocal()) {
                preferStaged(dirs);
            }
            serverItemFolders = itemFolders;
            serverModDirs = dirs;
            serverRenames = pins.renames();
            if (dirs.isEmpty()) {
                return;
            }
            apply(dirs);
            LOGGER.info(
                    "Pinned {} mod dir(s) to the server's {} workshop item(s)",
                    dirs.size(),
                    itemIds.size());
        } catch (Throwable t) {
            LOGGER.error("Could not pin server workshop mod dirs — vanilla resolution stands", t);
        }
    }

    /**
     * {@code loadMods(List)} entry — re-pin after connect-time {@code ZomboidFileSystem.Reset()}
     * wiped {@code modIdToDir}, before this load resolves anything. The {@code GameClient.client}
     * gate keeps menu/SP loads (where vanilla takes the non-client branch) on vanilla resolution.
     */
    @SubscribeEvent
    public static void onLoadMods(OnLoadModsEvent event) {
        try {
            Map<String, String> dirs = serverModDirs;
            if (dirs.isEmpty() || !GameClient.client) {
                return;
            }
            apply(dirs);
        } catch (Throwable t) {
            LOGGER.error("Could not re-pin server workshop mod dirs", t);
        }
    }

    /**
     * Under {@code -DstormType=local} a mod staged in {@code Zomboid/Workshop} is the build under
     * test, so its folder replaces the pin of the published item that carries the same id.
     */
    private static void preferStaged(Map<String, String> dirs) {
        for (String stage : SteamWorkshop.instance.getStageFolders()) {
            Path modsDir = Path.of(stage, "Contents", "mods");
            if (!Files.isDirectory(modsDir)) {
                continue;
            }
            try (DirectoryStream<Path> mods =
                    Files.newDirectoryStream(modsDir, Files::isDirectory)) {
                for (Path modDir : mods) {
                    String modId = readModId(modDir);
                    if (modId == null) {
                        continue;
                    }
                    String staged = modDir.toAbsolutePath().toString();
                    String pinned = dirs.replace(modId, staged);
                    if (pinned != null && !pinned.equals(staged)) {
                        LOGGER.info(
                                "Local build of mod '{}' at {} replaces {}", modId, staged, pinned);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("Could not scan staged mods dir {}: {}", modsDir, e.toString());
            }
        }
    }

    /** The item ids the server sent in the login payload, in the server's order. */
    private static List<Long> connectItemIds() throws ReflectiveOperationException {
        List<Long> ids = new ArrayList<>();
        ConnectToServerState state = ConnectToServerState.instance;
        if (state == null) {
            return ids;
        }
        Field itemsField = ConnectToServerState.class.getDeclaredField("workshopItems");
        itemsField.setAccessible(true);
        for (Object item : (List<?>) itemsField.get(state)) {
            Field idField = item.getClass().getDeclaredField("id");
            idField.setAccessible(true);
            ids.add(idField.getLong(item));
        }
        return ids;
    }

    private static List<Path> itemInstallFolders(List<Long> itemIds) {
        List<Path> folders = new ArrayList<>();
        for (long itemId : itemIds) {
            String folder = SteamWorkshop.instance.GetItemInstallFolder(itemId);
            if (folder == null || folder.isEmpty()) {
                LOGGER.warn("Server workshop item {} has no install folder — not pinning", itemId);
                continue;
            }
            Path path = Path.of(folder);
            if (Files.isDirectory(path)) {
                folders.add(path);
            }
        }
        return folders;
    }

    /**
     * What a scan of the server's items pins.
     *
     * @param dirs current mod id → mod root dir
     * @param renames old mod id → current mod id
     */
    record Pins(Map<String, String> dirs, Map<String, String> renames) {}

    /**
     * Scans every mod folder under the given items' {@code mods/} dirs. First item wins a duplicate
     * id, mirroring the server's own item order.
     *
     * <p>Each dir is pinned under exactly one id, the one vanilla reads for it. {@code
     * ZomboidFileSystem.getModIdForFile} answers "which mod owns this Lua file" with the first
     * {@code modIdToDir} entry whose dir contains the file, so a second id on the same dir lets the
     * wrong one become the file's owner. {@code getModStorage()} then throws {@code
     * SecurityException}, and the legacy file functions store under the wrong id.
     *
     * <p>A mod's {@code renamedFromId} ids go to vanilla's rename map instead (see {@link
     * #seedRenames}), so an old id resolves to the server's copy and not to whichever local item
     * vanilla's rename lookup read first. An id that is some pinned mod's current id is never
     * treated as an old one.
     */
    static Pins scanItems(List<Path> itemFolders) {
        Map<String, String> dirs = new LinkedHashMap<>();
        Map<String, String> renames = new LinkedHashMap<>();
        for (Path itemFolder : itemFolders) {
            Path modsDir = itemFolder.resolve("mods");
            if (!Files.isDirectory(modsDir)) {
                continue;
            }
            try (DirectoryStream<Path> mods =
                    Files.newDirectoryStream(modsDir, Files::isDirectory)) {
                for (Path modDir : mods) {
                    String modId = readModId(modDir);
                    if (modId == null) {
                        continue;
                    }
                    dirs.putIfAbsent(modId, modDir.toAbsolutePath().toString());
                    for (String renamedFromId : readRenamedFromIds(modDir)) {
                        renames.putIfAbsent(renamedFromId, modId);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("Could not scan workshop item mods dir {}: {}", modsDir, e.toString());
            }
        }
        renames.keySet().removeAll(dirs.keySet());
        return new Pins(dirs, renames);
    }

    /**
     * The id vanilla gives this mod dir, or null when vanilla would not load it. Old ids left in
     * other {@code mod.info} files of the dir (a B41 root file, an older version dir) are ignored.
     */
    static String readModId(Path modDir) {
        List<String> ids = readModInfoValues(modDir, "id=");
        return ids.isEmpty() ? null : ids.get(ids.size() - 1);
    }

    /** Every {@code renamedFromId=} vanilla reads for this mod dir. */
    static List<String> readRenamedFromIds(Path modDir) {
        return readModInfoValues(modDir, "renamedFromId=");
    }

    /**
     * The one {@code mod.info} that {@code ChooseGameInfo.readModInfoAux} reads for a mod dir. That
     * is the file in the version dir for the running game, else the one in {@code common/}.
     */
    private static Path activeModInfo(Path modDir) {
        String versionDir = ZomboidFileSystem.instance.getModVersionDirName(modDir);
        Path versioned = modDir.resolve(versionDir).resolve("mod.info");
        if (Files.isRegularFile(versioned)) {
            return versioned;
        }
        Path common = modDir.resolve("common").resolve("mod.info");
        return Files.isRegularFile(common) ? common : null;
    }

    private static List<String> readModInfoValues(Path modDir, String key) {
        List<String> values = new ArrayList<>();
        Path modInfo = activeModInfo(modDir);
        if (modInfo == null) {
            return values;
        }
        try {
            String content = new String(Files.readAllBytes(modInfo), StandardCharsets.UTF_8);
            for (String line : content.split("\r?\n")) {
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                if (line.startsWith(key)) {
                    String value = line.substring(key.length()).trim();
                    if (!value.isEmpty() && !values.contains(value)) {
                        values.add(value);
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Could not read {}: {}", modInfo, e.toString());
        }
        return values;
    }

    /**
     * Force-writes the pins into {@code ZomboidFileSystem.modIdToDir}. Reflective because the only
     * public mutator is a {@code putIfAbsent} that cannot displace a wrong entry the boot walk
     * already made.
     */
    private static void apply(Map<String, String> dirs) throws ReflectiveOperationException {
        hoistServerItemFolders();
        admitPinnedFolders(dirs.values());
        frontPinnedFolders(dirs.values());
        clearModCaches();
        seedRenames(serverRenames);
        Field mapField = ZomboidFileSystem.class.getDeclaredField("modIdToDir");
        mapField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, String> modIdToDir =
                (Map<String, String>) mapField.get(ZomboidFileSystem.instance);
        for (Map.Entry<String, String> entry : dirs.entrySet()) {
            String existing = modIdToDir.get(entry.getKey());
            if (existing != null && new File(existing).equals(new File(entry.getValue()))) {
                continue;
            }
            modIdToDir.put(entry.getKey(), entry.getValue());
            if (existing != null) {
                bootResolutionCorrected = true;
                LOGGER.warn(
                        "Mod '{}' had resolved to {} — overriding with the server's workshop item"
                                + " copy {}",
                        entry.getKey(),
                        existing,
                        entry.getValue());
            }
        }
    }

    /**
     * Moves the mod folders that belong to the server's own workshop items to the front of the
     * Steam-installed run of {@code ZomboidFileSystem.modFolders}.
     *
     * <p>Pinning {@code modIdToDir} is only half a fix, because two consumers disagree about where
     * a mod lives. {@code LuaManager.LoadDirBase} <i>walks</i> the folder reported by {@code
     * ChooseGameInfo.getAvailableModDetails(id)} but <i>resolves</i> every file it finds through
     * {@code activeFileMap}, which {@code loadMod} builds from {@code modIdToDir}. {@code
     * ChooseGameInfo.readModInfo} settles a duplicate-id tie by position in {@code
     * getAllModFolders()}, so a pin that is not reflected in that order gets re-derived back to the
     * shadowing copy on the next cache miss. The walk then yields a file only the shadowing copy
     * ships, {@code getAbsolutePath} returns null, and {@code ResetLua} dies on {@code couldn't
     * find "…"} — which leaves Lua half-built and the client on a blank screen. Correcting the
     * order instead makes every consumer agree, so a later re-derivation is harmless.
     *
     * <p>Only Steam-installed entries move here. {@link #frontPinnedFolders} then puts the pinned
     * dirs ahead of everything else, staged folders included.
     */
    private static void hoistServerItemFolders() throws ReflectiveOperationException {
        List<Path> serverItems = serverItemFolders;
        if (serverItems.isEmpty()) {
            return;
        }
        // force the lazy build so we reorder the very list vanilla goes on to use
        ZomboidFileSystem.instance.getAllModFolders(new ArrayList<>());
        Field foldersField = ZomboidFileSystem.class.getDeclaredField("modFolders");
        foldersField.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> modFolders = (List<String>) foldersField.get(ZomboidFileSystem.instance);
        if (modFolders == null) {
            return;
        }
        List<Path> installedRoots = installedItemRoots();
        if (installedRoots.isEmpty()) {
            return;
        }
        List<Path> serverRoots = new ArrayList<>();
        for (Path item : serverItems) {
            serverRoots.add(normalize(item.toString()));
        }
        List<Integer> slots = new ArrayList<>();
        List<String> serverCopies = new ArrayList<>();
        List<String> others = new ArrayList<>();
        for (int i = 0; i < modFolders.size(); i++) {
            String folder = modFolders.get(i);
            if (!isUnder(normalize(folder), installedRoots)) {
                continue;
            }
            slots.add(i);
            (isUnder(normalize(folder), serverRoots) ? serverCopies : others).add(folder);
        }
        if (serverCopies.isEmpty() || others.isEmpty()) {
            return;
        }
        int slot = 0;
        for (String folder : serverCopies) {
            modFolders.set(slots.get(slot++), folder);
        }
        for (String folder : others) {
            modFolders.set(slots.get(slot++), folder);
        }
        LOGGER.info(
                "Hoisted {} server workshop mod folder(s) ahead of {} other installed folder(s)",
                serverCopies.size(),
                others.size());
    }

    /**
     * Moves every pinned dir to the front of {@code ZomboidFileSystem.modFolders}, keeping relative
     * order on both sides.
     *
     * <p>A {@code getModDetails} call for an id that is not installed re-reads every mod folder,
     * and {@code readModInfo} replaces a cached {@code Mod} with any same-id copy that sits earlier
     * in the folder list. Since 42.23 {@code getActivatedMods():contains(id)} makes that call, so
     * mods trigger it mid-load. A staged {@code Zomboid/Workshop} copy ahead of the pinned dir then
     * takes over the {@code ChooseGameInfo} entry while {@code modIdToDir} keeps the pin, and
     * {@code LoadDirBase} dies on {@code couldn't find} for any file only the staged copy ships.
     *
     * @return how many dirs moved ahead of an unpinned folder
     */
    static int frontPinnedFolders(Collection<String> pinnedDirs)
            throws ReflectiveOperationException {
        Field foldersField = ZomboidFileSystem.class.getDeclaredField("modFolders");
        foldersField.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> modFolders = (List<String>) foldersField.get(ZomboidFileSystem.instance);
        if (modFolders == null) {
            return 0;
        }
        Set<Path> pinned = new HashSet<>();
        for (String dir : pinnedDirs) {
            pinned.add(normalize(dir));
        }
        List<String> front = new ArrayList<>();
        List<String> rest = new ArrayList<>();
        int moved = 0;
        for (String folder : modFolders) {
            if (pinned.contains(normalize(folder))) {
                front.add(folder);
                if (!rest.isEmpty()) {
                    moved++;
                }
            } else {
                rest.add(folder);
            }
        }
        if (moved > 0) {
            modFolders.clear();
            modFolders.addAll(front);
            modFolders.addAll(rest);
        }
        return moved;
    }

    /**
     * Appends every pinned dir that no {@code modFolders} entry covers, then drops vanilla's cached
     * {@code allowedPrefixes} so the next {@code validatePrefix} sees them.
     *
     * <p>A pinned dir is missing from {@code modFolders} when Steam's installed-item list leaves
     * out a server item. On one client with ~275 subscribed items the list came back empty and the
     * game also crashed natively inside that call. Without the dir in the list, {@code
     * validatePrefix} throws {@code Invalid prefix found} when {@code loadMod} builds the {@code
     * Mod}, and the join stops. The prefix list is reset even when nothing was appended, because a
     * check that ran between {@code ZomboidFileSystem.Reset()} and this re-pin cached a list
     * without the dirs appended last time. {@code resetModFolders()} would also null {@code
     * modFolders} and drop the appended dirs, so only the prefix cache is reset.
     *
     * @return how many dirs were appended
     */
    static int admitPinnedFolders(Collection<String> pinnedDirs)
            throws ReflectiveOperationException {
        ZomboidFileSystem.instance.getAllModFolders(new ArrayList<>());
        Field foldersField = ZomboidFileSystem.class.getDeclaredField("modFolders");
        foldersField.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> modFolders = (List<String>) foldersField.get(ZomboidFileSystem.instance);
        int added = 0;
        if (modFolders != null) {
            List<Path> covered = new ArrayList<>();
            for (String folder : modFolders) {
                covered.add(normalize(folder));
            }
            for (String dir : pinnedDirs) {
                Path path = normalize(dir);
                if (!isUnder(path, covered)) {
                    modFolders.add(dir);
                    covered.add(path);
                    added++;
                }
            }
        }
        Field prefixesField = ZomboidFileSystem.class.getDeclaredField("allowedPrefixes");
        prefixesField.setAccessible(true);
        ((ResettableLazyValue<?>) prefixesField.get(ZomboidFileSystem.instance)).reset();
        if (added > 0) {
            LOGGER.warn(
                    "Steam's installed-item list omits {} server mod folder(s); added them to the"
                            + " mod folder list so vanilla accepts them",
                    added);
        }
        return added;
    }

    /** Install roots of every subscribed workshop item, normalized for prefix tests. */
    private static List<Path> installedItemRoots() {
        List<Path> roots = new ArrayList<>();
        String[] folders = SteamWorkshop.instance.GetInstalledItemFolders();
        if (folders == null) {
            return roots;
        }
        for (String folder : folders) {
            if (folder != null && !folder.isEmpty()) {
                roots.add(normalize(folder));
            }
        }
        return roots;
    }

    /** Same normalization {@code ZomboidFileSystem.normalizeToPath} applies to allowed prefixes. */
    private static Path normalize(String path) {
        return Path.of(
                Path.of(path)
                        .normalize()
                        .toAbsolutePath()
                        .normalize()
                        .toString()
                        .toLowerCase(Locale.ROOT));
    }

    private static boolean isUnder(Path candidate, List<Path> roots) {
        for (Path root : roots) {
            if (candidate.startsWith(root)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Drops every cached {@code ChooseGameInfo.Mod} and the rename map built from them. Wholesale
     * rather than per corrected id: the caches are keyed by mod id but the objects carry a folder,
     * and any id the shadowing pack also ships was resolved under the pre-hoist order.
     */
    private static void clearModCaches() throws ReflectiveOperationException {
        Field modsField = ChooseGameInfo.class.getDeclaredField("Mods");
        modsField.setAccessible(true);
        ((Map<?, ?>) modsField.get(null)).clear();
        Field missingField = ChooseGameInfo.class.getDeclaredField("MissingMods");
        missingField.setAccessible(true);
        ((Set<?>) missingField.get(null)).clear();
        try {
            Field renamedField = ChooseGameInfo.class.getDeclaredField("RENAMED_MOD_IDS");
            renamedField.setAccessible(true);
            ((Map<?, ?>) renamedField.get(null)).clear();
        } catch (NoSuchFieldException e) {

            // builds before 42.23.0-RC4 have no mod renames
        }
    }

    /**
     * Writes the pinned mods' renames into {@code ChooseGameInfo.RENAMED_MOD_IDS}. Vanilla fills
     * that map with {@code putIfAbsent} as it reads mod folders, so an entry written here first
     * decides which current id an old id resolves to.
     */
    static void seedRenames(Map<String, String> renames) throws ReflectiveOperationException {
        if (renames.isEmpty()) {
            return;
        }
        try {
            Field renamedField = ChooseGameInfo.class.getDeclaredField("RENAMED_MOD_IDS");
            renamedField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, String> renamedModIds = (Map<String, String>) renamedField.get(null);
            renamedModIds.putAll(renames);
        } catch (NoSuchFieldException e) {

            // builds before 42.23.0-RC4 have no mod renames
        }
    }

    // test hook: pins and the correction flag are process-global
    static void resetForTests() {
        serverModDirs = Map.of();
        serverRenames = Map.of();
        serverItemFolders = List.of();
        bootResolutionCorrected = false;
    }
}
