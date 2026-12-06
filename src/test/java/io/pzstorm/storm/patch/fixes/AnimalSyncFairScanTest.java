package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.patch.performance.AnimalSyncManagerUpdatePatch;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/** Verifies {@link AnimalSyncFairScanPatch} and the scan rotation it weaves in. */
class AnimalSyncFairScanTest implements UnitTest {

    private static final String HELPER = "io/pzstorm/storm/patch/fixes/AnimalSyncFairScan";
    private static final int CAP = AnimalSyncFairScan.MAX_PER_PACKET;

    @Test
    void patchReplacesTheScanListOfSendUpdateToClientOnly() throws Exception {
        byte[] raw = readClassBytes("zombie/popman/animal/AnimalSynchronizationManager.class");
        byte[] transformed = new AnimalSyncFairScanPatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, scan(raw, null).calls);
        assertEquals(2, scan(transformed, null).calls);
        assertEquals(2, scan(transformed, "sendUpdateToClient").calls);
        assertEquals(0, scan(raw, "sendUpdateToClient").listStores);
        assertEquals(1, scan(transformed, "sendUpdateToClient").listStores);
    }

    @Test
    void patchStacksWithTheOtherSyncPatches() throws Exception {
        byte[] raw = readClassBytes("zombie/popman/animal/AnimalSynchronizationManager.class");
        byte[] timed = new AnimalSyncManagerUpdatePatch().transform(raw);
        assertNotNull(timed);
        byte[] queued = new AnimalSyncRequestQueuePatch().transform(timed);
        assertNotNull(queued);
        byte[] all = new AnimalSyncFairScanPatch().transform(queued);
        assertNotNull(all);
        assertEquals(2, scan(all, "sendUpdateToClient").calls);
        assertEquals(1, scan(all, "sendUpdateToClient").listStores);
    }

    @Test
    void rotationStartsAtTheCursorAndWraps() {
        LinkedHashSet<Short> out = new LinkedHashSet<>();
        AnimalSyncFairScan.rotate(ids(9, 3, -2), ids(7, 5), (short) 6, out);
        assertEquals(List.of((short) 7, (short) 9, (short) -2, (short) 3, (short) 5), list(out));

        AnimalSyncFairScan.rotate(ids(1, 2), null, (short) 10, out);
        assertEquals(List.of((short) 1, (short) 2), list(out));
    }

    @Test
    void cursorMovesPastTheLastAnimalSentInRotatedOrder() {
        assertEquals(
                (short) 13, AnimalSyncFairScan.nextCursor(ids(5, 9, 12), ids(20), (short) 5, true));
        assertEquals(
                (short) 4, AnimalSyncFairScan.nextCursor(ids(30, 3, -7), ids(6), (short) 20, true));
        assertEquals(
                Short.MIN_VALUE,
                AnimalSyncFairScan.nextCursor(ids(Short.MAX_VALUE), ids(1), (short) 100, true));
        assertEquals((short) 20, AnimalSyncFairScan.nextCursor(ids(), ids(25), (short) 20, true));
    }

    @Test
    void cursorAfterAWalkInVanillaOrderKeepsTheOldOneOrStartsAtTheLowestLoser() {
        assertEquals(
                (short) 50,
                AnimalSyncFairScan.nextCursor(ids(1, 99), ids(7, 3), (short) 50, false));
        assertEquals(
                (short) -4, AnimalSyncFairScan.nextCursor(ids(1, 99), ids(9, -4), null, false));
    }

    @Test
    void calmClientKeepsVanillaOrderAndTheCursorSurvivesIt() {
        Sim sim = new Sim(Hooks.FAIR, true, 950, Set.of(), Set.of());
        HashSet<Short> big = range(0, 400);
        sim.known.addAll(big);
        sim.stale(big);

        sim.frame(big);
        assertEquals(250, sim.lastOverflow);
        assertSame(big, sim.lastWalk);

        sim.frame(big);
        assertTrue(sim.lastWalk instanceof LinkedHashSet<?>);
        assertEquals((short) 150, first(sim.lastWalk));

        sim.frame(range(0, 10));
        assertEquals(0, sim.lastOverflow);

        sim.frame(big);
        assertSame(big, sim.lastWalk, "no rotation after a frame without overflow");
        assertTrue(sim.lastOverflow > 0);
        sim.frame(big);
        assertEquals((short) 300, first(sim.lastWalk), "the cursor outlives the calm frame");
    }

    @Test
    void everyLoserIsFlaggedDueAndCarriedUntilSent() {
        Sim sim = new Sim(Hooks.FAIR, true, 100, Set.of(), Set.of());
        HashSet<Short> world = range(0, 400);
        sim.known.addAll(world);
        sim.frame(world);
        sim.advance(1000);
        Set<Short> sent = sim.frame(world);
        assertEquals(CAP, sent.size());
        HashSet<Short> losers = new HashSet<>(world);
        losers.removeAll(sent);
        assertEquals(losers, sim.extraUpdate.get(sim.connection));

        HashSet<Short> served = new HashSet<>(sent);
        served.addAll(sim.frame(ids()));
        served.addAll(sim.frame(ids()));
        assertEquals(world, served, "100 ms later every loser's timer says not due");
        assertTrue(sim.extraUpdate.get(sim.connection).isEmpty());
    }

    @Test
    void ownedFlagIsDroppedWhenTheAnimalLeavesRange() {
        Sim sim = new Sim(Hooks.FAIR, true, 100, Set.of(), Set.of());
        HashSet<Short> world = range(0, 400);
        sim.known.addAll(world);
        sim.frame(world);
        sim.advance(1000);
        sim.frame(world);
        sim.relevant = id -> id < 200;
        sim.frame(world);
        assertTrue(sim.frame(world).isEmpty());
        for (Short id : sim.extraUpdate.get(sim.connection)) {
            assertTrue(id < 200, "flag left for out-of-range " + id);
        }
    }

    @Test
    void gameThatServesTheOverflowItselfGetsNoCarryOrFlags() {
        Sim sim = new Sim(Hooks.FAIR, false, 100, Set.of(), Set.of());
        HashSet<Short> world = range(0, 400);
        sim.known.addAll(world);
        sim.frame(world);
        sim.advance(1000);
        sim.frame(world);
        assertTrue(sim.extraUpdate.get(sim.connection).isEmpty());
        sim.frame(world);
        assertSame(world, sim.lastWalk);
    }

    /**
     * About 8,000 animals in range of a client that just walked back to the pens: the client knows
     * none of them and the server's timers for them are stale. Every frame offers every animal, a
     * frame takes 950 ms, 30% are on screen and 10% walk. A client learns an animal from the answer
     * to its request, which it sends after the first update for an id it lacks.
     */
    @Test
    void reloadOf8000AnimalsIsServedWithinOneSweep() {
        Random random = new Random(11);
        HashSet<Short> world = new HashSet<>();
        while (world.size() < 8000) {
            world.add((short) (1 + random.nextInt(32000)));
        }
        HashSet<Short> onScreen = new HashSet<>();
        HashSet<Short> moving = new HashSet<>();
        for (Short id : world) {
            if (random.nextInt(10) < 3) {
                onScreen.add(id);
            }
            if (random.nextInt(10) == 0) {
                moving.add(id);
            }
        }

        Reload vanilla = reload(world, onScreen, moving, null);
        Reload fair = reload(world, onScreen, moving, Hooks.FAIR);
        System.out.println("reload of " + world.size() + " animals, 950 ms frames, 150 per frame");
        System.out.println("  vanilla 42.22.2: " + vanilla);
        System.out.println("  fair scan:       " + fair);

        int sweep = ceilDiv(2 * world.size(), CAP);
        assertTrue(vanilla.missingAt300s > 0, "vanilla is expected to leave animals unknown");
        assertEquals(0, fair.missingAt300s);
        assertTrue(fair.allKnown <= sweep + 10, "every animal known by frame " + fair.allKnown);
    }

    /**
     * 4,000 known animals tick at 100 ms frames. Movers get an extra update each time they change
     * square. No animal may go without an update for longer than one sweep of every due update.
     */
    @Test
    void steadyStateServesEveryAnimalWithinOneSweep() {
        Random random = new Random(3);
        HashSet<Short> world = new HashSet<>();
        while (world.size() < 4000) {
            world.add((short) random.nextInt());
        }
        HashSet<Short> onScreen = new HashSet<>();
        HashSet<Short> moving = new HashSet<>();
        for (Short id : world) {
            if (random.nextInt(10) < 3) {
                onScreen.add(id);
            }
            if (random.nextInt(10) == 0) {
                moving.add(id);
            }
        }
        int vanilla = longestGap(world, onScreen, moving, null);
        int fair = longestGap(world, onScreen, moving, Hooks.FAIR);
        System.out.println("4000 animals, 100 ms frames, longest gap between updates in frames");
        System.out.println("  vanilla 42.22.2: " + vanilla + ", fair scan: " + fair);
        assertTrue(fair <= ceilDiv(world.size(), CAP) + 10, "longest gap " + fair);
        assertTrue(fair < vanilla);
    }

    /**
     * A nest-box hen is offered once every 3.5 s next to 4,000 ticking animals. Her first offer
     * that finds her timer due is frame 36, and from there she is owed until the sweep reaches her.
     */
    @Test
    void henOfferedEvery35FramesIsSentWithinOneSweepOfHerOffer() {
        HashSet<Short> world = range(0, 4000);
        short hen = 8191;
        HashSet<Short> withHen = new HashSet<>(world);
        withHen.add(hen);
        IntFunction<HashSet<Short>> offered = f -> f % 35 == 1 ? withHen : world;

        Integer vanilla = henFirstSent(world, offered, hen, null);
        Integer fair = henFirstSent(world, offered, hen, Hooks.FAIR);
        System.out.println("hen: vanilla " + vanilla + ", fair scan " + fair + " (frames)");
        assertNull(vanilla, "vanilla 42.22.2 is expected to drop the hen every time");
        assertNotNull(fair);
        assertTrue(fair <= 36 + ceilDiv(world.size(), CAP), "hen first sent in frame " + fair);
    }

    @Test
    void adviceIgnoresBadInput() {
        assertNull(AnimalSyncFairScan.enter(null, null, null, null, null, null, 0));
        Object notAList = new Object();
        assertSame(
                notAList,
                AnimalSyncFairScan.enter(notAList, null, new Object(), notAList, null, null, 0));
        HashSet<Short> received = ids(1);
        assertSame(
                received, AnimalSyncFairScan.enter(received, null, null, received, null, null, 0));
        AnimalSyncFairScan.exit(null, null, null, null, null, 0);
        AnimalSyncFairScan.exit(received, null, new Object(), notAList, null, 0);
    }

    private record Reload(
            int allFirstUpdate, int medianKnown, int p90Known, int allKnown, int missingAt300s) {
        @Override
        public String toString() {
            return "every animal updated by "
                    + seconds(allFirstUpdate)
                    + ", known: median "
                    + seconds(medianKnown)
                    + ", p90 "
                    + seconds(p90Known)
                    + ", max "
                    + seconds(allKnown)
                    + ", unknown at 300 s "
                    + missingAt300s;
        }

        private static String seconds(int frame) {
            return frame < 0 ? "never" : frame + " frames (" + frame * 95 / 100 + " s)";
        }
    }

    private static Reload reload(
            Set<Short> world, Set<Short> onScreen, Set<Short> moving, Hooks hooks) {
        Sim sim = new Sim(hooks, true, 950, onScreen, moving);
        sim.stale(world);
        HashSet<Short> received = new HashSet<>(world);
        int framesAt300s = 300_000 / 950;
        int missingAt300s = -1;
        for (int f = 1; f <= 600; f++) {
            sim.frame(received);
            if (f == framesAt300s) {
                missingAt300s = world.size() - sim.firstKnown.size();
            }
        }
        List<Integer> known = new ArrayList<>(sim.firstKnown.values());
        Collections.sort(known);
        boolean all = known.size() == world.size();
        return new Reload(
                sim.firstUpdate.size() == world.size()
                        ? Collections.max(sim.firstUpdate.values())
                        : -1,
                percentile(known, world.size(), 50),
                percentile(known, world.size(), 90),
                all ? known.get(known.size() - 1) : -1,
                missingAt300s);
    }

    /** Frame by which {@code pct} percent of {@code total} animals were known, or -1. */
    private static int percentile(List<Integer> sortedFrames, int total, int pct) {
        int index = (int) Math.ceil(total * pct / 100.0) - 1;
        return index < sortedFrames.size() ? sortedFrames.get(index) : -1;
    }

    private static int longestGap(
            Set<Short> world, Set<Short> onScreen, Set<Short> moving, Hooks hooks) {
        Sim sim = new Sim(hooks, true, 100, onScreen, moving);
        sim.known.addAll(world);
        HashSet<Short> received = new HashSet<>(world);
        Map<Short, Integer> last = new HashMap<>();
        int warm = 100;
        int frames = 1100;
        int longest = 0;
        for (int f = 1; f <= frames; f++) {
            for (Short id : sim.frame(received)) {
                if (f > warm) {
                    longest = Math.max(longest, f - last.getOrDefault(id, warm));
                }
                last.put(id, f);
            }
        }
        for (Short id : world) {
            longest = Math.max(longest, frames - last.getOrDefault(id, warm));
        }
        return longest;
    }

    private static Integer henFirstSent(
            Set<Short> world, IntFunction<HashSet<Short>> offered, short hen, Hooks hooks) {
        Sim sim = new Sim(hooks, true, 100, Set.of(), Set.of());
        sim.known.addAll(world);
        sim.known.add(hen);
        Random random = new Random(5);
        for (Short id : world) {
            sim.timers.put(id, new SimLimit(1000, -random.nextInt(1000)));
        }
        for (int f = 1; f <= 500; f++) {
            if (sim.frame(offered.apply(f)).contains(hen)) {
                return f;
            }
        }
        return null;
    }

    /** The advice seam: vanilla when null. */
    private interface Hooks {
        Object enter(
                Object received,
                Object extraUpdate,
                Object connection,
                Object toSendList,
                Object packetPending,
                Object packetUpdated,
                long now);

        void exit(
                Object received,
                Object extraUpdate,
                Object connection,
                Object toSendList,
                Object packetUpdated,
                long now);

        Hooks FAIR =
                new Hooks() {
                    @Override
                    public Object enter(
                            Object received,
                            Object extraUpdate,
                            Object connection,
                            Object toSendList,
                            Object packetPending,
                            Object packetUpdated,
                            long now) {
                        return AnimalSyncFairScan.enter(
                                received,
                                extraUpdate,
                                connection,
                                toSendList,
                                packetPending,
                                packetUpdated,
                                now);
                    }

                    @Override
                    public void exit(
                            Object received,
                            Object extraUpdate,
                            Object connection,
                            Object toSendList,
                            Object packetUpdated,
                            long now) {
                        AnimalSyncFairScan.exit(
                                received, extraUpdate, connection, toSendList, packetUpdated, now);
                    }
                };
    }

    /** {@code zombie.core.utils.UpdateLimit} on a simulated clock. */
    private static final class SimLimit {
        private long delay;
        private long last;

        SimLimit(long delay, long now) {
            this.delay = delay;
            this.last = now;
        }

        boolean check(long ms) {
            if (ms - last > delay) {
                last = ms - last > 3 * delay ? ms : last + delay;
                return true;
            }
            return false;
        }

        void reset(long delay, long now) {
            this.delay = delay;
            this.last = now;
        }
    }

    /**
     * One client of 42.22.2 {@code AnimalSynchronizationManager}, with Storm's request queue: the
     * requests come first in the 150 slots, then the walk, then the overflow call. Timers, flags
     * and the cached packet's sets persist across frames like the vanilla fields.
     */
    private static final class Sim {
        final Hooks hooks;
        final boolean dropsOverflow;
        final long frameMs;
        final Set<Short> onScreen;
        final Set<Short> moving;
        final Object connection = new Object();
        final HashMap<Object, HashSet<Short>> extraUpdate = new HashMap<>();
        final HashMap<Short, SimLimit> timers = new HashMap<>();
        final HashMap<Short, Long> sentSquare = new HashMap<>();
        final HashSet<Short> requests = new HashSet<>();
        final HashSet<Short> asks = new HashSet<>();
        final HashSet<Short> known = new HashSet<>();
        final HashSet<Short> requested = new HashSet<>();
        final HashSet<Short> updated = new HashSet<>();
        final HashSet<Short> pending = new HashSet<>();
        final Map<Short, Integer> firstUpdate = new HashMap<>();
        final Map<Short, Integer> firstKnown = new HashMap<>();
        Predicate<Short> relevant = id -> true;
        HashSet<Short> sentThisFrame = new HashSet<>();
        Object lastWalk;
        int lastOverflow;
        long now;
        int frame;

        Sim(
                Hooks hooks,
                boolean dropsOverflow,
                long frameMs,
                Set<Short> onScreen,
                Set<Short> moving) {
            this.hooks = hooks;
            this.dropsOverflow = dropsOverflow;
            this.frameMs = frameMs;
            this.onScreen = onScreen;
            this.moving = moving;
        }

        void stale(Collection<Short> ids) {
            for (Short id : ids) {
                timers.put(id, new SimLimit(1000, -100_000));
            }
        }

        void advance(long ms) {
            now += ms;
        }

        Set<Short> frame(HashSet<Short> received) {
            frame++;
            now += frameMs;
            requests.addAll(asks);
            asks.clear();
            sentThisFrame = new HashSet<>();
            lastOverflow = 0;
            send(received, received, 0);
            return sentThisFrame;
        }

        @SuppressWarnings("unchecked")
        private void send(HashSet<Short> received, Collection<Short> toSendList, int depth) {
            Object walk =
                    hooks == null
                            ? toSendList
                            : hooks.enter(
                                    received,
                                    extraUpdate,
                                    connection,
                                    toSendList,
                                    pending,
                                    updated,
                                    now);
            if (depth == 0) {
                lastWalk = walk;
            }
            body(received, (Collection<Short>) walk, depth);
            if (hooks != null) {
                hooks.exit(received, extraUpdate, connection, walk, updated, now);
            }
        }

        private void body(HashSet<Short> received, Collection<Short> walk, int depth) {
            int count = 0;
            requested.clear();
            if (depth == 0) {
                for (Short id : requests) {
                    if (count >= CAP) {
                        break;
                    }
                    requested.add(id);
                    count++;
                }
            }
            updated.clear();
            pending.clear();
            HashSet<Short> flags = extraUpdate.computeIfAbsent(connection, k -> new HashSet<>());
            for (Short id : walk) {
                if (!relevant.test(id)) {
                    continue;
                }
                boolean screen = onScreen.contains(id);
                long rate = screen ? 800 : 1000;
                SimLimit timer = timers.computeIfAbsent(id, k -> new SimLimit(rate, now));
                if (screen && changedSquare(id)) {
                    flags.add(id);
                }
                if (flags.contains(id) || timer.check(now)) {
                    if (count >= CAP) {
                        pending.add(id);
                        continue;
                    }
                    timer.reset(rate, now);
                    sentSquare.put(id, square(id));
                    updated.add(id);
                    count++;
                }
                flags.remove(id);
            }
            if (!updated.isEmpty() || !requested.isEmpty()) {
                for (Short id : requested) {
                    known.add(id);
                    firstKnown.putIfAbsent(id, frame);
                }
                requests.removeAll(requested);
                for (Short id : updated) {
                    firstUpdate.putIfAbsent(id, frame);
                    sentThisFrame.add(id);
                    if (!known.contains(id)) {
                        asks.add(id);
                    }
                }
            }
            if (!pending.isEmpty()) {
                lastOverflow = pending.size();
                send(received, dropsOverflow ? pending : new HashSet<>(pending), depth + 1);
            }
        }

        private long square(Short id) {
            return moving.contains(id) ? now / 1000 : 0;
        }

        private boolean changedSquare(Short id) {
            Long sent = sentSquare.get(id);
            return sent != null && sent != square(id);
        }
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }

    private static Object first(Object walk) {
        return ((Collection<?>) walk).iterator().next();
    }

    private static List<Short> list(Collection<Short> ids) {
        return new ArrayList<>(ids);
    }

    private static HashSet<Short> ids(int... values) {
        HashSet<Short> set = new HashSet<>();
        for (int v : values) {
            set.add((short) v);
        }
        return set;
    }

    private static HashSet<Short> range(int from, int to) {
        HashSet<Short> set = new HashSet<>();
        for (int v = from; v < to; v++) {
            set.add((short) v);
        }
        return set;
    }

    private byte[] readClassBytes(String resourcePath) throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(is, resourcePath + " must be on the test classpath");
            return is.readAllBytes();
        }
    }

    private static final class Scan {
        int calls;
        int listStores;
    }

    /** Counts helper calls, and stores into the {@code toSendList} slot right after a cast. */
    private static Scan scan(byte[] classBytes, String method) {
        Scan scan = new Scan();
        new ClassReader(classBytes)
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access,
                                    String name,
                                    String descriptor,
                                    String signature,
                                    String[] exceptions) {
                                if (method != null && !method.equals(name)) {
                                    return null;
                                }
                                return new MethodVisitor(Opcodes.ASM9) {
                                    private boolean castToHashSet;

                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String owner,
                                            String mName,
                                            String mDesc,
                                            boolean isInterface) {
                                        castToHashSet = false;
                                        if (HELPER.equals(owner)) {
                                            scan.calls++;
                                        }
                                    }

                                    @Override
                                    public void visitTypeInsn(int opcode, String type) {
                                        castToHashSet =
                                                opcode == Opcodes.CHECKCAST
                                                        && "java/util/HashSet".equals(type);
                                    }

                                    @Override
                                    public void visitVarInsn(int opcode, int var) {
                                        if (castToHashSet && opcode == Opcodes.ASTORE && var == 3) {
                                            scan.listStores++;
                                        }
                                        castToHashSet = false;
                                    }
                                };
                            }
                        },
                        0);
        return scan;
    }
}
