package io.pzstorm.storm.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

class PlayerConnectWaitScreenTest implements UnitTest {

    @Test
    void dotsCycleFromNoneToThree() {
        assertEquals("", PlayerConnectWaitScreen.dots(0));
        assertEquals(".", PlayerConnectWaitScreen.dots(400));
        assertEquals("...", PlayerConnectWaitScreen.dots(1200));
        assertEquals("", PlayerConnectWaitScreen.dots(1600));
    }

    @Test
    void pulseStaysVisible() {
        for (long waited = 0; waited < 5_000; waited += 50) {
            float alpha = PlayerConnectWaitScreen.pulseAlpha(waited);
            assertTrue(alpha >= 0.29f && alpha <= 1.0f, "alpha " + alpha);
        }
        assertEquals(1.0f, PlayerConnectWaitScreen.pulseAlpha(0), 0.001f);
        assertEquals(0.3f, PlayerConnectWaitScreen.pulseAlpha(800), 0.001f);
    }
}
