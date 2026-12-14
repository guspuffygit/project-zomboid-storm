package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
        assertEquals(List.of("TrueActionsDancing"), StormServerModDirs.readModIds(mod));
    }

    @Test
    void readsIdFromVersionDirModInfo() throws IOException {
        Path mod = modDir(tmp, "SomeMod", "42.9", "id=SomeMod42");
        assertEquals(List.of("SomeMod42"), StormServerModDirs.readModIds(mod));
    }

    @Test
    void readsIdFromB41RootModInfo() throws IOException {
        Path mod = modDir(tmp, "OldMod", "", "id=OldMod");
        assertEquals(List.of("OldMod"), StormServerModDirs.readModIds(mod));
    }

    @Test
    void ignoresBomAndTrimsId() throws IOException {
        Path mod = modDir(tmp, "BomMod", "common", "\uFEFFid=BomMod  ");
        assertEquals(List.of("BomMod"), StormServerModDirs.readModIds(mod));
    }

    @Test
    void ignoresLinesMerelyContainingId() throws IOException {
        // vanilla only honors lines that START with id= — description=... id=Wrong must not match
        Path mod = modDir(tmp, "Tricky", "common", "description=has id=Wrong inside", "id=Right");
        assertEquals(List.of("Right"), StormServerModDirs.readModIds(mod));
    }

    @Test
    void missingOrIdlessModInfoYieldsNothing() throws IOException {
        Path noInfo = tmp.resolve("mods").resolve("Empty");
        Files.createDirectories(noInfo);
        assertTrue(StormServerModDirs.readModIds(noInfo).isEmpty());

        Path noId = modDir(tmp, "NoId", "common", "name=NoId");
        assertTrue(StormServerModDirs.readModIds(noId).isEmpty());
    }

    @Test
    void readsEveryDistinctIdAcrossRootAndVersionDirs() throws IOException {
        // Yaki's Hair Salon layout: B41 root mod.info keeps the old id, 42.0/ declares the B42 one
        Path mod = modDir(tmp, "Yaki's Hair Salon - BASE", "", "id=YakiHSBasegameTextureB41");
        modDir(tmp, "Yaki's Hair Salon - BASE", "42.0", "id=YakiHSBasegameTextureB42");
        modDir(tmp, "Yaki's Hair Salon - BASE", "common", "id=YakiHSBasegameTextureB42");

        List<String> ids = StormServerModDirs.readModIds(mod);

        assertEquals(2, ids.size());
        assertEquals("YakiHSBasegameTextureB41", ids.get(0));
        assertTrue(ids.contains("YakiHSBasegameTextureB42"));
    }

    @Test
    void scanPinsEveryIdOfADualIdModToTheSameDir() throws IOException {
        Path item = tmp.resolve("2761200458");
        Path mod = modDir(item, "Yaki's Hair Salon - BASE", "", "id=YakiHSBasegameTextureB41");
        modDir(item, "Yaki's Hair Salon - BASE", "42.0", "id=YakiHSBasegameTextureB42");

        Map<String, String> dirs = StormServerModDirs.scanItems(List.of(item));

        assertEquals(mod.toAbsolutePath().toString(), dirs.get("YakiHSBasegameTextureB41"));
        assertEquals(mod.toAbsolutePath().toString(), dirs.get("YakiHSBasegameTextureB42"));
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
        assertEquals(List.of("NewName"), StormServerModDirs.readModIds(mod));
    }

    @Test
    void scanPinsRenamedFromIdsToTheRenamedModsDir() throws IOException {
        Path item = tmp.resolve("100");
        Path mod = modDir(item, "NewName", "common", "id=NewName", "renamedFromId=OldName");

        Map<String, String> dirs = StormServerModDirs.scanItems(List.of(item));

        assertEquals(mod.toAbsolutePath().toString(), dirs.get("NewName"));
        assertEquals(mod.toAbsolutePath().toString(), dirs.get("OldName"));
    }

    @Test
    void currentIdBeatsAnotherModsRenamedFromId() throws IOException {
        Path itemA = tmp.resolve("100");
        modDir(itemA, "NewName", "common", "id=NewName", "renamedFromId=Shared");
        Path itemB = tmp.resolve("200");
        Path shared = modDir(itemB, "Shared", "common", "id=Shared");

        Map<String, String> dirs = StormServerModDirs.scanItems(List.of(itemA, itemB));

        assertEquals(shared.toAbsolutePath().toString(), dirs.get("Shared"));
    }

    @Test
    void scanMapsEveryModUnderEveryItem() throws IOException {
        Path itemA = tmp.resolve("3650071729");
        Path itemB = tmp.resolve("2392709985");
        Path tad = modDir(itemA, "TrueActionsDancing", "common", "id=TrueActionsDancing");
        Path tsar = modDir(itemB, "tsarslib", "common", "id=tsarslib");

        Map<String, String> dirs = StormServerModDirs.scanItems(List.of(itemA, itemB));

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

        Map<String, String> dirs = StormServerModDirs.scanItems(List.of(itemA, itemB));

        assertEquals(first.toAbsolutePath().toString(), dirs.get("Dupe"));
    }

    @Test
    void itemWithoutModsDirIsSkipped() throws IOException {
        Path bare = tmp.resolve("333");
        Files.createDirectories(bare);
        assertTrue(StormServerModDirs.scanItems(List.of(bare)).isEmpty());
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
