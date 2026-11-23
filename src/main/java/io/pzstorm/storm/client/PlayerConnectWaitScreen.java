package io.pzstorm.storm.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.Translator;
import zombie.network.GameClient;
import zombie.ui.TextManager;
import zombie.ui.UIFont;
import zombie.ui.UIManager;

/**
 * Draws a pulsing "Loading" line while {@code IngameState.enter()} waits for the server's
 * player-connect reply. Vanilla renders nothing in that loop, so a slow link shows a black screen
 * for minutes and players close the game.
 *
 * <p>{@link #sleep} replaces the loop's {@code Thread.sleep} call and runs on the main thread. It
 * uses no network and no server state.
 *
 * <p>Fails soft. The first throw turns the screen off for the session and the loop sleeps as
 * vanilla.
 */
public final class PlayerConnectWaitScreen {

    private static final long SHOW_AFTER_MILLIS = 1_000;
    private static final long FRAME_INTERVAL_MILLIS = 50;
    private static final long WAIT_ENDED_AFTER_MILLIS = 2_000;
    private static final long PULSE_PERIOD_MILLIS = 1_600;
    private static final long DOT_STEP_MILLIS = 400;

    private static boolean disabled;
    private static long waitStartMillis;
    private static long lastTickMillis;
    private static long lastFrameMillis;

    private PlayerConnectWaitScreen() {}

    /** Stands in for {@code Thread.sleep(long)} inside the player-connect wait loop. */
    public static void sleep(long millis) throws InterruptedException {
        if (!disabled) {
            try {
                tick(System.currentTimeMillis());
            } catch (Throwable t) {
                disabled = true;
                LOGGER.error("Player-connect wait screen is off for this session", t);
            }
        }
        Thread.sleep(millis);
    }

    private static void tick(long now) {
        if (!GameClient.client || GameClient.connection == null) {
            return;
        }
        if (now - lastTickMillis > WAIT_ENDED_AFTER_MILLIS) {
            waitStartMillis = now;
        }
        lastTickMillis = now;
        long waited = now - waitStartMillis;
        if (waited >= SHOW_AFTER_MILLIS && now - lastFrameMillis >= FRAME_INTERVAL_MILLIS) {
            lastFrameMillis = now;
            draw(waited);
        }
    }

    static float pulseAlpha(long waitedMillis) {
        double phase = (waitedMillis % PULSE_PERIOD_MILLIS) / (double) PULSE_PERIOD_MILLIS;
        return (float) (0.65 + 0.35 * Math.cos(phase * 2 * Math.PI));
    }

    static String dots(long waitedMillis) {
        return ".".repeat((int) (waitedMillis / DOT_STEP_MILLIS % 4));
    }

    private static void draw(long waitedMillis) {
        Core core = Core.getInstance();
        int width = core.getScreenWidth();
        int height = core.getScreenHeight();
        UIFont font = UIFont.Medium;
        String label = Translator.getText("UI_Loading").replace(".", "");
        int textWidth = TextManager.instance.MeasureStringX(font, label);
        int x = (width - textWidth) / 2;
        int y = height / 2 - TextManager.instance.getFontHeight(font) / 2;
        float alpha = pulseAlpha(waitedMillis);

        SpriteRenderer.instance.NewFrame();
        core.StartFrame();
        core.EndFrame();
        boolean useUiFbo = UIManager.useUiFbo;
        UIManager.useUiFbo = false;
        try {
            core.StartFrameUI();
            SpriteRenderer.instance.renderi(null, 0, 0, width, height, 0f, 0f, 0f, 1f, null);
            TextManager.instance.DrawString(
                    font, x, y, label + dots(waitedMillis), 1.0, 1.0, 1.0, alpha);
            core.EndFrameUI();
        } finally {
            UIManager.useUiFbo = useUiFbo;
        }
    }
}
