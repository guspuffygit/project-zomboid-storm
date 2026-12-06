package io.pzstorm.storm.advice.apop;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.advice.apop.ApopMotherRelink.Candidate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import zombie.characters.animals.IsoAnimal;

/**
 * This session's load re-ids, by the old {@code animalId}. Cells and babies that load later, and
 * babies that search for their mother later, are checked against it. Nothing is saved, so a restart
 * starts empty.
 */
final class ApopReidLedger {

    static final int CAP = 20_000;

    /** One re-id: {@code incoming} took a fresh id, {@code kept} still holds {@code oldId}. */
    record Entry(int oldId, Candidate incoming, Candidate kept) {}

    private static final Map<Integer, List<Entry>> BY_OLD_ID = new ConcurrentHashMap<>();
    private static final AtomicInteger SIZE = new AtomicInteger();
    private static final AtomicBoolean FULL_LOGGED = new AtomicBoolean();
    private static volatile boolean active;

    private ApopReidLedger() {}

    static void record(int oldId, IsoAnimal incoming, int newId, IsoAnimal kept) {
        if (SIZE.incrementAndGet() > CAP) {
            SIZE.decrementAndGet();
            if (FULL_LOGGED.compareAndSet(false, true)) {
                LOGGER.warn(
                        "Apop re-id ledger is full at {} entries; later re-ids this session relink"
                                + " only the cells loaded with them",
                        CAP);
            }
            return;
        }
        Entry entry =
                new Entry(
                        oldId,
                        Candidate.of(incoming, newId),
                        kept == null ? null : Candidate.of(kept, oldId));
        BY_OLD_ID.compute(
                oldId,
                (id, list) -> {
                    List<Entry> next = list == null ? new ArrayList<>() : new ArrayList<>(list);
                    next.add(entry);
                    return Collections.unmodifiableList(next);
                });
        active = true;
    }

    static boolean isActive() {
        return active;
    }

    static List<Entry> get(int oldId) {
        if (!active) {
            return List.of();
        }
        List<Entry> entries = BY_OLD_ID.get(oldId);
        return entries == null ? List.of() : entries;
    }

    static void reset() {
        BY_OLD_ID.clear();
        SIZE.set(0);
        FULL_LOGGED.set(false);
        active = false;
    }
}
