package io.pzstorm.storm.advice.neighbourpass;

import net.bytebuddy.asm.Advice;

/** Brackets {@code IsoChunk.loadInMainThread()}. */
public class PassAdvice {

    @Advice.OnMethodEnter
    public static long onEnter(@Advice.This Object self) {
        return NeighbourPass.begin(self);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(@Advice.Enter long started) {
        NeighbourPass.end(started);
    }
}
