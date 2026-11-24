package io.pzstorm.storm.patch.performance;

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
 * Sends the file-sound load and play of {@code FMODSoundEmitter.addSound} to {@code
 * StormSoundStreams}, so the first play of a large file opens a stream instead of decoding the
 * whole file on the game thread.
 *
 * <p>Client only. A weave whose call counts differ from the audited shape leaves the class vanilla.
 *
 * <p>Re-validate on a game update: {@code addSound} still making exactly one {@code
 * FMODManager.loadSound(String)} call followed by one {@code javafmod.FMOD_System_PlaySound} call
 * on its result; {@code FMODManager.loadSound(String)} still creating the sound with mode 16 and
 * caching it in the private {@code fileToSoundMap} keyed by absolute path; the {@code FileSound} of
 * a play still never reading its sound handle after {@code addSound}.
 */
public class SoundEmitterStreamLoadPatch extends StormClassTransformer {

    static final String HELPER = "io.pzstorm.storm.advice.soundstream.StormSoundStreams";
    static final String HELPER_INTERNAL = HELPER.replace('.', '/');
    static final String MANAGER = "fmod.fmod.FMODManager";
    static final String MANAGER_INTERNAL = MANAGER.replace('.', '/');
    static final String JAVAFMOD = "fmod.javafmod";
    static final String JAVAFMOD_INTERNAL = JAVAFMOD.replace('.', '/');

    public SoundEmitterStreamLoadPatch() {
        super("fmod.fmod.FMODSoundEmitter");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error(
                    "SoundEmitterStreamLoadPatch: {}; leaving FMODSoundEmitter vanilla",
                    e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, "addSound", null, HELPER_INTERNAL, "loadSound", 1);
        WeaveCheck.require(woven, "addSound", null, HELPER_INTERNAL, "playSound", 1);
        WeaveCheck.require(woven, "addSound", null, MANAGER_INTERNAL, "loadSound", 0);
        WeaveCheck.require(woven, "addSound", null, JAVAFMOD_INTERNAL, "FMOD_System_PlaySound", 0);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription helper = typePool.describe(HELPER).resolve();
        return builder.visit(
                MemberSubstitution.relaxed()
                        .method(declared("loadSound", 1, MANAGER))
                        .replaceWith(helperMethod(helper, "loadSound"))
                        .method(declared("FMOD_System_PlaySound", 2, JAVAFMOD))
                        .replaceWith(helperMethod(helper, "playSound"))
                        .on(ElementMatchers.named("addSound")));
    }

    private static ElementMatcher.Junction<MethodDescription> declared(
            String name, int arguments, String owner) {
        return ElementMatchers.<MethodDescription>named(name)
                .and(ElementMatchers.takesArguments(arguments))
                .and(ElementMatchers.isDeclaredBy(ElementMatchers.named(owner)));
    }

    private static MethodDescription helperMethod(TypeDescription helper, String name) {
        return helper.getDeclaredMethods().filter(ElementMatchers.named(name)).getOnly();
    }
}
