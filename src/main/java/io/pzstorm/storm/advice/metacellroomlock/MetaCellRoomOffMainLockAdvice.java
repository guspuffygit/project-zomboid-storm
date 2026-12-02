package io.pzstorm.storm.advice.metacellroomlock;

import net.bytebuddy.asm.Advice;
import zombie.GameWindow;

/**
 * Holds {@link MetaCellRoomLock#LOCK} for the whole method off the main thread. Only the main
 * thread writes the structures these methods read, so its own reads cannot race and skip the lock.
 */
public class MetaCellRoomOffMainLockAdvice {

    @Advice.OnMethodEnter
    public static boolean onEnter() {
        if (Thread.currentThread() == GameWindow.gameThread) {
            return false;
        }
        MetaCellRoomLock.LOCK.lock();
        return true;
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(@Advice.Enter boolean locked) {
        if (locked) {
            MetaCellRoomLock.LOCK.unlock();
        }
    }
}
