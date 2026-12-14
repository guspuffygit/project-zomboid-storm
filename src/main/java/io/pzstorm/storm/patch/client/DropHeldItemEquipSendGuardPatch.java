package io.pzstorm.storm.patch.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Stops the client sending a stale {@code Equip} packet for a zombie it owns.
 *
 * <p>{@code IsoGameCharacter.tryPerformDropHeldItem} sends {@code Equip} when {@code
 * GameClient.client && this.isLocal()}. A zombie this client simulates counts as local, and it
 * reaches the method through {@code dropHeavyItems()} on every window or fence climb. {@code
 * EquipPacket.setData} only accepts an {@code IsoPlayer}, so it warns "EquipPacket.set get invalid
 * arguments" and leaves the connection's cached packet untouched. {@code INetworkPacket.send} then
 * sends that instance with the fields of the last {@code Equip} the client sent or received.
 *
 * <p>When the stale player id is outside 0..3 the server logs two lines and discards the packet.
 * When it is the sender's own index the server accepts the packet and sets the sender's hands to
 * the stale item ids, which unequips or swaps back a weapon the player just equipped.
 *
 * <p>The patch replaces the {@code isLocal()} call inside that one method with {@code
 * DropHeldItemEquipGuard.shouldSendEquip}, which is true only for a local player. The drop itself
 * still runs for every character.
 *
 * <p>Why a client bytecode patch: the send sits in a private Java method called from the zombie
 * climb states, with no Lua event before it and no existing Storm hook on the client send path. The
 * server ({@link io.pzstorm.storm.patch.fixes.EquipPacketInvalidIndexDropPatch}) can silence the
 * log, but it cannot tell an accepted stale packet from a real one.
 *
 * <p>Fails soft. If the method or its {@code isLocal()} call is gone the patch logs and leaves the
 * class vanilla. Re-validate on a PZ update: {@code tryPerformDropHeldItem} must still gate its
 * {@code Equip} send on exactly one {@code isLocal()} call.
 */
public class DropHeldItemEquipSendGuardPatch extends StormClassTransformer {

    private static final String TARGET = "zombie.characters.IsoGameCharacter";
    private static final String METHOD = "tryPerformDropHeldItem";
    private static final String GUARD =
            "io.pzstorm.storm.advice.client.dropequipguard.DropHeldItemEquipGuard";

    public DropHeldItemEquipSendGuardPatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            TypeDescription target = typePool.describe(TARGET).resolve();
            ElementMatcher.Junction<MethodDescription> dropMethod =
                    ElementMatchers.named(METHOD).and(ElementMatchers.takesArguments(1));
            if (target.getDeclaredMethods().filter(dropMethod).size() != 1) {
                throw new IllegalStateException(
                        "IsoGameCharacter no longer declares one 1-arg " + METHOD);
            }
            MethodDescription guard =
                    typePool.describe(GUARD)
                            .resolve()
                            .getDeclaredMethods()
                            .filter(ElementMatchers.named("shouldSendEquip"))
                            .getOnly();
            return builder.visit(
                    MemberSubstitution.strict()
                            .method(
                                    ElementMatchers.named("isLocal")
                                            .and(ElementMatchers.takesArguments(0))
                                            .and(
                                                    ElementMatchers.isDeclaredBy(
                                                            ElementMatchers.named(TARGET))))
                            .replaceWith(guard)
                            .on(dropMethod));
        } catch (Throwable t) {
            LOGGER.error(
                    "DropHeldItemEquipSendGuardPatch is off; owned zombies keep sending stale"
                            + " Equip packets",
                    t);
            return builder;
        }
    }
}
