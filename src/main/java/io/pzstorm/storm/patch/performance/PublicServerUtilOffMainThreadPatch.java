package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Server-only. Keeps the public server list's PZ.com traffic off the server main thread.
 *
 * <ul>
 *   <li>{@code init()} connects to {@code serverVar.php} through {@code
 *       PublicServerListCalls.connect}, which adds a read timeout, so the boot call cannot hang on
 *       a stalled TLS handshake or response.
 *   <li>{@code init()} saves the sanitized {@code PublicName} and {@code PublicDescription} only
 *       when sanitizing changed them, so the server .ini is not rewritten every round.
 *   <li>{@code update()} hands each due round to a single background thread and returns.
 * </ul>
 *
 * <p>Fails soft. {@link #transform} leaves the class vanilla when {@code init()} no longer holds
 * exactly one {@code connect} and two {@code changeOption} calls, and the hand-off falls back to
 * the vanilla body if its thread cannot start.
 *
 * <p>PZ-update re-validation: the {@code init()} call sites above, the {@code timestampForUpdate}
 * and {@code updateTick} gate in {@code update()}, and {@code GameServer} calling {@code update()}
 * from the main loop.
 */
public class PublicServerUtilOffMainThreadPatch extends StormClassTransformer {

    static final String TARGET_INTERNAL = "zombie/util/PublicServerUtil";
    static final String HELPER = "io.pzstorm.storm.advice.publicserverutil.PublicServerListCalls";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String URL_CONNECTION_INTERNAL = "java/net/URLConnection";
    static final String SERVER_OPTIONS = "zombie.network.ServerOptions";
    static final String SERVER_OPTIONS_INTERNAL = SERVER_OPTIONS.replace('.', '/');

    private static final String ADVICE =
            "io.pzstorm.storm.advice.publicserverutil.PublicServerUtilOffloadAdvice";

    public PublicServerUtilOffMainThreadPatch() {
        super("zombie.util.PublicServerUtil");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            WeaveCheck.require(woven, "init", "()V", HELPER_INTERNAL, "connect", 1);
            WeaveCheck.require(woven, "init", "()V", URL_CONNECTION_INTERNAL, "connect", 0);
            WeaveCheck.require(woven, "init", "()V", HELPER_INTERNAL, "changeOptionIfDifferent", 2);
            WeaveCheck.require(woven, "init", "()V", SERVER_OPTIONS_INTERNAL, "changeOption", 0);
            WeaveCheck.require(woven, "update", "()V", HELPER_INTERNAL, "offloadUpdate", 1);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "PublicServerUtilOffMainThreadPatch: {}; leaving PublicServerUtil vanilla",
                    e.getMessage());
            return rawClass;
        }
        return woven;
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        MethodDescription connect =
                helper.getDeclaredMethods().filter(ElementMatchers.named("connect")).getOnly();
        MethodDescription changeOption =
                helper.getDeclaredMethods()
                        .filter(ElementMatchers.named("changeOptionIfDifferent"))
                        .getOnly();
        return builder.visit(
                        MemberSubstitution.relaxed()
                                .method(
                                        ElementMatchers.named("connect")
                                                .and(ElementMatchers.takesArguments(0))
                                                .and(
                                                        ElementMatchers.isDeclaredBy(
                                                                ElementMatchers.named(
                                                                        "java.net.URLConnection"))))
                                .replaceWith(connect)
                                .on(
                                        ElementMatchers.named("init")
                                                .and(ElementMatchers.takesArguments(0))))
                .visit(
                        MemberSubstitution.relaxed()
                                .method(
                                        ElementMatchers.named("changeOption")
                                                .and(ElementMatchers.takesArguments(2))
                                                .and(
                                                        ElementMatchers.isDeclaredBy(
                                                                ElementMatchers.named(
                                                                        SERVER_OPTIONS))))
                                .replaceWith(changeOption)
                                .on(
                                        ElementMatchers.named("init")
                                                .and(ElementMatchers.takesArguments(0))))
                .visit(
                        Advice.to(typePool.describe(ADVICE).resolve(), locator)
                                .on(
                                        ElementMatchers.named("update")
                                                .and(ElementMatchers.takesArguments(0))));
    }
}
