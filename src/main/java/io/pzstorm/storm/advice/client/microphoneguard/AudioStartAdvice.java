package io.pzstorm.storm.advice.client.microphoneguard;

import net.bytebuddy.asm.Advice;

/** Hook on {@code javafmod.FMOD_System_Init}, which lists the recording devices. */
public class AudioStartAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        MicrophoneGuard.onAudioStart();
    }
}
