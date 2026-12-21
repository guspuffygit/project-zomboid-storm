package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import zombie.ZomboidFileSystem;
import zombie.gameStates.ChooseGameInfo;

class StormServerModDirsTest {

    @TempDir Path tmp;

    private Path modDir(Path itemDir, String modName, String infoSubdir, String... infoLines)
            throws IOException {
        Path modDir = itemDir.resolve("mods").resolve(modName);
        Path infoDir = infoSubdir.isEmpty() ? modDir : modDir.resolve(infoSubdir);
        Files.createDirectories(infoDir);
        Files.write(
                infoDir.resolve("mod.info"),
                String.join("\n", infoLines).getBytes(StandardCharsets.UTF_8));
        return modDir;
    }

    @Test
    void readsIdFromCommonModInfo() throws IOException {
        Path mod = modDir(tmp, "TrueActionsDancing", "common", "name=TAD", "id=TrueActionsDancing");
        assertEquals("TrueActionsDancing", StormServerModDirs.readModId(mod));
    }

    @Test
    void readsIdFromVersionDirModInfo() throws IOException {
        Path mod = modDir(tmp, "SomeMod", "42.9", "id=SomeMod42");
        assertEquals("SomeMod42", StormServerModDirs.readModId(mod));
    }

    @Test
    void b41RootModInfoAloneYieldsNoId() throws IOException {
        Path mod = modDir(tmp, "OldMod", "", "id=OldMod");
        assertNull(StormServerModDirs.readModId(mod));
    }

    @Test
    void ignoresBomAndTrimsId() throws IOException {
        Path mod = modDir(tmp, "BomMod", "common", "\uFEFFid=BomMod  ");
        assertEquals("BomMod", StormServerModDirs.readModId(mod));
    }

    @Test
    void ignoresLinesMerelyContainingId() throws IOException {
        // vanilla only honors lines that START with id= — description=... id=Wrong must not match
        Path mod = modDir(tmp, "Tricky", "common", "description=has id=Wrong inside", "id=Right");
        assertEquals("Right", StormServerModDirs.readModId(mod));
    }

    @Test
    void missingOrIdlessModInfoYieldsNothing() throws IOException {
        Path noInfo = tmp.resolve("mods").resolve("Empty");
        Files.createDirectories(noInfo);
        assertNull(StormServerModDirs.readModId(noInfo));

        Path noId = modDir(tmp, "NoId", "common", "name=NoId");
        assertNull(StormServerModDirs.readModId(noId));
    }

    @Test
    void versionDirIdBeatsRootAndCommonIds() throws IOException {
        // Yaki's Hair Salon layout: B41 root mod.info keeps the old id, 42.0/ declares the B42 one
        Path mod = modDir(tmp, "Yaki's Hair Salon - BASE", "", "id=YakiHSBasegameTextureB41");
        modDir(tmp, "Yaki's Hair Salon - BASE", "42.0", "id=YakiHSBasegameTextureB42");
        modDir(tmp, "Yaki's Hair Salon - BASE", "common", "id=YakiHSBasegameTextureCommon");

        assertEquals("YakiHSBasegameTextureB42", StormServerModDirs.readModId(mod));
    }

    @Test
    void newestVersionDirUpToTheGameVersionDecidesTheId() throws IOException {
        // Better Containers layout: 42/ keeps the old id, every later version dir has the new one
        Path mod = modDir(tmp, "BetterContainers", "42", "id=REORDER_CONTAINERS");
        modDir(tmp, "BetterContainers", "42.13", "id=EURY_CONTAINERS");
        modDir(tmp, "BetterContainers", "999.0", "id=FROM_THE_FUTURE");

        assertEquals("EURY_CONTAINERS", StormServerModDirs.readModId(mod));
    }

    @Test
    void scanPinsADualIdModUnderItsCurrentIdOnly() throws IOException {
        Path item = tmp.resolve("3586216562");
        Path mod = modDir(item, "BetterContainers", "42", "id=REORDER_CONTAINERS");
        modDir(item, "BetterContainers", "42.13", "id=EURY_CONTAINERS");

        StormServerModDirs.Pins pins = StormServerModDirs.scanItems(List.of(item));

        assertEquals(Map.of("EURY_CONTAINERS", mod.toAbsolutePath().toString()), pins.dirs());
        assertTrue(pins.renames().isEmpty());
    }

    @Test
    void pinnedDualIdModOwnsItsLuaFilesUnderTheCurrentId() throws Exception {
        Path item = tmp.resolve("3586216562");
        Path mod = modDir(item, "BetterContainers", "42", "id=REORDER_CONTAINERS");
        modDir(item, "BetterContainers", "42.13", "id=EURY_CONTAINERS");
        String luaFile = mod.resolve("42.13/media/lua/client/Containers.lua").toString();
        ZomboidFileSystem fs = ZomboidFileSystem.instance;
        try {
            fs.resetModCaches();
            StormServerModDirs.scanItems(List.of(item)).dirs().forEach(fs::setModIdToDir);

            assertEquals("EURY_CONTAINERS", fs.getModIdForFile(luaFile));
        } finally {
            fs.resetModCaches();
        }
    }

    @Test
    void readsEveryRenamedFromId() throws IOException {
        Path mod =
                modDir(
                        tmp.resolve("1"),
                        "NewName",
                        "common",
                        "name=New",
                        "id=NewName",
                        "renamedFromId=OldName",
                        "renamedFromId= OlderName ");
        assertEquals(List.of("OldName", "OlderName"), StormServerModDirs.readRenamedFromIds(mod));
        assertEquals("NewName", StormServerModDirs.readModId(mod));
    }

    @Test
    void scanRoutesRenamedFromIdsToTheRenameMapAndNotToADir() throws IOException {
        Path item = tmp.resolve("100");
        Path mod = modDir(item, "NewName", "common", "id=NewName", "renamedFromId=OldName");

        StormServerModDirs.Pins pins = StormServerModDirs.scanItems(List.of(item));

        assertEquals(Map.of("NewName", mod.toAbsolutePath().toString()), pins.dirs());
        assertEquals(Map.of("OldName", "NewName"), pins.renames());
    }

    @Test
    void currentIdBeatsAnotherModsRenamedFromId() throws IOException {
        Path itemA = tmp.resolve("100");
        modDir(itemA, "NewName", "common", "id=NewName", "renamedFromId=Shared");
        Path itemB = tmp.resolve("200");
        Path shared = modDir(itemB, "Shared", "common", "id=Shared");

        StormServerModDirs.Pins pins = StormServerModDirs.scanItems(List.of(itemA, itemB));

        assertEquals(shared.toAbsolutePath().toString(), pins.dirs().get("Shared"));
        assertTrue(pins.renames().isEmpty());
    }

    @Test
    void seededRenameResolvesAnOldIdToThePinnedMod() throws Exception {
        Path pinned = modDir(tmp.resolve("steam/222"), "NewName", "common", "id=NewName");
        Path local =
                modDir(
                        tmp.resolve("steam/111"),
                        "Fork",
                        "common",
                        "id=Fork",
                        "renamedFromId=OldName");
        List<String> modFolders = new ArrayList<>(List.of(local.toString(), pinned.toString()));
        ZomboidFileSystem fs = ZomboidFileSystem.instance;
        Object savedFolders = field("modFolders").get(fs);
        Object savedCache = field("cacheDir").get(fs);
        ZomboidFileSystem.PZFolder base = fs.base;
        File savedAbsolute = base.absoluteFile;
        File savedCanonical = base.canonicalFile;
        URI savedCanonicalUri = base.canonicalUri;
        URI savedLowercaseUri = base.lowercaseUri;
        try {
            fs.resetModCaches();
            ChooseGameInfo.Reset();
            field("modFolders").set(fs, modFolders);
            field("cacheDir").set(fs, tmp.resolve("cache").toFile());
            base.set(Files.createDirectories(tmp.resolve("game")).toFile());

            StormServerModDirs.seedRenames(Map.of("OldName", "NewName"));

            assertEquals("NewName", ChooseGameInfo.resolveModId("OldName"));
            assertNull(fs.getModDir("OldName"));
        } finally {
            fs.resetModCaches();
            ChooseGameInfo.Reset();
            field("modFolders").set(fs, savedFolders);
            field("cacheDir").set(fs, savedCache);
            base.absoluteFile = savedAbsolute;
            base.canonicalFile = savedCanonical;
            base.canonicalUri = savedCanonicalUri;
            base.lowercaseUri = savedLowercaseUri;
            ((zombie.util.ResettableLazyValue<?>) field("allowedPrefixes").get(fs)).reset();
        }
    }

    @Test
    void scanMapsEveryModUnderEveryItem() throws IOException {
        Path itemA = tmp.resolve("3650071729");
        Path itemB = tmp.resolve("2392709985");
        Path tad = modDir(itemA, "TrueActionsDancing", "common", "id=TrueActionsDancing");
        Path tsar = modDir(itemB, "tsarslib", "common", "id=tsarslib");

        Map<String, String> dirs = StormServerModDirs.scanItems(List.of(itemA, itemB)).dirs();

        assertEquals(2, dirs.size());
        assertEquals(tad.toAbsolutePath().toString(), dirs.get("TrueActionsDancing"));
        assertEquals(tsar.toAbsolutePath().toString(), dirs.get("tsarslib"));
    }

    @Test
    void firstItemWinsDuplicateModId() throws IOException {
        Path itemA = tmp.resolve("111");
        Path itemB = tmp.resolve("222");
        Path first = modDir(itemA, "Dupe", "common", "id=Dupe");
        modDir(itemB, "Dupe", "common", "id=Dupe");

        Map<String, String> dirs = StormServerModDirs.scanItems(List.of(itemA, itemB)).dirs();

        assertEquals(first.toAbsolutePath().toString(), dirs.get("Dupe"));
    }

    @Test
    void itemWithoutModsDirIsSkipped() throws IOException {
        Path bare = tmp.resolve("333");
        Files.createDirectories(bare);
        assertTrue(StormServerModDirs.scanItems(List.of(bare)).dirs().isEmpty());
    }

    @Test
    void pinnedDirOutsideModFoldersPassesThePrefixCheckOnceAdmitted() throws Exception {
        Path listed = modDir(tmp.resolve("steam/111"), "Listed", "common", "id=Listed");
        Path omitted = modDir(tmp.resolve("steam/222"), "Omitted", "common", "id=Omitted");
        List<String> modFolders = new ArrayList<>(List.of(listed.toString()));
        ZomboidFileSystem fs = ZomboidFileSystem.instance;
        Object savedFolders = field("modFolders").get(fs);
        Object savedCache = field("cacheDir").get(fs);
        File savedBase = fs.base.absoluteFile;
        try {
            field("modFolders").set(fs, modFolders);
            field("cacheDir").set(fs, tmp.resolve("cache").toFile());
            fs.base.absoluteFile = tmp.resolve("game").toFile();
            assertThrows(
                    IllegalArgumentException.class, () -> fs.validatePrefix(omitted.toString()));

            int added =
                    StormServerModDirs.admitPinnedFolders(
                            List.of(listed.toString(), omitted.toString()));

            assertEquals(1, added);
            assertEquals(List.of(listed.toString(), omitted.toString()), modFolders);
            assertDoesNotThrow(() -> fs.validatePrefix(omitted.toString()));
            assertEquals(0, StormServerModDirs.admitPinnedFolders(List.of(omitted.toString())));
        } finally {
            field("modFolders").set(fs, savedFolders);
            field("cacheDir").set(fs, savedCache);
            fs.base.absoluteFile = savedBase;
            ((zombie.util.ResettableLazyValue<?>) field("allowedPrefixes").get(fs)).reset();
        }
    }

    @Test
    void pinSurvivesAFolderRescanWhenAStagedCopyShadowsIt() throws Exception {
        Path staged = modDir(tmp.resolve("staged/Tracker/Contents"), "Dupe", "common", "id=Dupe");
        Path other = modDir(tmp.resolve("steam/111"), "Other", "common", "id=Other");
        Path pinned = modDir(tmp.resolve("steam/222"), "Dupe", "common", "id=Dupe");
        List<String> modFolders =
                new ArrayList<>(List.of(staged.toString(), other.toString(), pinned.toString()));
        ZomboidFileSystem fs = ZomboidFileSystem.instance;
        Object savedFolders = field("modFolders").get(fs);
        Object savedCache = field("cacheDir").get(fs);
        ZomboidFileSystem.PZFolder base = fs.base;
        File savedAbsolute = base.absoluteFile;
        File savedCanonical = base.canonicalFile;
        URI savedCanonicalUri = base.canonicalUri;
        URI savedLowercaseUri = base.lowercaseUri;
        try {
            fs.resetModCaches();
            field("modFolders").set(fs, modFolders);
            field("cacheDir").set(fs, tmp.resolve("cache").toFile());
            base.set(Files.createDirectories(tmp.resolve("game")).toFile());

            assertEquals(1, StormServerModDirs.frontPinnedFolders(List.of(pinned.toString())));
            assertEquals(
                    List.of(pinned.toString(), staged.toString(), other.toString()), modFolders);
            fs.setModIdToDir("Dupe", pinned.toString());

            assertEquals(pinned.toString(), ChooseGameInfo.getModDetails("Dupe").getDir());
            // an id nobody ships forces vanilla to re-read every folder
            ChooseGameInfo.getModDetails("NotInstalled");
            assertEquals(pinned.toString(), ChooseGameInfo.getModDetails("Dupe").getDir());
        } finally {
            fs.resetModCaches();
            field("modFolders").set(fs, savedFolders);
            field("cacheDir").set(fs, savedCache);
            base.absoluteFile = savedAbsolute;
            base.canonicalFile = savedCanonical;
            base.canonicalUri = savedCanonicalUri;
            base.lowercaseUri = savedLowercaseUri;
            ((zombie.util.ResettableLazyValue<?>) field("allowedPrefixes").get(fs)).reset();
        }
    }

    private static Field field(String name) throws NoSuchFieldException {
        Field field = ZomboidFileSystem.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
