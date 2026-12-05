package io.pzstorm.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogReportTest {

    @TempDir Path tmp;

    @BeforeEach
    void setUp() {
        System.setProperty("storm.launcher.zomboidDir", tmp.resolve("Zomboid").toString());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("storm.launcher.zomboidDir");
        System.clearProperty("storm.launcher.logWebhook");
    }

    @Test
    void webhookAssemblesToOneDiscordUrl() {
        // never assert the token here — the test must not leak what the split hides
        assertTrue(LogReport.WEBHOOK_URL.startsWith("https://discord.com/api/webhooks/"));
        assertFalse(LogReport.WEBHOOK_URL.contains(" "));
    }

    @Test
    void metadataHasMachineFactsAndNoSecrets() {
        LauncherConfig config = new LauncherConfig();
        config.globalVmArgs.add("-Xmx16g");
        ServerProfile profile = new ServerProfile();
        profile.host = "play.example.org";
        profile.serverPassword = "sekrit";
        profile.accountPassword = "hunter2";
        config.servers.add(profile);

        String metadata = LogReport.metadata(config, "abc123defg", "game crashed on join");

        assertTrue(metadata.contains("Log id: abc123defg"));
        assertTrue(metadata.contains("Description: game crashed on join"));
        assertTrue(metadata.contains("OS: " + System.getProperty("os.name")));
        assertTrue(metadata.contains("Architecture: " + System.getProperty("os.arch")));
        assertTrue(metadata.contains("Java: " + System.getProperty("java.version")));
        assertTrue(metadata.contains("GPU: unknown"));
        assertTrue(metadata.contains("CPU cores: "));
        assertTrue(metadata.contains("System RAM: "));
        assertTrue(metadata.contains("-Xmx16g"));
        assertTrue(metadata.contains("Saved servers: 1"));
        assertFalse(metadata.contains("sekrit"), "server password must never leave the machine");
        assertFalse(metadata.contains("hunter2"), "account password must never leave the machine");
    }

    @Test
    void metadataNamesTheGpuFromTheTopOfConsoleTxt() throws IOException {
        Path zomboidDir = Files.createDirectories(tmp.resolve("Zomboid"));
        Files.writeString(
                zomboidDir.resolve("console.txt"),
                "LOG  : General      f:0> GraphicsCard: ATI Technologies Inc. AMD Radeon RX 6800\r\n"
                        + "LOG  : General      f:0> OpenGL version: 4.6.0 Compatibility Profile\r\n"
                        + "x".repeat(2 * LogReport.TAIL_BYTES));

        String metadata = LogReport.metadata(new LauncherConfig(), "aaaaaaaaaa", null);

        assertTrue(
                metadata.contains(
                        "GPU: ATI Technologies Inc. AMD Radeon RX 6800"
                                + " (OpenGL 4.6.0 Compatibility Profile)\n"),
                metadata);
    }

    @Test
    void metadataRedactsSecretLookingVmArgValues() {
        LauncherConfig config = new LauncherConfig();
        config.globalVmArgs.add("-Dmy.api.token=tok3nvalue");
        config.globalVmArgs.add("-Dstorm.cdn.secret=sssh");
        config.globalVmArgs.add("-Xmx16g");

        String metadata = LogReport.metadata(config, "aaaaaaaaaa", null);

        assertTrue(metadata.contains("-Dmy.api.token=<redacted>"));
        assertTrue(metadata.contains("-Dstorm.cdn.secret=<redacted>"));
        assertTrue(metadata.contains("-Xmx16g"));
        assertFalse(metadata.contains("tok3nvalue"), "secret-named arg value must be masked");
        assertFalse(metadata.contains("sssh"), "secret-named arg value must be masked");
    }

    @Test
    void zipBundlesLauncherGameAndZomboidLogs() throws IOException {
        Files.createDirectories(LauncherPaths.logFile().getParent());
        Files.write(LauncherPaths.logFile(), "launcher says hi".getBytes(StandardCharsets.UTF_8));
        Files.write(LauncherPaths.gameLogFile(), "game stdout".getBytes(StandardCharsets.UTF_8));
        Files.write(
                LauncherPaths.previousGameLogFile(),
                "previous game stdout".getBytes(StandardCharsets.UTF_8));
        Path zomboidDir = LauncherPaths.zomboidDir();
        Files.write(
                zomboidDir.resolve("console.txt"), "pz console".getBytes(StandardCharsets.UTF_8));
        Path logsDir = Files.createDirectories(zomboidDir.resolve("Logs"));
        Files.write(logsDir.resolve("main.log"), "storm main".getBytes(StandardCharsets.UTF_8));
        Files.write(logsDir.resolve("debug.log"), "storm debug".getBytes(StandardCharsets.UTF_8));
        Path stormLogsDir = Files.createDirectories(logsDir.resolve("storm"));
        Files.write(
                stormLogsDir.resolve("main.log"),
                "storm client main".getBytes(StandardCharsets.UTF_8));
        Path gameDir = Files.createDirectories(tmp.resolve("game"));
        Files.write(
                gameDir.resolve("hs_err_pid12008.log"),
                "jvm fatal error".getBytes(StandardCharsets.UTF_8));
        Files.write(gameDir.resolve("projectzomboid.jar"), new byte[] {1});

        Map<String, byte[]> entries = unzip(LogReport.buildZip("meta", gameDir));

        assertEquals("meta", new String(entries.get("metadata.txt"), StandardCharsets.UTF_8));
        assertEquals(
                "launcher says hi",
                new String(entries.get("launcher/launcher.log"), StandardCharsets.UTF_8));
        assertEquals(
                "game stdout",
                new String(entries.get("launcher/game.log"), StandardCharsets.UTF_8));
        assertEquals(
                "previous game stdout",
                new String(entries.get("launcher/game-prev.log"), StandardCharsets.UTF_8));
        assertEquals(
                "pz console",
                new String(entries.get("zomboid/console.txt"), StandardCharsets.UTF_8));
        assertEquals(
                "storm main",
                new String(entries.get("zomboid/Logs/main.log"), StandardCharsets.UTF_8));
        assertEquals(
                "storm debug",
                new String(entries.get("zomboid/Logs/debug.log"), StandardCharsets.UTF_8));
        assertEquals(
                "storm client main",
                new String(entries.get("zomboid/Logs/storm/main.log"), StandardCharsets.UTF_8));
        assertEquals(
                "jvm fatal error",
                new String(entries.get("hs_err/hs_err_pid12008.log"), StandardCharsets.UTF_8));
    }

    @Test
    void hsErrDumpsOlderThanAWeekStayOut() throws IOException {
        Path gameDir = Files.createDirectories(tmp.resolve("game"));
        long now = 1_800_000_000_000L;
        Path fresh = hsErr(gameDir, "hs_err_pid1.log", now - Duration.ofDays(1).toMillis());
        Path edge = hsErr(gameDir, "hs_err_pid2.log", now - LogReport.HS_ERR_MAX_AGE.toMillis());
        hsErr(gameDir, "hs_err_pid3.log", now - Duration.ofDays(8).toMillis());
        hsErr(gameDir, "hs_err_pid4.log", now - Duration.ofDays(120).toMillis());

        assertEquals(List.of(fresh, edge), LogReport.recentHsErrFiles(gameDir, now));
    }

    @Test
    void recentHsErrDumpsKeepTheNewestCap() throws IOException {
        Path gameDir = Files.createDirectories(tmp.resolve("game"));
        long now = 1_800_000_000_000L;
        for (int i = 0; i < LogReport.MAX_HS_ERR_FILES + 2; i++) {
            hsErr(gameDir, "hs_err_pid" + i + ".log", now - Duration.ofHours(i + 1).toMillis());
        }

        List<Path> dumps = LogReport.recentHsErrFiles(gameDir, now);

        assertEquals(LogReport.MAX_HS_ERR_FILES, dumps.size());
        assertEquals(gameDir.resolve("hs_err_pid0.log"), dumps.get(0));
    }

    private static Path hsErr(Path dir, String name, long modifiedMillis) throws IOException {
        Path file = Files.write(dir.resolve(name), "dump".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(file, FileTime.fromMillis(modifiedMillis));
        return file;
    }

    @Test
    void zipBundlesGameOptionsWithoutTheMicrophoneName() throws IOException {
        Path zomboidDir = Files.createDirectories(LauncherPaths.zomboidDir());
        Files.write(
                zomboidDir.resolve("options.ini"),
                "textureCompression=true\r\nvoiceRecordDeviceName=Jane's AirPods\r\nwater=1\r\n"
                        .getBytes(StandardCharsets.UTF_8));

        Map<String, byte[]> entries = unzip(LogReport.buildZip("meta", null));

        assertEquals(
                "textureCompression=true\r\nvoiceRecordDeviceName=<redacted>\r\nwater=1\r\n",
                new String(entries.get("zomboid/options.ini"), StandardCharsets.UTF_8));
    }

    @Test
    void emptyMicrophoneNameStaysEmpty() {
        assertEquals(
                "voiceRecordDeviceName=\r\nwater=1\r\n",
                LogReport.redactGameOptions("voiceRecordDeviceName=\r\nwater=1\r\n"));
    }

    @Test
    void accountNameIsScrubbedFromEveryEntry() throws IOException {
        Files.createDirectories(LauncherPaths.logFile().getParent());
        Files.write(
                LauncherPaths.logFile(),
                "game dir C:\\Users\\Jane Doe\\Zomboid".getBytes(StandardCharsets.UTF_8));
        Path gameDir = Files.createDirectories(tmp.resolve("game"));
        Files.write(
                gameDir.resolve("hs_err_pid1.log"),
                "USERNAME=janedoe\nHOME=/home/janedoe\n".getBytes(StandardCharsets.UTF_8));

        Map<String, byte[]> entries = unzip(LogReport.buildZip("meta", gameDir));

        assertEquals(
                "game dir C:\\Users\\<user>\\Zomboid",
                new String(entries.get("launcher/launcher.log"), StandardCharsets.UTF_8));
        assertEquals(
                "USERNAME=<user>\nHOME=/home/<user>\n",
                new String(entries.get("hs_err/hs_err_pid1.log"), StandardCharsets.UTF_8));
    }

    @Test
    void metadataScrubsAccountNameFromPaths() {
        LauncherConfig config = new LauncherConfig();
        config.globalVmArgs.add("-Djava.io.tmpdir=/Users/janedoe/tmp");

        String metadata = LogReport.metadata(config, "abc123defg", "");

        assertTrue(metadata.contains("-Djava.io.tmpdir=/Users/<user>/tmp"));
        assertFalse(metadata.contains("janedoe"));
    }

    @Test
    void missingLogsStillProduceAZipWithMetadata() throws IOException {
        Map<String, byte[]> entries = unzip(LogReport.buildZip("meta only", null));
        assertEquals(1, entries.size());
        assertEquals("meta only", new String(entries.get("metadata.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void hugeLogsAreTailed() throws IOException {
        byte[] big = new byte[LogReport.TAIL_BYTES * 3];
        Arrays.fill(big, (byte) 'a');
        big[big.length - 1] = 'z';
        Path file = Files.write(tmp.resolve("big.log"), big);

        byte[] tail = LogReport.tail(file);

        assertEquals(LogReport.TAIL_BYTES, tail.length);
        assertEquals('z', tail[tail.length - 1], "tail must keep the END of the log");
    }

    @Test
    void sendPostsMultipartWithContentAndZip() throws Exception {
        Files.createDirectories(LauncherPaths.logFile().getParent());
        Files.write(LauncherPaths.logFile(), "launcher log line".getBytes(StandardCharsets.UTF_8));

        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/webhook",
                exchange -> {
                    contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                    requestBody.set(exchange.getRequestBody().readAllBytes());
                    exchange.sendResponseHeaders(204, -1);
                    exchange.close();
                });
        server.start();
        try {
            System.setProperty(
                    "storm.launcher.logWebhook",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/webhook");

            String logId = LogReport.send(new LauncherConfig(), "it broke");

            assertEquals(10, logId.length());
            assertTrue(contentType.get().startsWith("multipart/form-data; boundary="));
            String body = new String(requestBody.get(), StandardCharsets.ISO_8859_1);
            assertTrue(body.contains("name=\"content\""));
            assertTrue(body.contains("Description: it broke"));
            assertTrue(body.contains("Log id: " + logId));
            assertTrue(body.contains("name=\"logs\"; filename=\"logs.zip\""));

            String boundary =
                    contentType.get().substring("multipart/form-data; boundary=".length());
            Map<String, byte[]> entries = unzip(extractZipPart(requestBody.get(), boundary));
            assertNotNull(entries.get("metadata.txt"));
            assertEquals(
                    "launcher log line",
                    new String(entries.get("launcher/launcher.log"), StandardCharsets.UTF_8));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void failedUploadThrowsWithStatus() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/webhook",
                exchange -> {
                    exchange.sendResponseHeaders(429, -1);
                    exchange.close();
                });
        server.start();
        try {
            System.setProperty(
                    "storm.launcher.logWebhook",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/webhook");
            IOException e =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            IOException.class, () -> LogReport.send(new LauncherConfig(), ""));
            assertTrue(e.getMessage().contains("429"));
        } finally {
            server.stop(0);
        }
    }

    private static Map<String, byte[]> unzip(byte[] zipBytes) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }

    /** Pull the raw bytes of the logs.zip part out of the multipart body. */
    private static byte[] extractZipPart(byte[] body, String boundary) {
        byte[] header =
                "Content-Type: application/zip\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
        int start = indexOf(body, header, 0);
        assertTrue(start >= 0, "zip part missing from multipart body");
        start += header.length;
        byte[] closer = ("\r\n--" + boundary + "--").getBytes(StandardCharsets.ISO_8859_1);
        int end = indexOf(body, closer, start);
        assertTrue(end >= 0, "multipart body missing closing boundary");
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        zip.write(body, start, end - start);
        return zip.toByteArray();
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer:
        for (int i = from; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
