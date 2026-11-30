package io.pzstorm.storm.liveserver;

import io.pzstorm.storm.IntegrationTest;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Live test for {@code StormVehicleAlphaCheckSkip} (the server-side skip of {@code
 * BaseVehicle.couldSeeIntersectedSquare}).
 *
 * <p>The test-only {@code stormtestvehicle} console command spawns a vehicle at a connected player
 * and reports whether the alpha-check advice skipped a reflective probe call.
 */
@ExtendWith(ServerExtension.class)
class VehicleAlphaCheckSkipLiveTest implements IntegrationTest {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(10);
    private static final String USER = "VaAlice";
    private static final String PASSWORD = "vapass";

    private static LiveServerClient alice;

    @BeforeAll
    static void connectClient() throws Exception {
        LiveServerClient.initClientNativesOnce();
        ServerExtension.createTestCharacter(USER);
        alice = new LiveServerClient(USER, PASSWORD);
        alice.connect(
                "127.0.0.1",
                ServerExtension.TEST_RAKNET_PORT,
                ServerExtension.TEST_SERVER_PASSWORD,
                CONNECT_TIMEOUT);
        Assertions.assertTrue(alice.isFullyConnected(), "client did not finish login handshake");
        command("alpha on");
        spawnVehicleAtPlayer();
    }

    /** The player's chunk may still be hydrating right after login; retry the spawn briefly. */
    private static void spawnVehicleAtPlayer() throws Exception {
        String last = null;
        for (int attempt = 0; attempt < 10; attempt++) {
            last =
                    ServerExtension.sendCommandAndAwaitOutput(
                            "stormtestvehicle spawn " + USER, "RESULT", COMMAND_TIMEOUT);
            if (last != null && !last.contains("RESULT ERROR")) {
                Result spawn = new Result(last);
                Assertions.assertTrue(spawn.num("vehicles") >= 1, spawn.raw);
                return;
            }
            Thread.sleep(2000);
        }
        Assertions.fail("could not spawn a vehicle at " + USER + ": " + last);
    }

    @AfterAll
    static void disconnectClient() throws Exception {
        try {
            command("alpha on");
        } finally {
            if (alice != null) {
                alice.close();
            }
            LiveServerClient.shutdownSharedEngine();
        }
    }

    @Test
    void skipsWhileEnabled() throws Exception {
        assertSkipped(command("check"));
    }

    @Test
    void killSwitchRestoresVanillaPath() throws Exception {
        command("alpha off");
        try {
            Result check = command("check");
            Assertions.assertEquals(0, check.num("alphaSkipped"), check.raw);
            Assertions.assertEquals("false", check.str("alphaEnabled"), check.raw);
        } finally {
            command("alpha on");
        }
        assertSkipped(command("check"));
    }

    private static void assertSkipped(Result check) {
        Assertions.assertEquals(1, check.num("alphaSkipped"), check.raw);
        Assertions.assertEquals("false", check.str("alphaResult"), check.raw);
    }

    private static Result command(String args) throws Exception {
        String line =
                ServerExtension.sendCommandAndAwaitOutput(
                        "stormtestvehicle " + args, "RESULT", COMMAND_TIMEOUT);
        Assertions.assertNotNull(line, "stormtestvehicle " + args + " produced no output");
        Assertions.assertFalse(
                line.contains("RESULT ERROR"), "stormtestvehicle " + args + ": " + line);
        return new Result(line);
    }

    /** Parsed {@code RESULT ... key=value ...} line. */
    private static final class Result {
        private static final Pattern FIELD = Pattern.compile("(\\w+)=(\\S+)");
        final String raw;
        final Map<String, String> fields = new HashMap<>();

        Result(String raw) {
            this.raw = raw;
            Matcher m = FIELD.matcher(raw.substring(raw.indexOf("RESULT")));
            while (m.find()) {
                fields.put(m.group(1), m.group(2));
            }
        }

        long num(String key) {
            String v = fields.get(key);
            Assertions.assertNotNull(v, "missing field " + key + " in: " + raw);
            return Long.parseLong(v);
        }

        String str(String key) {
            String v = fields.get(key);
            Assertions.assertNotNull(v, "missing field " + key + " in: " + raw);
            return v;
        }
    }
}
