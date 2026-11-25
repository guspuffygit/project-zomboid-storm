package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client only. {@code getSteamProfileNameFromSteamID} calls the native {@code
 * SteamFriends.GetFriendPersonaName} for every online player on each scoreboard update, which costs
 * frames of 150 ms to 450 ms on a full server. This routes the lookup to {@code
 * StormSteamNames.name}, which caches names and resolves unknown ones on a worker thread.
 *
 * <p>Fail-soft: a weave without exactly one helper call in that method leaves the class vanilla.
 * Re-validate on a game update that the method still makes one {@code GetFriendPersonaName(long)}
 * call and returns its result.
 */
public class SteamProfileNameCachePatch extends StormClassTransformer {

    static final String METHOD = "getSteamProfileNameFromSteamID";
    static final String HELPER = "io.pzstorm.storm.advice.client.mainthread.StormSteamNames";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String FRIENDS = "zombie.core.znet.SteamFriends";
    static final String FRIENDS_INTERNAL = FRIENDS.replace('.', '/');

    public SteamProfileNameCachePatch() {
        super("zombie.Lua.LuaManager$GlobalObject");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "SteamProfileNameCachePatch: {}; leaving the name lookup vanilla",
                    e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, METHOD, null, HELPER_INTERNAL, "name", 1);
        WeaveCheck.require(woven, METHOD, null, FRIENDS_INTERNAL, "GetFriendPersonaName", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        MethodDescription name =
                helper.getDeclaredMethods().filter(ElementMatchers.named("name")).getOnly();
        return builder.visit(
                MemberSubstitution.relaxed()
                        .method(
                                ElementMatchers.<MethodDescription>named("GetFriendPersonaName")
                                        .and(
                                                ElementMatchers.isDeclaredBy(
                                                        ElementMatchers.named(FRIENDS))))
                        .replaceWith(name)
                        .on(ElementMatchers.named(METHOD)));
    }
}
