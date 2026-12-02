package io.pzstorm.storm.advice.metacellroomlock;

import net.bytebuddy.asm.Advice;

/** Holds {@link MetaCellRoomLock#LOCK} for the whole method on every thread. */
public class MetaCellRoomLockAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        MetaCellRoomLock.LOCK.lock();
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        MetaCellRoomLock.LOCK.unlock();
    }
}
