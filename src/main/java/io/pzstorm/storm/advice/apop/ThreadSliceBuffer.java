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
 *
 * <p>{@link #reserve} swaps in a bigger buffer for one read that needs more than 10 MB, and {@link
 * #release} drops it again, so the thread does not keep the large buffer alive.
 */
public final class ThreadSliceBuffer {

    private static final class Slot {
        final ByteBuffer base = ByteBuffer.allocate(SliceY.SliceBuffer.capacity());
        ByteBuffer oversized;
    }

    private static final ThreadLocal<Slot> SLOT = ThreadLocal.withInitial(Slot::new);

    private ThreadSliceBuffer() {}

    public static ByteBuffer get() {
        Slot slot = SLOT.get();
        return slot.oversized != null ? slot.oversized : slot.base;
    }

    /** Capacity of the regular per-thread buffer. */
    public static int baseCapacity() {
        return SLOT.get().base.capacity();
    }

    /** Makes {@link #get} return a buffer of at least {@code bytes} on this thread. */
    public static void reserve(int bytes) {
        Slot slot = SLOT.get();
        if (bytes > slot.base.capacity()) {
            slot.oversized = ByteBuffer.allocate(bytes);
        }
    }

    public static void release() {
        SLOT.get().oversized = null;
    }
}
