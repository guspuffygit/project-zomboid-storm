package io.pzstorm.storm.advice.client.microphoneguard;

import net.bytebuddy.asm.Advice;

/** Skips a recording call and returns zero while {@link MicrophoneGuard} blocks recording. */
public class RecordingCallAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean onEnter() {
        return MicrophoneGuard.isRecordingBlocked();
    }
}
