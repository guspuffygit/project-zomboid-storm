package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Stops a client from emptying another hen's nest slot. See {@link HutchNestBoxClientSync}.
 * Client-only, because the stale index and the slot it empties exist only in the client's copy and
 * the packet field the server already sends is ignored on that branch. Re-check {@code
 * NetworkPlayerAI.parse(AnimalPacket)}'s location-1 branch on every PZ update.
 */
public class HutchNestBoxClientSyncPatch extends StormClassTransformer {

    private static final String ADVICE =
            "io.pzstorm.storm.advice.hutchnestboxclientsync.NestBoxParseAdvice";

    public HutchNestBoxClientSyncPatch() {
        super("zombie.characters.NetworkPlayerAI");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator)
                        .on(
                                ElementMatchers.named("parse")
                                        .and(ElementMatchers.takesArguments(1))
                                        .and(
                                                ElementMatchers.takesArgument(
                                                        0,
                                                        ElementMatchers.named(
                                                                "zombie.network.packets.character.AnimalPacket")))));
    }
}
