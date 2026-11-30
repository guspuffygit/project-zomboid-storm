package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.metrics.PvpHitsAlwaysDamageMetrics;
import io.pzstorm.storm.metrics.StormPerformanceSandboxMetrics;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import zombie.CombatManager;
import zombie.network.GameServer;
import zombie.network.fields.hit.Hit;

/**
 * Server-side: every player-on-player hit that reaches the server does damage, gated on {@code
 * Storm.PvpHitsAlwaysDamage} (default off = vanilla).
 *
 * <p>The server rolls hit chance for player targets in {@code Hit.roll}. Under {@code
 * FirearmUseDamageChance = 3} a failed roll stays in the packet with {@code isMiss} set, and {@code
 * Hit.process} skips it. Clearing {@code isMiss} on entry to {@code PlayerHitPlayerPacket.process},
 * after the roll and before the damage, makes the server's own hit, the relay to other clients, and
 * the combat log all see a normal hit. Zombie and animal hits use other packets and are untouched.
 *
 * <p>{@code isIgnoreDamage} carries only the wielder's shove state ({@code
 * CombatManager.isIgnoreHitCountDamage}) and is left alone, so a shove that missed lands as a push
 * with no body damage.
 */
public final class PvpHitsAlwaysDamage {

    public static final boolean DEFAULT_ENABLED = false;

    private static final long FAILURE_LOG_INTERVAL_MS = 5000L;
    private static final VarHandle IS_MISS = hitHandle("isMiss", boolean.class);
    private static final VarHandle HIT_DATA = hitHandle("hitData", CombatManager.HitData.class);

    public static final LongAdder restored = new LongAdder();

    private static volatile boolean enabled = DEFAULT_ENABLED;
    private static long lastFailureLogMs;

    static {
        PvpHitsAlwaysDamageMetrics.init();
    }

    private PvpHitsAlwaysDamage() {}

    /**
     * Applies the {@code Storm.PvpHitsAlwaysDamage} sandbox option and pushes it to the gauge.
     * Single mutation point.
     */
    public static boolean setEnabled(boolean value) {
        enabled = value;
        StormPerformanceSandboxMetrics.setPvpHitsAlwaysDamage(value);
        return value;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** Runs on entry to {@code PlayerHitPlayerPacket.process}; acts on the server only. */
    public static void beforeProcess(List<?> hits) {
        if (!enabled || !GameServer.server) {
            return;
        }
        try {
            int cleared = clearMiss(hits);
            if (cleared > 0) {
                restored.add(cleared);
            }
        } catch (Throwable t) {
            logFailure(t);
        }
    }

    /** Clears the rolled {@code isMiss} on each hit and returns how many were set. */
    static int clearMiss(List<?> hits) {
        if (hits == null || IS_MISS == null || HIT_DATA == null) {
            return 0;
        }
        int cleared = 0;
        for (Object o : hits) {
            if (!(o instanceof Hit hit)
                    || !(HIT_DATA.get(hit) instanceof CombatManager.HitData data)
                    || !data.isMiss()) {
                continue;
            }
            HIT_DATA.set(
                    hit,
                    new CombatManager.HitData(
                            data.hitHead(),
                            data.hitLegs(),
                            data.isIgnoreDamage(),
                            data.isPiercedTargetDamageReduction(),
                            data.isValidHitLocation(),
                            false));
            IS_MISS.set(hit, false);
            cleared++;
        }
        return cleared;
    }

    private static VarHandle hitHandle(String name, Class<?> type) {
        try {
            return MethodHandles.privateLookupIn(Hit.class, MethodHandles.lookup())
                    .findVarHandle(Hit.class, name, type);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.error("Storm: Hit.{} is gone; PvpHitsAlwaysDamage is inert", name, e);
            return null;
        }
    }

    private static void logFailure(Throwable t) {
        long now = System.currentTimeMillis();
        if (now - lastFailureLogMs < FAILURE_LOG_INTERVAL_MS) {
            return;
        }
        lastFailureLogMs = now;
        LOGGER.warn("Storm: PvP hit damage restore failed: {}", t.toString());
    }
}
