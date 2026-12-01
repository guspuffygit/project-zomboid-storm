package io.pzstorm.launcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModChannelTest {

    private static final String ID = "vulkan-renderer-b42";
    private static final String ITEM = "3000000001";
    private static final ModBuild.Target TARGET =
            new ModBuild.Target("42.22.2", "2.16.0", "windows-x64");

    @TempDir Path tmp;

    private HttpServer server;
    private String prefix;
    private Path zomboidDir;
    private Path workshopDir;
    private final Map<String, byte[]> served = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        zomboidDir = tmp.resolve("Zomboid");
        workshopDir = Files.createDirectories(tmp.resolve("workshop"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        server.start();
        prefix = "http://127.0.0.1:" + server.getAddress().getPort() + "/mods/";
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void aHigherPublishedBuildIsDownloadedAndReplacesTheWorkshopCopy() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));

        Path set = join();

        assertArrayEquals(
                bytes("jar 1.0.1"), Files.readAllBytes(set.resolve(ID).resolve("42/mod.jar")));
        ModCopy loaded = ModCopy.read(set.resolve(ID), "42.22.2");
        assertEquals("1.0.1", loaded.version());
        assertTrue(loaded.hasJar());
        assertEquals(List.of(ID), names(set));
    }

    @Test
    void aSecondJoinDownloadsNothingAgain() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path first = join();
        requests.clear();

        assertEquals(first, join());

        assertEquals(List.of("/mods/" + ID + "/manifest.json"), requests);
    }

    @Test
    void aNewBuildFetchesOnlyTheFilesThatChanged() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path first = join();
        requests.clear();
        publish(build("1.0.2"));

        Path second = join();

        assertNotEquals(first, second);
        assertTrue(Files.isDirectory(first), "a running game may still read it");
        assertEquals(3, requests.size(), requests.toString());
    }

    @Test
    void theWorkshopCopyWinsWhenItIsHigherOrEqual() throws IOException {
        publish(build("1.0.1"));
        workshopCopy("1.0.1");
        assertNull(join());
        workshopCopy("1.0.10");
        assertNull(join());
        assertEquals(2, requests.size(), "no file was fetched");
    }

    @Test
    void theWorkshopCopyWinsAgainOnceItOvertakesTheDownloadedBuild() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        join();

        workshopCopy("1.0.2");

        assertNull(join());
        assertNull(plainStart());
    }

    @Test
    void aWorkshopCopyWithoutAJarLosesToAnyBuild() throws IOException {
        workshopCopy("9.9.9");
        Files.delete(workshopModDir().resolve("42/mod.jar"));
        publish(build("1.0.0"));

        assertEquals("1.0.0", ModCopy.read(join().resolve(ID), "42.22.2").version());
    }

    @Test
    void aJarlessWorkshopCopyWithNoBuildLoadsNothing() throws IOException {
        workshopCopy("1.0.0");
        Files.delete(workshopModDir().resolve("42/mod.jar"));

        assertNull(join());
    }

    @Test
    void onlyABuildThatSuitsThePlayerIsPicked() throws IOException {
        workshopCopy("1.0.0");
        publish(
                build("1.0.9").with("pz", "42.23.0"),
                build("1.0.8").with("platform", "macos-arm64"),
                build("1.0.7").with("minStorm", "2.16.1"),
                build("1.0.2").with("platform", "any"),
                build("1.0.1"));

        assertEquals("1.0.2", ModCopy.read(join().resolve(ID), "42.22.2").version());
    }

    @Test
    void aFailedFetchKeepsTheDownloadedBuild() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path set = join();

        served.clear();
        assertEquals(set, join(), "404");
        served.put("/mods/" + ID + "/manifest.json", bytes("<!doctype html><html></html>"));
        assertEquals(set, join(), "the site's HTML with HTTP 200");
        server.stop(0);
        assertEquals(set, join(), "no connection");
    }

    @Test
    void aFailedFetchWithNoDownloadedBuildKeepsTheWorkshopCopy() throws IOException {
        workshopCopy("1.0.0");

        assertNull(join());
    }

    @Test
    void aFileThatDoesNotMatchItsHashKeepsTheLastDownloadedBuild() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path set = join();
        publish(build("1.0.2"));
        served.put(filePath("jar 1.0.2"), bytes("jar 6.6.6"));

        assertEquals(set, join());
        assertFalse(Files.exists(storeDir().resolve("files").resolve(sha("jar 1.0.2"))));
        assertTrue(names(storeDir().resolve("files")).stream().noneMatch(n -> n.startsWith(".")));
    }

    @Test
    void aFileLargerThanDeclaredIsRefused() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        served.put(filePath("jar 1.0.1"), bytes("jar 1.0.1 and a lot more"));

        assertNull(join());
    }

    @Test
    void aBuildWhoseFilesAreAnotherModNeverReplacesTheRecordedBuild() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path set = join();

        publish(build("1.0.2").file("42/mod.info", modInfo("pvp-raids", "1.0.2", null)));
        assertEquals(set, join());
        publish(build("1.0.2").file("42/mod.info", modInfo(ID, "1.0.1", null)));
        assertEquals(set, join());
    }

    @Test
    void aManifestForAnotherModIsRefused() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        String manifest = "/mods/" + ID + "/manifest.json";
        served.put(
                manifest,
                bytes(
                        new String(served.get(manifest), StandardCharsets.UTF_8)
                                .replace("\"" + ID + "\"", "\"pvp-raids\"")));

        assertNull(join());
    }

    @Test
    void aPathThatLeavesTheModFolderDropsTheBuild() throws IOException {
        workshopCopy("1.0.0");
        for (String path :
                List.of(
                        "../evil.jar",
                        "42/../../evil.jar",
                        "/etc/evil.jar",
                        "C:/evil.jar",
                        "42\\evil.jar",
                        "42//evil.jar",
                        "")) {
            publish(build("1.0.1").file(path, bytes("evil")));
            assertNull(join(), path);
        }
    }

    @Test
    void aRedirectIsNotFollowed() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        String manifest = "/mods/" + ID + "/manifest.json";
        served.put("/elsewhere", served.remove(manifest));
        server.createContext(
                manifest,
                exchange -> {
                    exchange.getResponseHeaders().add("Location", "/elsewhere");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });

        assertNull(join());
        assertFalse(requests.contains("/elsewhere"));
    }

    @Test
    void onlyTheModsOwnTrustedSourceIsUsed() throws IOException {
        publish(build("1.0.1"));
        for (String source :
                List.of(
                        "https://evil.example/mods/" + ID + "/",
                        prefix + "other/",
                        prefix + ID + "/../other/",
                        prefix)) {
            workshopCopy(ITEM, ID, "1.0.0", source);
            assertNull(join(), source);
        }
        assertEquals(List.of(), requests);
    }

    @Test
    void aModWithoutASourceLineIsLeftAlone() throws IOException {
        workshopCopy(ITEM, ID, "1.0.0", null);
        publish(build("1.0.1"));

        assertNull(join());
        assertEquals(List.of(), requests);
    }

    @Test
    void aWorkshopCopyWithAnUnusableVersionIsLeftAlone() throws IOException {
        workshopCopy("nightly");
        publish(build("1.0.1"));

        assertNull(join());
    }

    @Test
    void onlyModsTheServerRunsAreUpdated() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));

        assertNull(channel().join(workshopDir, List.of(ITEM), List.of("other"), TARGET));
        assertNull(channel().join(workshopDir, List.of("3000000002"), List.of(ID), TARGET));
        assertEquals(List.of(), requests);
        assertTrue(
                Files.isDirectory(
                        channel().join(workshopDir, List.of(ITEM), List.of("\\" + ID), TARGET)));
    }

    @Test
    void aServerWithAnUnknownItemListUsesEveryInstalledItem() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));

        assertTrue(Files.isDirectory(channel().join(workshopDir, List.of(), List.of(ID), TARGET)));
    }

    @Test
    void aLocalCopyTurnsTheModOff() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        for (String local : List.of("mods/anything", "Workshop/project/Contents/mods/anything")) {
            Path dir = zomboidDir.resolve(local);
            writeMod(dir, ID, "0.0.1", null);

            assertNull(join(), local);
            LauncherStage.deleteRecursively(dir);
        }
        assertEquals(List.of(), requests);
    }

    @Test
    void aPlainStartUsesAHigherDownloadedBuildAndFetchesNothing() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        assertNull(plainStart());
        Path set = join();
        publish(build("1.0.2"));
        requests.clear();

        assertEquals(set, plainStart());
        assertEquals(List.of(), requests);
    }

    @Test
    void aPlainStartWithoutTheWorkshopCopyLoadsNothing() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        join();
        LauncherStage.deleteRecursively(workshopDir.resolve(ITEM));

        assertNull(plainStart());
    }

    @Test
    void aDownloadedBuildForAnotherGameVersionIsNotUsed() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        join();

        assertNull(
                channel()
                        .plainStart(
                                workshopDir,
                                new ModBuild.Target("42.23.0", "2.16.0", "windows-x64")));
    }

    @Test
    void aDamagedSetIsRebuilt() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path set = join();
        Files.writeString(set.resolve(ID).resolve("42/mod.jar"), "damaged");
        Files.writeString(set.resolve(ID).resolve("42/extra.jar"), "extra");

        assertEquals(set, plainStart());

        assertArrayEquals(
                bytes("jar 1.0.1"), Files.readAllBytes(set.resolve(ID).resolve("42/mod.jar")));
        assertFalse(Files.exists(set.resolve(ID).resolve("42/extra.jar")));
    }

    @Test
    void aDamagedDownloadIsDroppedOfflineAndFetchedAgainOnAJoin() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path set = join();
        Path stored = storeDir().resolve("files").resolve(sha("jar 1.0.1"));
        Files.writeString(stored, "damaged");

        assertNull(plainStart());
        assertEquals(set, join());
        assertArrayEquals(bytes("jar 1.0.1"), Files.readAllBytes(stored));
    }

    @Test
    void oldSetsAndUnreferencedFilesAreSweptButFreshOnesStay() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        Path first = join();
        Path oldJar = storeDir().resolve("files").resolve(sha("jar 1.0.1"));
        publish(build("1.0.2"));
        Path second = join();
        assertTrue(Files.isDirectory(first));
        assertTrue(Files.exists(oldJar));

        FileTime old = FileTime.from(Instant.now().minus(Duration.ofDays(8)));
        Files.setLastModifiedTime(first, old);
        Files.setLastModifiedTime(second, old);
        Files.setLastModifiedTime(oldJar, old);

        assertEquals(second, join());
        assertFalse(Files.exists(first));
        assertFalse(Files.exists(oldJar));
        assertTrue(Files.isDirectory(second));
    }

    @Test
    void oneModsFailureDoesNotCostAnotherModItsBuild() throws IOException {
        workshopCopy(ITEM, "other", "1.0.0", prefix + "other/");
        workshopCopy("1.0.0");
        publish(build("1.0.1"));

        Path set =
                channel()
                        .join(
                                workshopDir,
                                List.of(ITEM, "3000000002"),
                                List.of("other", ID),
                                TARGET);

        assertEquals(List.of(ID), names(set));
    }

    @Test
    void aServerThatStopsSendingIsGivenUpOn() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        stall("/mods/" + ID + "/manifest.json");
        assertTimeout(
                Duration.ofSeconds(4),
                () ->
                        assertNull(
                                impatient().join(workshopDir, List.of(ITEM), List.of(ID), TARGET)));
    }

    @Test
    void aFileThatStopsArrivingIsGivenUpOn() throws IOException {
        workshopCopy("1.0.0");
        publish(build("1.0.1"));
        stall(filePath("jar 1.0.1"));
        assertTimeout(
                Duration.ofSeconds(4),
                () ->
                        assertNull(
                                impatient().join(workshopDir, List.of(ITEM), List.of(ID), TARGET)));
    }

    @Test
    void theCompiledInSourceIsHttpsOnTheStormSite() {
        assertEquals("https://guspuffy.com/storm/mods/", ModChannel.TRUSTED_PREFIX);
    }

    private ModChannel channel() {
        return new ModChannel(prefix, zomboidDir, Duration.ofSeconds(5), Duration.ofSeconds(5));
    }

    private ModChannel impatient() {
        return new ModChannel(prefix, zomboidDir, Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    private void stall(String path) {
        server.createContext(
                path,
                exchange -> {
                    exchange.sendResponseHeaders(200, served.get(path).length);
                    exchange.getResponseBody().write(served.get(path), 0, 1);
                    exchange.getResponseBody().flush();
                });
    }

    private Path join() {
        return channel().join(workshopDir, List.of(ITEM), List.of(ID), TARGET);
    }

    private Path plainStart() {
        return channel().plainStart(workshopDir, TARGET);
    }

    private Path storeDir() {
        return zomboidDir.resolve("storm").resolve("mods");
    }

    private Path workshopModDir() {
        return workshopDir.resolve(ITEM).resolve("mods").resolve(ID);
    }

    private void workshopCopy(String version) throws IOException {
        workshopCopy(ITEM, ID, version, prefix + ID + "/");
    }

    private void workshopCopy(String item, String id, String version, String source)
            throws IOException {
        writeMod(workshopDir.resolve(item).resolve("mods").resolve(id), id, version, source);
    }

    private static void writeMod(Path dir, String id, String version, String source)
            throws IOException {
        Files.createDirectories(dir.resolve("common"));
        Files.createDirectories(dir.resolve("42"));
        Files.write(dir.resolve("42/mod.info"), modInfo(id, version, source));
        Files.write(dir.resolve("42/mod.jar"), bytes("jar " + version));
    }

    private static byte[] modInfo(String id, String version, String source) {
        return bytes(
                "name=Mod\nid="
                        + id
                        + "\nmodversion="
                        + version
                        + "\n"
                        + (source == null ? "" : "stormSource=" + source + "\n"));
    }

    private final class Published {
        final Map<String, Object> json = new LinkedHashMap<>();
        final Map<String, byte[]> files = new LinkedHashMap<>();

        Published with(String key, Object value) {
            json.put(key, value);
            return this;
        }

        Published file(String path, byte[] content) {
            files.put(path, content);
            return this;
        }
    }

    private Published build(String version) {
        return new Published()
                .with("version", version)
                .with("pz", "42.22.2")
                .with("minStorm", "2.16.0")
                .with("platform", "windows-x64")
                .file("common/LICENSE.txt", bytes("license"))
                .file("42/mod.info", modInfo(ID, version, prefix + ID + "/"))
                .file("42/mod.jar", bytes("jar " + version));
    }

    private void publish(Published... builds) {
        List<Object> entries = new ArrayList<>();
        for (Published build : builds) {
            List<Object> files = new ArrayList<>();
            build.files.forEach(
                    (path, content) -> {
                        String hash = Sha256.of(content);
                        served.put("/mods/" + ID + "/files/" + hash, content);
                        files.add(
                                Map.of(
                                        "path", path,
                                        "sha256", hash,
                                        "size", (long) content.length));
                    });
            build.json.put("files", files);
            entries.add(build.json);
        }
        served.put(
                "/mods/" + ID + "/manifest.json",
                bytes(Json.write(Map.of("id", ID, "builds", entries))));
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(path);
        byte[] body = served.get(path);
        exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
        if (body != null) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
        exchange.close();
    }

    private static String filePath(String content) {
        return "/mods/" + ID + "/files/" + sha(content);
    }

    private static String sha(String content) {
        return Sha256.of(bytes(content));
    }

    private static byte[] bytes(String content) {
        return content.getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> names(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
