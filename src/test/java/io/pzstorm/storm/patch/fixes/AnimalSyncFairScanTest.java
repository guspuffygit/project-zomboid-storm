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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntFunction;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/** Verifies {@link AnimalSyncFairScanPatch} and the scan rotation it weaves in. */
class AnimalSyncFairScanTest implements UnitTest {

    private static final String HELPER = "io/pzstorm/storm/patch/fixes/AnimalSyncFairScan";
    private static final int CAP = AnimalSyncFairScan.MAX_PER_PACKET;
    private static final int CALM_INTERVAL_FRAMES = 8;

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
    void nextCursorIsTheFirstLoserAfterTheOldCursor() {
        assertEquals((short) 7, AnimalSyncFairScan.nextCursor(ids(2, 7, 12), (short) 5));
        assertEquals((short) 2, AnimalSyncFairScan.nextCursor(ids(2, 3), (short) 5));
        assertEquals((short) -4, AnimalSyncFairScan.nextCursor(ids(-4, 9), null));
    }

    @Test
    void clientWithoutOverflowKeepsVanillaOrder() {
        Object connection = new Object();
        HashSet<Short> received = range(0, 400);
        assertSame(received, AnimalSyncFairScan.enter(received, connection, received));

        HashSet<Short> overflow = ids(150, 151);
        AnimalSyncFairScan.enter(received, connection, overflow);
        Object rotated = AnimalSyncFairScan.enter(received, connection, received);
        assertTrue(rotated instanceof LinkedHashSet<?>);
        assertEquals((short) 150, ((LinkedHashSet<?>) rotated).iterator().next());

        assertSame(received, AnimalSyncFairScan.enter(received, connection, received));
    }

    @Test
    void contiguousBlockThatVanillaStarvesIsServedWithinTheBound() {
        HashSet<Short> world = range(0, 600);
        Set<Short> hot = range(0, 200);
        Set<Short> block = range(400, 500);
        int bound = 1 + ceilDiv(world.size(), CAP);

        Map<Short, Integer> vanillaFirst =
                run(world, f -> world, hot, false, Vanilla.V42_22_DROPS_OVERFLOW, 100);
        for (Short id : block) {
            assertNull(vanillaFirst.get(id), "vanilla order is expected to starve " + id);
        }

        for (Vanilla version : Vanilla.values()) {
            Map<Short, Integer> fairFirst = run(world, f -> world, hot, true, version, 100);
            for (Short id : block) {
                Integer frame = fairFirst.get(id);
                assertNotNull(frame, version + " never served " + id);
                assertTrue(frame <= bound, version + ": " + id + " first served in frame " + frame);
            }
        }
    }

    @Test
    void henOfferedEvery35FramesIsServedWithinTheBoundOn42_22() {
        HashSet<Short> world = range(0, 4000);
        short hen = 4000;
        HashSet<Short> withHen = new HashSet<>(world);
        withHen.add(hen);
        IntFunction<HashSet<Short>> offered = f -> f % 35 == 1 ? withHen : world;
        int bound = 1 + ceilDiv(withHen.size(), CAP);

        Map<Short, Integer> vanillaFirst =
                run(withHen, offered, world, false, Vanilla.V42_22_DROPS_OVERFLOW, 500);
        assertNull(vanillaFirst.get(hen), "vanilla 42.22.2 is expected to drop the hen every time");

        Map<Short, Integer> fairFirst =
                run(withHen, offered, world, true, Vanilla.V42_22_DROPS_OVERFLOW, 500);
        Integer frame = fairFirst.get(hen);
        assertNotNull(frame, "hen never served");
        assertTrue(frame <= bound, "hen first served in frame " + frame + ", bound " + bound);
    }

    @Test
    void overflowCarriesOnlyWhenVanillaDropsIt() {
        HashSet<Short> world = range(0, 300);
        short hen = 500;
        HashSet<Short> withHen = new HashSet<>(world);
        withHen.add(hen);

        for (Vanilla version : Vanilla.values()) {
            Object connection = new Object();
            Set<Short> served = frame(withHen, connection, withHen, true, version);
            assertEquals(version == Vanilla.V42_23_SERVES_OVERFLOW, served.contains(hen));

            Object walk = AnimalSyncFairScan.enter(world, connection, world);
            assertTrue(walk instanceof LinkedHashSet<?>);
            assertEquals(
                    version == Vanilla.V42_22_DROPS_OVERFLOW,
                    ((Collection<?>) walk).contains(hen),
                    version.toString());
            AnimalSyncFairScan.exit(world, connection, walk);
        }
    }

    @Test
    void noDueAnimalWaitsLongerThanTheBound() {
        Random random = new Random(7);
        HashSet<Short> universe = new HashSet<>();
        while (universe.size() < 900) {
            universe.add((short) random.nextInt());
        }
        HashSet<Short> hot = new HashSet<>();
        HashSet<Short> occasional = new HashSet<>();
        for (Short id : universe) {
            int pick = random.nextInt(6);
            if (pick < 2) {
                hot.add(id);
            } else if (pick == 2) {
                occasional.add(id);
            }
        }
        HashSet<Short> ticking = new HashSet<>(universe);
        ticking.removeAll(occasional);
        IntFunction<HashSet<Short>> offered = f -> f % 35 == 1 ? universe : ticking;
        int bound = ceilDiv(universe.size(), CAP);

        for (Vanilla version : Vanilla.values()) {
            Object connection = new Object();
            Map<Short, Integer> nextDue = new HashMap<>();
            Map<Short, Integer> owed = new HashMap<>();
            int longest = 0;
            for (int frame = 1; frame <= 200; frame++) {
                Set<Short> due = due(universe, hot, nextDue, frame);
                HashSet<Short> received = offered.apply(frame);
                for (Short id : received) {
                    if (due.contains(id)) {
                        owed.putIfAbsent(id, 0);
                    }
                }
                Set<Short> served = frame(received, connection, due, true, version);
                for (Short id : served) {
                    owed.remove(id);
                    nextDue.put(id, frame + CALM_INTERVAL_FRAMES);
                }
                for (Map.Entry<Short, Integer> entry : owed.entrySet()) {
                    entry.setValue(entry.getValue() + 1);
                    longest = Math.max(longest, entry.getValue());
                }
            }
            assertTrue(
                    longest <= bound,
                    version + ": an animal waited " + longest + " frames, bound " + bound);
        }
    }

    @Test
    void adviceIgnoresBadInput() {
        assertNull(AnimalSyncFairScan.enter(null, null, null));
        Object notAList = new Object();
        assertSame(notAList, AnimalSyncFairScan.enter(notAList, new Object(), notAList));
        HashSet<Short> received = ids(1);
        assertSame(received, AnimalSyncFairScan.enter(received, null, received));
        AnimalSyncFairScan.exit(null, null, null);
        AnimalSyncFairScan.exit(received, new Object(), notAList);
    }

    /** How vanilla's overflow call treats the pending set. */
    private enum Vanilla {
        /** 42.22.2 passes the packet's pending set, which the call clears before its walk. */
        V42_22_DROPS_OVERFLOW,
        /** 42.23 passes a copy, so the call walks the overflow and sends it in another packet. */
        V42_23_SERVES_OVERFLOW
    }

    /** Runs {@code frames} frames for one client. Returns the frame each id was first served. */
    private static Map<Short, Integer> run(
            Set<Short> universe,
            IntFunction<HashSet<Short>> offered,
            Set<Short> hot,
            boolean fair,
            Vanilla version,
            int frames) {
        Object connection = new Object();
        Map<Short, Integer> nextDue = new HashMap<>();
        Map<Short, Integer> first = new HashMap<>();
        for (int frame = 1; frame <= frames; frame++) {
            Set<Short> due = due(universe, hot, nextDue, frame);
            for (Short id : frame(offered.apply(frame), connection, due, fair, version)) {
                first.putIfAbsent(id, frame);
                nextDue.put(id, frame + CALM_INTERVAL_FRAMES);
            }
        }
        return first;
    }

    /**
     * Hot animals need an extra update every frame. The rest are due once their timer runs out, and
     * vanilla resets the timer only for an animal it sends.
     */
    private static Set<Short> due(
            Set<Short> universe, Set<Short> hot, Map<Short, Integer> nextDue, int frame) {
        HashSet<Short> due = new HashSet<>();
        for (Short id : universe) {
            if (hot.contains(id) || nextDue.getOrDefault(id, 0) <= frame) {
                due.add(id);
            }
        }
        return due;
    }

    /** One frame of vanilla {@code update()} for one client. Returns the ids it sent. */
    @SuppressWarnings("unchecked")
    private static Set<Short> frame(
            HashSet<Short> received,
            Object connection,
            Set<Short> due,
            boolean fair,
            Vanilla version) {
        HashSet<Short> served = new HashSet<>();
        HashSet<Short> packetPending = new HashSet<>();
        Object walk = fair ? AnimalSyncFairScan.enter(received, connection, received) : received;
        send(
                received,
                connection,
                (Collection<Short>) walk,
                packetPending,
                due,
                fair,
                version,
                served);
        if (fair) {
            AnimalSyncFairScan.exit(received, connection, walk);
        }
        return served;
    }

    /** Mirrors the body of vanilla {@code sendUpdateToClient}, the overflow call included. */
    @SuppressWarnings("unchecked")
    private static void send(
            HashSet<Short> received,
            Object connection,
            Collection<Short> walk,
            HashSet<Short> packetPending,
            Set<Short> due,
            boolean fair,
            Vanilla version,
            Set<Short> served) {
        packetPending.clear();
        int count = 0;
        for (Short id : walk) {
            if (!due.contains(id)) {
                continue;
            }
            if (count >= CAP) {
                packetPending.add(id);
                continue;
            }
            served.add(id);
            count++;
        }
        if (packetPending.isEmpty()) {
            return;
        }
        Collection<Short> overflow =
                version == Vanilla.V42_22_DROPS_OVERFLOW
                        ? packetPending
                        : new HashSet<>(packetPending);
        Object next = fair ? AnimalSyncFairScan.enter(received, connection, overflow) : overflow;
        send(
                received,
                connection,
                (Collection<Short>) next,
                packetPending,
                due,
                fair,
                version,
                served);
        if (fair) {
            AnimalSyncFairScan.exit(received, connection, next);
        }
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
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
