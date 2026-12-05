package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.metrics.IsoObjectIdPoolMetrics;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Puts a joining player's held animals back on their saved onlineIDs before the server first sends
 * the player to any client. See {@link AnimalHeldInventory#adoptHeld}.
 *
 * <p>{@code receivePlayerConnect} calls {@code ServerPlayerDB.serverLoadNetworkCharacter}, whose
 * {@code IsoAnimal.init} gives each held animal a fresh onlineID, then calls {@code
 * sendPlayerConnected} for every connection. Its {@code Equip} packet writes hand-held items in
 * full. Server-only. Re-check on every PZ update that {@code receivePlayerConnect} sends nothing
 * carrying the inventory before its first {@code sendPlayerConnected} call.
 */
public class AnimalHeldAdoptPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.animalheldadopt.";

    static {
        IsoObjectIdPoolMetrics.ensureStarted();
    }

    public AnimalHeldAdoptPatch() {
        super("zombie.network.GameServer");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(PKG + "AnimalHeldAdoptAdvice").resolve(), locator)
                        .on(
                                ElementMatchers.named("sendPlayerConnected")
                                        .and(ElementMatchers.takesArguments(2))));
    }
}
