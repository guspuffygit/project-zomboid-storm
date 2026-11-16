package io.pzstorm.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StormCorePrestageTest {

    @TempDir Path tmp;

    private HttpServer server;
    private Path libDir;
    private Path bootstrapDir;
    private final AtomicInteger downloads = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        Path storm = tmp.resolve("mods").resolve("storm");
        libDir = Files.createDirectories(storm.resolve("42").resolve("lib"));
        bootstrapDir = Files.createDirectories(storm.resolve("bootstrap"));
        System.setProperty("storm.launcher.zomboidDir", tmp.resolve("Zomboid").toString());
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        System.clearProperty("storm.launcher.zomboidDir");
        System.clearProperty("storm.core.zomboidDir");
        System.clearProperty("storm.core.updateUrl");
    }

    @Test
    void stagesANewerCdnCoreAndTheHeaderVersionFollows() throws IOException {
        Files.write(libDir.resolve("storm-42.22.2_2.14.9.jar"), stampedJar("42.22.2_2.14.9"));
        byte[] published = stampedJar("42.22.2_2.14.11");
        String sha = Sha256.of(published);
        serve("/core/42.22.2/storm.jar", published, sha, "2.14.11");

        assertEquals("Storm 2.14.9", headerLabel());
        assertTrue(StormCorePrestage.run(bootstrapDir, template()));

        Path staged = StormCorePrestage.stagedPath(sha);
        assertEquals(sha, Sha256.of(staged));
        assertEquals("Storm 2.14.11", headerLabel());
        assertEquals(staged, StormInstallVersion.find(bootstrapDir).jar());
        try (var entries = Files.list(StormCorePrestage.stageDir())) {
            assertEquals(1, entries.count(), "no tmp download leftovers");
        }
    }

    @Test
    void theBootstrapLoadsTheLauncherStagedCoreWithoutDownloading() throws IOException {
        Path itemJar = libDir.resolve("storm-42.22.2_2.14.9.jar");
        Files.write(itemJar, stampedJar("42.22.2_2.14.9"));
        byte[] published = stampedJar("42.22.2_2.14.11");
        String sha = Sha256.of(published);
        serve("/core/42.22.2/storm.jar", published, sha, "2.14.11");
        assertTrue(StormCorePrestage.run(bootstrapDir, template()));

        System.setProperty("storm.core.zomboidDir", tmp.resolve("Zomboid").toString());
        System.setProperty("storm.core.updateUrl", String.format(template(), "42.22.2"));
        Path loaded = io.pzstorm.storm.StormCoreUpdate.resolve(itemJar);

        assertEquals(StormCorePrestage.stagedPath(sha), loaded);
        assertEquals(1, downloads.get(), "the bootstrap reused the launcher's download");
    }

    @Test
    void theBootstrapStagedCoreIsNotDownloadedAgainByTheLauncher() throws IOException {
        Path itemJar = libDir.resolve("storm-42.22.2_2.14.9.jar");
        Files.write(itemJar, stampedJar("42.22.2_2.14.9"));
        byte[] published = stampedJar("42.22.2_2.14.11");
        serve("/core/42.22.2/storm.jar", published, Sha256.of(published), "2.14.11");
        System.setProperty("storm.core.zomboidDir", tmp.resolve("Zomboid").toString());
        System.setProperty("storm.core.updateUrl", String.format(template(), "42.22.2"));
        Path loaded = io.pzstorm.storm.StormCoreUpdate.resolve(itemJar);

        assertFalse(StormCorePrestage.run(bootstrapDir, template()));

        assertEquals(1, downloads.get());
        assertEquals(loaded, StormInstallVersion.find(bootstrapDir).jar());
    }

    @Test
    void anAlreadyStagedCoreIsNotDownloadedAgain() throws IOException {
        Files.write(libDir.resolve("storm-42.22.2_2.14.9.jar"), stampedJar("42.22.2_2.14.9"));
        byte[] published = stampedJar("42.22.2_2.14.11");
        serve("/core/42.22.2/storm.jar", published, Sha256.of(published), "2.14.11");

        assertTrue(StormCorePrestage.run(bootstrapDir, template()));
        assertFalse(StormCorePrestage.run(bootstrapDir, template()));

        assertEquals(1, downloads.get());
    }

    @Test
    void aCorruptStagedCoreIsReplaced() throws IOException {
        Files.write(libDir.resolve("storm-42.22.2_2.14.9.jar"), stampedJar("42.22.2_2.14.9"));
        byte[] published = stampedJar("42.22.2_2.14.11");
        String sha = Sha256.of(published);
        serve("/core/42.22.2/storm.jar", published, sha, "2.14.11");
        Path staged = StormCorePrestage.stagedPath(sha);
        Files.createDirectories(staged.getParent());
        Files.write(staged, "truncated".getBytes(StandardCharsets.UTF_8));

        assertTrue(StormCorePrestage.run(bootstrapDir, template()));

        assertEquals(sha, Sha256.of(staged));
    }

    @Test
    void nothingIsStagedWhenTheItemIsCurrentOrNewer() throws IOException {
        Files.write(libDir.resolve("storm-42.22.2_2.14.11.jar"), stampedJar("42.22.2_2.14.11"));
        byte[] published = stampedJar("42.22.2_2.14.10");
        serve("/core/42.22.2/storm.jar", published, Sha256.of(published), "2.14.10");

        assertFalse(StormCorePrestage.run(bootstrapDir, template()));

        assertEquals(0, downloads.get());
        assertFalse(Files.exists(StormCorePrestage.stageDir()));
    }

    @Test
    void nothingIsStagedWhenTheItemJarAlreadyHasThePublishedBytes() throws IOException {
        byte[] published = stampedJar("42.22.2_2.14.11");
        Files.write(libDir.resolve("storm-42.22.2_2.14.9.jar"), published);
        serve("/core/42.22.2/storm.jar", published, Sha256.of(published), "2.14.11");

        assertFalse(StormCorePrestage.run(bootstrapDir, template()));

        assertEquals(0, downloads.get());
    }

    @Test
    void aSnapshotInstallNeverAsksTheCdn() throws IOException {
        Files.write(
                libDir.resolve("storm-42.22.2_2.14.9-SNAPSHOT.jar"),
                stampedJar("42.22.2_2.14.9-SNAPSHOT"));
        AtomicInteger requests = new AtomicInteger();
        server.createContext(
                "/",
                exchange -> {
                    requests.incrementAndGet();
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                });

        assertFalse(StormCorePrestage.run(bootstrapDir, template()));

        assertEquals(0, requests.get());
    }

    @Test
    void aHashMismatchLeavesNothingStaged() throws IOException {
        Files.write(libDir.resolve("storm-42.22.2_2.14.9.jar"), stampedJar("42.22.2_2.14.9"));
        String advertised = Sha256.of("what was published".getBytes(StandardCharsets.UTF_8));
        serve("/core/42.22.2/storm.jar", stampedJar("42.22.2_2.14.11"), advertised, "2.14.11");

        assertFalse(StormCorePrestage.run(bootstrapDir, template()));

        assertEquals("Storm 2.14.9", headerLabel());
        try (var entries = Files.list(StormCorePrestage.stageDir())) {
            assertEquals(0, entries.count(), "rejected download is not left behind");
        }
    }

    @Test
    void softWhenNothingIsInstalledOrTheCdnIsUnreachable() throws IOException {
        assertFalse(StormCorePrestage.run(null, template()));
        assertFalse(StormCorePrestage.run(bootstrapDir, template()));

        Files.write(libDir.resolve("storm-42.22.2_2.14.9.jar"), stampedJar("42.22.2_2.14.9"));
        assertFalse(StormCorePrestage.run(bootstrapDir, template()), "404");
        assertFalse(
                StormCorePrestage.run(bootstrapDir, "http://127.0.0.1:1/core/%s/storm.jar"),
                "unreachable host");
    }

    private String headerLabel() {
        return StormInstallVersion.label(StormInstallVersion.find(bootstrapDir));
    }

    private String template() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/core/%s/storm.jar";
    }

    private static byte[] stampedJar(String version) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(bytes)) {
            jar.putNextEntry(new JarEntry("storm-version.properties"));
            jar.write(("version=" + version + "\n").getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return bytes.toByteArray();
    }

    private void serve(String path, byte[] body, String sha256, String version) {
        server.createContext(
                path,
                exchange -> {
                    exchange.getResponseHeaders().set(CdnUpdate.HASH_HEADER, sha256);
                    exchange.getResponseHeaders().set(CdnUpdate.VERSION_HEADER, version);
                    if (exchange.getRequestMethod().equals("HEAD")) {
                        exchange.sendResponseHeaders(200, -1);
                    } else {
                        downloads.incrementAndGet();
                        exchange.sendResponseHeaders(200, body.length);
                        try (OutputStream out = exchange.getResponseBody()) {
                            out.write(body);
                        }
                    }
                    exchange.close();
                });
    }
}
