package io.pzstorm.storm.patch.fixes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.patch.performance.AnimalSyncManagerUpdatePatch;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;

/** Verifies {@link AnimalSyncRequestQueuePatch} and the request bookkeeping it weaves in. */
class AnimalSyncRequestQueueTest implements UnitTest {

    private static final String HELPER = "io/pzstorm/storm/patch/fixes/AnimalSyncRequestQueue";
    private static final long GUID = 42L;

    @Test
    void patchHooksSetRequestedAndSendUpdateToClientOnly() throws Exception {
        byte[] raw = readClassBytes("zombie/popman/animal/AnimalSynchronizationManager.class");
        byte[] transformed = new AnimalSyncRequestQueuePatch().transform(raw);
        assertNotNull(transformed);

        assertEquals(0, countCalls(raw, null, null));
        assertEquals(1, countCalls(transformed, "setRequested", "merge"));
        assertEquals(1, countCalls(transformed, "sendUpdateToClient", "takeBatch"));
        assertEquals(1, countCalls(transformed, "sendUpdateToClient", "keepLeftover"));
        assertEquals(3, countCalls(transformed, null, null));
    }

    @Test
    void patchStacksWithTheSyncTimingPatch() throws Exception {
        byte[] raw = readClassBytes("zombie/popman/animal/AnimalSynchronizationManager.class");
        byte[] timed = new AnimalSyncManagerUpdatePatch().transform(raw);
        assertNotNull(timed);
        byte[] both = new AnimalSyncRequestQueuePatch().transform(timed);
        assertNotNull(both);
        assertEquals(3, countCalls(both, null, null));
    }

    @Test
    void laterRequestKeepsTheEarlierOne() {
        HashMap<Long, HashSet<Short>> requests = new HashMap<>();
        AnimalSyncRequestQueue.mergeInto(requests, GUID, ids(1, 2));
        AnimalSyncRequestQueue.mergeInto(requests, GUID, ids(2, 3));
        assertEquals(ids(1, 2, 3), requests.get(GUID));
    }

    @Test
    void batchAnswersAtMostOnePacketAndHoldsTheRest() {
        HashSet<Short> pending = range(0, 469);
        HashMap<Short, Long> answered = new HashMap<>();

        AnimalSyncRequestQueue.Batch batch =
                AnimalSyncRequestQueue.trim(pending, answered, 1_000L, id -> true);

        assertEquals(AnimalSyncRequestQueue.MAX_PER_PACKET, batch.answered);
        assertEquals(AnimalSyncRequestQueue.MAX_PER_PACKET, pending.size());
        assertEquals(469 - AnimalSyncRequestQueue.MAX_PER_PACKET, batch.leftover.size());
        assertEquals(pending, answered.keySet());
        for (Short id : batch.leftover) {
            assertFalse(pending.contains(id));
        }
    }

    @Test
    void backlogDrainsOnePacketPerFrame() {
        HashMap<Long, HashSet<Short>> requests = new HashMap<>();
        HashMap<Short, Long> answered = new HashMap<>();
        AnimalSyncRequestQueue.mergeInto(requests, GUID, range(0, 469));

        HashSet<Short> sent = new HashSet<>();
        int frames = 0;
        long now = 10_000L;
        while (!requests.get(GUID).isEmpty()) {
            frames++;
            AnimalSyncRequestQueue.Batch batch =
                    AnimalSyncRequestQueue.trim(requests.get(GUID), answered, now, id -> true);
            sent.addAll(requests.get(GUID));
            requests.get(GUID).clear();
            AnimalSyncRequestQueue.mergeInto(requests, GUID, batch.leftover);
            now += 100L;
        }

        assertEquals(4, frames);
        assertEquals(range(0, 469), sent);
    }

    @Test
    void recentAnswerIsNotSentAgainUntilTheWindowPasses() {
        HashMap<Short, Long> answered = new HashMap<>();
        answered.put((short) 7, 1_000L);

        HashSet<Short> pending = ids(7, 8);
        AnimalSyncRequestQueue.Batch batch =
                AnimalSyncRequestQueue.trim(pending, answered, 1_500L, id -> true);
        assertEquals(1, batch.recent);
        assertEquals(ids(8), pending);

        pending = ids(7);
        long later = 1_000L + AnimalSyncRequestQueue.ANSWERED_WINDOW_MS;
        batch = AnimalSyncRequestQueue.trim(pending, answered, later, id -> true);
        assertEquals(0, batch.recent);
        assertEquals(ids(7), pending);
        assertEquals(later, answered.get((short) 7));
    }

    @Test
    void goneAnimalIsDropped() {
        HashSet<Short> pending = ids(1, 2);
        AnimalSyncRequestQueue.Batch batch =
                AnimalSyncRequestQueue.trim(pending, new HashMap<>(), 0L, id -> id == 2);
        assertEquals(1, batch.gone);
        assertEquals(ids(2), pending);
    }

    @Test
    void pruneDropsGoneClientsAndExpiredStamps() {
        HashMap<Long, HashSet<Short>> requests = new HashMap<>();
        requests.put(1L, ids(1));
        requests.put(2L, ids(2));
        HashMap<Long, HashMap<Short, Long>> answered = new HashMap<>();
        HashMap<Short, Long> live = new HashMap<>();
        live.put((short) 1, 9_000L);
        live.put((short) 2, 1_000L);
        answered.put(1L, live);
        HashMap<Short, Long> stale = new HashMap<>();
        stale.put((short) 3, 1_000L);
        answered.put(3L, stale);

        AnimalSyncRequestQueue.prune(requests, answered, Set.of(1L, 3L), 10_000L);

        assertEquals(Set.of(1L), requests.keySet());
        assertEquals(Set.of(1L), answered.keySet());
        assertEquals(Set.of((short) 1), answered.get(1L).keySet());
    }

    @Test
    void pruneWithoutAnEngineKeepsEveryClient() {
        HashMap<Long, HashSet<Short>> requests = new HashMap<>();
        requests.put(1L, ids(1));
        AnimalSyncRequestQueue.prune(requests, new HashMap<>(), null, 0L);
        assertTrue(requests.containsKey(1L));
    }

    @Test
    void adviceIgnoresBadInput() {
        assertFalse(AnimalSyncRequestQueue.merge(null, null, null));
        assertFalse(AnimalSyncRequestQueue.merge(new HashMap<>(), new Object(), new HashSet<>()));
        assertNull(AnimalSyncRequestQueue.takeBatch(null, null));
        assertNull(AnimalSyncRequestQueue.takeBatch(new HashMap<>(), new Object()));
        AnimalSyncRequestQueue.keepLeftover(new HashMap<>(), new Object(), ids(1));
        AnimalSyncRequestQueue.keepLeftover(null, null, null);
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

    private static int countCalls(byte[] classBytes, String method, String helperMethod) {
        int[] hits = new int[1];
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
                                    @Override
                                    public void visitMethodInsn(
                                            int opcode,
                                            String owner,
                                            String mName,
                                            String mDesc,
                                            boolean isInterface) {
                                        if (HELPER.equals(owner)
                                                && (helperMethod == null
                                                        || helperMethod.equals(mName))) {
                                            hits[0]++;
                                        }
                                    }
                                };
                            }
                        },
                        0);
        return hits[0];
    }
}
