package io.pzstorm.storm.advice.apop;

import java.nio.ByteBuffer;
import zombie.iso.SliceY;

/**
 * Per-thread stand-in for {@code SliceY.SliceBuffer}, the 10 MB scratch buffer vanilla shares
 * across every save and load. {@link io.pzstorm.storm.patch.fixes.SliceBufferPrivatePatch}
 * redirects the vanilla users that touch the shared buffer without {@code SliceY.SliceBufferLock}
 * here, so a save on the shutdown-hook thread can no longer overwrite a load on the main thread.
 *
 * <p>No lock is involved, so these call sites cannot deadlock against the hook thread holding
 * {@code SliceBufferLock} through {@code ServerMap.QueuedSaveAll}.
 */
public final class ThreadSliceBuffer {

    private static final ThreadLocal<ByteBuffer> BUFFER =
            ThreadLocal.withInitial(() -> ByteBuffer.allocate(SliceY.SliceBuffer.capacity()));

    private ThreadSliceBuffer() {}

    public static ByteBuffer get() {
        return BUFFER.get();
    }
}
