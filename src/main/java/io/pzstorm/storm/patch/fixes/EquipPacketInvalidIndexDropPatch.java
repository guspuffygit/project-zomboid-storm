package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Server-only. Drops a client {@code Equip} packet whose player index is outside 0..3 before
 * vanilla parses it.
 *
 * <p>A vanilla client sends such a packet when a zombie it owns climbs through a window or over a
 * fence. {@code IsoGameCharacter.tryPerformDropHeldItem} sends {@code Equip} for any local
 * character, {@code EquipPacket.setData} rejects a non-player without touching the packet, and
 * {@code INetworkPacket.send} sends the connection's cached instance anyway. Its player id is
 * whatever the last {@code Equip} on that client left there: -1 on a fresh connection, another
 * player's online id (4, 8, ...) after the client received their equip, or the sender's own index.
 *
 * <p>For an id outside 0..3 the server logs "wrong player connection index (N)" in {@code
 * ConnectionPlayer.parse}, {@code isConsistent} fails and {@code logInconsistentPacket} logs "The
 * packet Equip is not consistent". Vanilla then discards the packet, so dropping it earlier changes
 * nothing but the two log lines.
 *
 * <p>A stale id inside 0..3 is a well-formed packet for the sender's own player with stale hand
 * item ids, and the server cannot tell it from a real one. Only the client-side fix ({@link
 * io.pzstorm.storm.patch.client.DropHeldItemEquipSendGuardPatch}) stops that case, so vanilla
 * clients keep it.
 */
public class EquipPacketInvalidIndexDropPatch extends StormClassTransformer {

    private static final String TARGET = "zombie.network.PacketTypes$PacketType";
    private static final String ADVICE =
            "io.pzstorm.storm.advice.equipinvalidindex.EquipInvalidIndexDropAdvice";

    public EquipPacketInvalidIndexDropPatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        ElementMatcher.Junction<MethodDescription> onServerPacket =
                ElementMatchers.named("onServerPacket").and(ElementMatchers.takesArguments(3));
        if (typePool.describe(TARGET).resolve().getDeclaredMethods().filter(onServerPacket).size()
                != 1) {
            throw new IllegalStateException(
                    "EquipPacketInvalidIndexDropPatch: PacketType no longer declares one 3-arg"
                            + " onServerPacket; re-verify the patch against the game source");
        }
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator).on(onServerPacket));
    }
}
