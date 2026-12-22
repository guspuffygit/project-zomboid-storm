package io.pzstorm.storm.patch.client;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only, active on Linux. Stops the crash at boot when the default microphone is not
 * connected.
 *
 * <p>In that state every FMOD recording call segfaults (see {@code
 * io.pzstorm.storm.advice.client.microphoneguard.MicrophoneGuard}). {@code
 * VoiceManager.InitVMClient} makes the first one in {@code GameWindow.enter}, before the voice
 * option is read. The hooks skip every recording call the game makes, so {@code
 * FMOD_System_GetRecordNumDrivers} returns 0 and vanilla takes its own "Microphone not found" path,
 * which still plays other players' voices.
 *
 * <p>Why a client bytecode patch: the crash is native and happens before the menu, so neither Lua
 * nor a Java catch can stop it. Fail-soft: an audio server that cannot be asked leaves every call
 * vanilla. Re-validate on a game update: {@code VoiceManager} and {@code Core} make no recording
 * call outside {@link #RECORDING_CALLS}, {@code FMOD_Sound_GetData} still runs only while {@code
 * initialiseRecDev} is true, and {@code FMOD_System_Init} still runs once per process.
 */
public class MissingMicrophoneCrashPatch extends StormClassTransformer {

    static final String[] RECORDING_CALLS = {
        "FMOD_System_CreateRecordSound",
        "FMOD_System_GetRecordNumDrivers",
        "FMOD_System_GetRecordDriverInfo",
        "FMOD_System_GetRecordPosition",
        "FMOD_System_RecordStart",
        "FMOD_System_RecordStop"
    };

    private static final String PKG = "io.pzstorm.storm.advice.client.microphoneguard.";

    public MissingMicrophoneCrashPatch() {
        super("fmod.javafmod");
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                        Advice.to(typePool.describe(PKG + "AudioStartAdvice").resolve(), locator)
                                .on(ElementMatchers.named("FMOD_System_Init")))
                .visit(
                        Advice.to(typePool.describe(PKG + "RecordingCallAdvice").resolve(), locator)
                                .on(ElementMatchers.namedOneOf(RECORDING_CALLS)));
    }
}
