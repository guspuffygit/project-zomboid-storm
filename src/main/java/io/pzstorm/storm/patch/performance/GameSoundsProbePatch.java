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
 * Client only. {@code GameSounds.getOrCreateSound} decodes a whole sound file on the game thread
 * the first time a name without a script entry is asked for, only to learn whether the file is a
 * sound. This routes that load to {@code StormSoundStreams.probeSound}, which skips the decode for
 * a large file and leaves the first play to the streaming path of {@link
 * SoundEmitterStreamLoadPatch}.
 *
 * <p>Fail-soft: a weave without exactly one helper call in that method leaves the class vanilla.
 * Re-validate on a game update that it still calls {@code FMODManager.loadSound(String)} once and
 * only tests the result against zero.
 */
public class GameSoundsProbePatch extends StormClassTransformer {

    static final String METHOD = "getOrCreateSound";

    public GameSoundsProbePatch() {
        super("zombie.GameSounds");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("GameSoundsProbePatch: {}; leaving GameSounds vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(
                woven, METHOD, null, SoundEmitterStreamLoadPatch.HELPER_INTERNAL, "probeSound", 1);
        WeaveCheck.require(
                woven, METHOD, null, SoundEmitterStreamLoadPatch.MANAGER_INTERNAL, "loadSound", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(SoundEmitterStreamLoadPatch.HELPER).resolve();
        MethodDescription probe =
                helper.getDeclaredMethods().filter(ElementMatchers.named("probeSound")).getOnly();
        return builder.visit(
                MemberSubstitution.relaxed()
                        .method(
                                ElementMatchers.<MethodDescription>named("loadSound")
                                        .and(ElementMatchers.takesArguments(1))
                                        .and(
                                                ElementMatchers.isDeclaredBy(
                                                        ElementMatchers.named(
                                                                SoundEmitterStreamLoadPatch
                                                                        .MANAGER))))
                        .replaceWith(probe)
                        .on(ElementMatchers.named(METHOD)));
    }
}
