package io.pzstorm.storm.advice.hutchnestboxclientload;

import io.pzstorm.storm.patch.fixes.HutchNestBoxClientSync;
import net.bytebuddy.asm.Advice;

/** Inlined around {@code IsoHutch.NestBox.load(ByteBuffer, int)}. */
public class NestBoxLoadAdvice {

    @Advice.OnMethodEnter
    public static Object onEnter(@Advice.FieldValue("animal") Object animal) {
        return animal;
    }

    @Advice.OnMethodExit
    public static void onExit(@Advice.This Object box, @Advice.Enter Object prior) {
        HutchNestBoxClientSync.dropLoadedNestHen(box, prior);
    }
}
