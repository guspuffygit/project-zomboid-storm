package io.pzstorm.storm.advice.client.mainthread;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import zombie.core.znet.SteamFriends;

/**
 * Caches Steam persona names for {@code getSteamProfileNameFromSteamID}. The native lookup costs a
 * few milliseconds per player, and the scoreboard asks for every online player on each update. A
 * cached name is returned at once and refreshed on a worker after {@link #STALE_NANOS}. An unknown
 * id is looked up inline while the frame has budget left, and past that it returns an empty name
 * and resolves on the worker, so the next scoreboard update shows it.
 */
public final class StormSteamNames {

    static final long STALE_NANOS = 600_000_000_000L;
    static final long INLINE_BUDGET_NANOS = 4_000_000L;
    static final long BUDGET_WINDOW_NANOS = 100_000_000L;

    private static final ConcurrentHashMap<Long, Entry> NAMES = new ConcurrentHashMap<>();
    private static volatile boolean enabled = true;
    private static volatile boolean broken;
    private static long windowStart;
    private static long windowSpent;
    private static long hits;
    private static long inline;
    private static long deferred;

    private StormSteamNames() {}

    public static String name(long steamId) {
        if (broken || !enabled) {
            return SteamFriends.GetFriendPersonaName(steamId);
        }
        try {
            long now = System.nanoTime();
            Entry entry = NAMES.get(steamId);
            if (entry != null && entry.name != null) {
                hits++;
                if (now - entry.resolved >= STALE_NANOS) {
                    resolveLater(steamId, entry);
                }
                return entry.name;
            }
            if (entry == null) {
                entry = NAMES.computeIfAbsent(steamId, key -> new Entry());
            }
            if (now - windowStart > BUDGET_WINDOW_NANOS) {
                windowStart = now;
                windowSpent = 0L;
            }
            if (windowSpent < INLINE_BUDGET_NANOS) {
                String name = SteamFriends.GetFriendPersonaName(steamId);
                long done = System.nanoTime();
                windowSpent += done - now;
                inline++;
                entry.name = name;
                entry.resolved = done;
                return name;
            }
            deferred++;
            resolveLater(steamId, entry);
            return "";
        } catch (Throwable t) {
            broken = true;
            return SteamFriends.GetFriendPersonaName(steamId);
        }
    }

    private static void resolveLater(long steamId, Entry entry) {
        if (!entry.pending.compareAndSet(false, true)) {
            return;
        }
        StormWorker.run(
                () -> {
                    try {
                        String name = SteamFriends.GetFriendPersonaName(steamId);
                        if (name != null) {
                            entry.name = name;
                        }
                        entry.resolved = System.nanoTime();
                    } catch (Throwable t) {
                        broken = true;
                    } finally {
                        entry.pending.set(false);
                    }
                });
    }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    public static String stats() {
        return "names="
                + NAMES.size()
                + " hits="
                + hits
                + " inline="
                + inline
                + " deferred="
                + deferred
                + " enabled="
                + enabled
                + " broken="
                + broken;
    }

    private static final class Entry {
        final AtomicBoolean pending = new AtomicBoolean();
        volatile String name;
        volatile long resolved;
    }
}
