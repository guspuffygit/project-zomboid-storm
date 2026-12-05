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
        assertEquals(1, scan(transformed, null).calls);
        assertEquals(1, scan(transformed, "sendUpdateToClient").calls);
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
        assertEquals(1, scan(all, "sendUpdateToClient").calls);
        assertEquals(1, scan(all, "sendUpdateToClient").listStores);
    }

    @Test
    void rotationStartsAtTheCursorAndWraps() {
        LinkedHashSet<Short> out = new LinkedHashSet<>();
        AnimalSyncFairScan.rotate(ids(9, 3, -2, 7, 5), (short) 6, out);
        assertEquals(List.of((short) 7, (short) 9, (short) -2, (short) 3, (short) 5), list(out));

        AnimalSyncFairScan.rotate(ids(1, 2), (short) 10, out);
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

        AnimalSyncFairScan.enter(received, connection, ids(150, 151));
        Object rotated = AnimalSyncFairScan.enter(received, connection, received);
        assertTrue(rotated instanceof LinkedHashSet<?>);
        assertEquals((short) 150, ((LinkedHashSet<?>) rotated).iterator().next());

        assertSame(received, AnimalSyncFairScan.enter(received, connection, received));
    }

    @Test
    void contiguousBlockThatVanillaStarvesIsServedWithinTheBound() {
        HashSet<Short> received = range(0, 600);
        Set<Short> hot = range(0, 200);
        Set<Short> block = range(400, 500);
        int bound = 1 + ceilDiv(received.size(), CAP);

        Map<Short, Integer> vanillaFirst = run(received, hot, false, 100);
        for (Short id : block) {
            assertNull(vanillaFirst.get(id), "vanilla order is expected to starve " + id);
        }

        Map<Short, Integer> fairFirst = run(received, hot, true, 100);
        for (Short id : block) {
            Integer frame = fairFirst.get(id);
            assertNotNull(frame, "never served " + id);
            assertTrue(frame <= bound, id + " first served in frame " + frame);
        }
    }

    @Test
    void noDueAnimalWaitsLongerThanTheBound() {
        Random random = new Random(7);
        HashSet<Short> received = new HashSet<>();
        while (received.size() < 900) {
            received.add((short) random.nextInt());
        }
        HashSet<Short> hot = new HashSet<>();
        for (Short id : received) {
            if (random.nextInt(3) == 0) {
                hot.add(id);
            }
        }
        int bound = ceilDiv(received.size(), CAP);

        Object connection = new Object();
        Map<Short, Integer> nextDue = new HashMap<>();
        Map<Short, Integer> waiting = new HashMap<>();
        int longest = 0;
        for (int frame = 1; frame <= 200; frame++) {
            Set<Short> due = due(received, hot, nextDue, frame);
            Set<Short> served = frame(received, connection, due, true);
            for (Short id : due) {
                if (served.contains(id)) {
                    waiting.remove(id);
                    nextDue.put(id, frame + CALM_INTERVAL_FRAMES);
                } else {
                    longest = Math.max(longest, waiting.merge(id, 1, Integer::sum));
                }
            }
        }
        assertTrue(longest <= bound, "an animal waited " + longest + " frames, bound " + bound);
    }

    @Test
    void adviceIgnoresBadInput() {
        assertNull(AnimalSyncFairScan.enter(null, null, null));
        Object notAList = new Object();
        assertSame(notAList, AnimalSyncFairScan.enter(notAList, new Object(), notAList));
        HashSet<Short> received = ids(1);
        assertSame(received, AnimalSyncFairScan.enter(received, null, received));
    }

    /** Runs {@code frames} frames for one client. Returns the frame each id was first served. */
    private static Map<Short, Integer> run(
            HashSet<Short> received, Set<Short> hot, boolean fair, int frames) {
        Object connection = new Object();
        Map<Short, Integer> nextDue = new HashMap<>();
        Map<Short, Integer> first = new HashMap<>();
        for (int frame = 1; frame <= frames; frame++) {
            Set<Short> due = due(received, hot, nextDue, frame);
            for (Short id : frame(received, connection, due, fair)) {
                first.putIfAbsent(id, frame);
                nextDue.put(id, frame + CALM_INTERVAL_FRAMES);
            }
        }
        return first;
    }

    /** Hot animals need an extra update every frame. Calm ones wait out their timer once served. */
    private static Set<Short> due(
            Set<Short> received, Set<Short> hot, Map<Short, Integer> nextDue, int frame) {
        HashSet<Short> due = new HashSet<>();
        for (Short id : received) {
            if (hot.contains(id) || nextDue.getOrDefault(id, 0) <= frame) {
                due.add(id);
            }
        }
        return due;
    }

    /** Mirrors vanilla {@code sendUpdateToClient}: the capped walk, then the overflow call. */
    @SuppressWarnings("unchecked")
    private static Set<Short> frame(
            HashSet<Short> received, Object connection, Set<Short> due, boolean fair) {
        Object list = fair ? AnimalSyncFairScan.enter(received, connection, received) : received;
        HashSet<Short> served = new HashSet<>();
        HashSet<Short> pending = new HashSet<>();
        for (Short id : (Collection<Short>) list) {
            if (!due.contains(id)) {
                continue;
            }
            if (served.size() >= CAP) {
                pending.add(id);
                continue;
            }
            served.add(id);
        }
        if (fair && !pending.isEmpty()) {
            AnimalSyncFairScan.enter(received, connection, pending);
        }
        return served;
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
