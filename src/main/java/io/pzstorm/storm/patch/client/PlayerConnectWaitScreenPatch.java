package io.pzstorm.storm.patch.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.client.PlayerConnectWaitScreen;
import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Shows a pulsing "Loading" line during the player-connect wait at the end of {@code
 * IngameState.enter()}.
 *
 * <p>After the world loads, {@code enter()} sends player-connect and spins on {@code
 * Thread.sleep(10)} until the server's reply sets the player's online id. Nothing renders in that
 * loop. On a slow link the reply sits behind the 20 MB load-end burst for minutes, and players read
 * the black screen as a crash and close the game. The patch replaces the loop's {@code
 * Thread.sleep} call with {@link PlayerConnectWaitScreen#sleep}, which draws a frame and then
 * sleeps.
 *
 * <p>Why a client bytecode patch: the loop blocks the main thread inside one vanilla method, so no
 * Lua event, Storm event or render callback runs until it ends.
 *
 * <p>Fails soft. If the substitution cannot be built the patch logs and leaves the class vanilla.
 * Re-validate on a PZ update: {@code enter()} must still hold exactly this one {@code Thread.sleep}
 * call, inside the player-connect loop.
 */
public class PlayerConnectWaitScreenPatch extends StormClassTransformer {

    public PlayerConnectWaitScreenPatch() {
        super("zombie.gameStates.IngameState");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            return builder.visit(
                    MemberSubstitution.relaxed()
                            .method(
                                    ElementMatchers.named("sleep")
                                            .and(ElementMatchers.takesArguments(long.class))
                                            .and(
                                                    ElementMatchers.isDeclaredBy(
                                                            ElementMatchers.named(
                                                                    "java.lang.Thread"))))
                            .replaceWith(
                                    PlayerConnectWaitScreen.class.getDeclaredMethod(
                                            "sleep", long.class))
                            .on(
                                    ElementMatchers.named("enter")
                                            .and(ElementMatchers.takesArguments(0))));
        } catch (Throwable t) {
            LOGGER.error(
                    "PlayerConnectWaitScreenPatch is off; the player-connect wait stays black", t);
            return builder;
        }
    }
}
