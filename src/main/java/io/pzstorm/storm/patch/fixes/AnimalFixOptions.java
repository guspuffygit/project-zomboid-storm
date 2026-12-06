package io.pzstorm.storm.patch.fixes;

import io.pzstorm.storm.advice.apop.ApopCellFiles;
import zombie.network.GameServer;

/**
 * The five {@code Storm.Animal*} sandbox options that turn Storm's animal fixes on, each off by
 * default. {@code StormPerformanceSandboxApplier} sets them at {@code OnServerStarted} and on every
 * admin sandbox push.
 *
 * <p>Sandbox options exist only on the server. Each getter returns true on any other JVM, so the
 * client halves of both-JVM fixes stay on. With an option off, a dedicated server runs vanilla for
 * that group.
 *
 * <p>A setter that turns its group off drops the in-memory state that group built, so turning it
 * back on later starts clean.
 */
public final class AnimalFixOptions {

    private static volatile boolean cellCustody;
    private static volatile boolean heldFixes;
    private static volatile boolean coopFixes;
    private static volatile boolean mapCleanup;
    private static volatile boolean syncFairness;

    private AnimalFixOptions() {}

    /** Custody across cell borders, load dedupe and re-id, and the mother relink. */
    public static boolean cellCustody() {
        return !GameServer.server || cellCustody;
    }

    /** Held, crated and contained animals: saved onlineIDs, login, logout, grow and drop. */
    public static boolean heldFixes() {
        return !GameServer.server || heldFixes;
    }

    /** Full-coop fallbacks, the coop-accept detach and nest-box hens. */
    public static boolean coopFixes() {
        return !GameServer.server || coopFixes;
    }

    /** Map invariant skip for animals gone during their own tick, and the trailer grow release. */
    public static boolean mapCleanup() {
        return !GameServer.server || mapCleanup;
    }

    /** Animal sync request queue and the fair update scan. */
    public static boolean syncFairness() {
        return !GameServer.server || syncFairness;
    }

    public static void setCellCustody(boolean on) {
        boolean was = cellCustody;
        cellCustody = on;
        if (was && !on) {
            ApopCellFiles.forgetCustody();
        }
    }

    public static void setHeldFixes(boolean on) {
        boolean was = heldFixes;
        heldFixes = on;
        if (was != on) {
            AnimalOidContinuity.forgetSaved();
        }
    }

    public static void setCoopFixes(boolean on) {
        coopFixes = on;
    }

    public static void setMapCleanup(boolean on) {
        mapCleanup = on;
    }

    public static void setSyncFairness(boolean on) {
        boolean was = syncFairness;
        syncFairness = on;
        if (was && !on) {
            AnimalSyncRequestQueue.reset();
            AnimalSyncFairScan.reset();
        }
    }

    /** Sets every option at once (tests). */
    public static void setAll(boolean on) {
        setCellCustody(on);
        setHeldFixes(on);
        setCoopFixes(on);
        setMapCleanup(on);
        setSyncFairness(on);
    }
}
