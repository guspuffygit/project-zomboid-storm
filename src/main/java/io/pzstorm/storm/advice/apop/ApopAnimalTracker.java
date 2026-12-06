package io.pzstorm.storm.advice.apop;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.advice.apop.ApopCustody.Spot;
import io.pzstorm.storm.advice.apop.ApopLoadDedupe.Action;
import io.pzstorm.storm.advice.apop.ApopMotherRelink.Candidate;
import io.pzstorm.storm.advice.apop.ApopMotherRelink.Outcome;
import io.pzstorm.storm.advice.isoanimalwideid.IsoAnimalWideIdAdvice;
import io.pzstorm.storm.hotreload.MainThreadQueue;
import io.pzstorm.storm.metrics.AnimalSpawnMetrics;
import io.pzstorm.storm.patch.fixes.AnimalFixOptions;
import io.pzstorm.storm.patch.fixes.AnimalOidContinuity;
import io.pzstorm.storm.util.StormServerTaskQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import zombie.characters.animals.AnimalCell;
import zombie.characters.animals.AnimalChunk;
import zombie.characters.animals.AnimalGene;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.VirtualAnimal;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;

/**
 * Applies {@link ApopCustody} to {@code AnimalCell} saves and dedupes animals as cell files load.
 *
 * <p>Save: {@link #hold} adds each departed member that still exists to the cell's {@code
 * saveRealAnimalHack} at its last saved position, and {@link #committed} records the file once it
 * is durably written. Load: {@link #loaded} checks every animal in the file, pen and migration
 * group alike, against the animals already loaded this session and the live animal map. A copy of
 * the same animal keeps the one with more hours survived; a different animal with the same animalId
 * gets a fresh id. Herd members have their own animalIds and genomes, so a herd is never merged.
 *
 * <p>A re-id leaves babies that still carry the old id, in any loaded cell or live, and vanilla's
 * in-file link ties every such baby in the file to the re-id'd animal. {@link ApopMotherRelink}
 * moves each baby to the holder its genome names, or back onto the old id when the genome names
 * none and the link is untrusted. {@link ApopReidLedger} keeps the re-ids for cells that load later
 * in the session.
 *
 * <p>All of it runs only while {@code Storm.AnimalCellCustody} is on.
 */
public final class ApopAnimalTracker {

    private record Indexed(WeakReference<IsoAnimal> ref, short savedOid) {}

    /** What one cell save is about to write, for {@link #committed}. */
    record Plan(long cell, Map<IsoAnimal, Spot> written, List<IsoAnimal> dropped) {}

    /** Where a virtual copy sits; {@code cell} is null for the cell being loaded. */
    private record Located(Object cell, AnimalChunk chunk, VirtualAnimal group) {}

    /**
     * One re-id in this load: {@code incoming} took {@code newId}, {@code existing} kept the old.
     */
    private record Reid(
            int oldId, IsoAnimal incoming, int newId, IsoAnimal existing, Located located) {}

    private static final Object LIVE = new Object();

    private static final ApopCustody<IsoAnimal> CUSTODY = new ApopCustody<>();
    private static final Map<Long, Object> CELLS = new ConcurrentHashMap<>();
    private static final Map<Integer, Indexed> INDEX = new HashMap<>();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private static final Field GROUP_ANIMALS;
    private static final Field CELL_CHUNKS;
    private static final Field CELL_DATA_CHANGED;
    private static final Method RELEASE_CHUNK_IF_EMPTY;

    static {
        Field groupAnimals = null;
        Field cellChunks = null;
        Field cellDataChanged = null;
        Method releaseChunk = null;
        try {
            groupAnimals = VirtualAnimal.class.getDeclaredField("animals");
            groupAnimals.setAccessible(true);
            cellChunks = AnimalCell.class.getDeclaredField("chunks");
            cellChunks.setAccessible(true);
            cellDataChanged = AnimalCell.class.getDeclaredField("dataChanged");
            cellDataChanged.setAccessible(true);
            releaseChunk =
                    AnimalCell.class.getDeclaredMethod("releaseChunkIfEmpty", AnimalChunk.class);
            releaseChunk.setAccessible(true);
        } catch (Throwable t) {
            groupAnimals = null;
            LOGGER.error(
                    "Apop animal tracking disabled: a VirtualAnimal or AnimalCell member is"
                            + " missing, so cell saves can lose a moving animal again",
                    t);
        }
        GROUP_ANIMALS = groupAnimals;
        CELL_CHUNKS = cellChunks;
        CELL_DATA_CHANGED = cellDataChanged;
        RELEASE_CHUNK_IF_EMPTY = releaseChunk;
    }

    private ApopAnimalTracker() {}

    /**
     * Adds the cell's departed members that still exist to {@code hack}.
     *
     * @return the plan to pass to {@link #committed} once the file is durably written, or null
     */
    static Plan hold(Object cell, int x, int y, Object[] chunks, List<VirtualAnimal> hack) {
        if (GROUP_ANIMALS == null) {
            return null;
        }
        try {
            long key = ApopCellFiles.key(x, y);
            CELLS.put(key, cell);
            Map<IsoAnimal, Spot> written = new IdentityHashMap<>();
            for (VirtualAnimal group : hack) {
                collect(key, group, written);
            }
            forEachGroup(chunks, group -> collect(key, group, written));

            List<IsoAnimal> departed = CUSTODY.departed(key, written.keySet());
            List<IsoAnimal> dropped = new ArrayList<>();
            Set<IsoAnimal> elsewhere = null;
            int kept = 0;
            for (IsoAnimal animal : departed) {
                boolean dead = animal.isDead();
                boolean registered = !dead && isRegistered(animal);
                boolean inWorld = registered && animal.getCurrentSquare() != null;
                boolean virtualElsewhere = false;
                if (!dead && !registered) {
                    if (elsewhere == null) {
                        elsewhere = virtualAnimals(key);
                    }
                    virtualElsewhere = elsewhere.contains(animal);
                }
                Spot spot = CUSTODY.home(animal);
                if (spot != null
                        && ApopCustody.fate(dead, registered, inWorld, virtualElsewhere)
                                == ApopCustody.Fate.KEEP) {
                    hack.add(heldGroup(animal, spot));
                    kept++;
                } else {
                    dropped.add(animal);
                }
            }
            if (kept > 0) {
                LOGGER.debug(
                        "Animal cell {},{} keeps {} departed animal(s) in its file until the cell"
                                + " that now holds them saves",
                        x,
                        y,
                        kept);
            }
            return new Plan(key, written, dropped);
        } catch (Throwable t) {
            warnOnce("hold", "Apop custody failed for a cell save; it saves what vanilla has", t);
            return null;
        }
    }

    /** Runs after the plan's cell file was durably written to its live path. */
    static void committed(Plan plan) {
        if (plan == null) {
            return;
        }
        try {
            for (long stale : CUSTODY.committed(plan.cell(), plan.written(), plan.dropped())) {
                markDirty(CELLS.get(stale));
            }
        } catch (Throwable t) {
            warnOnce("commit", "Apop custody failed to record a cell save", t);
        }
    }

    /** Runs on every exit from {@code AnimalCell.load(String)}, so every loaded cell is known. */
    public static void seen(Object cell, int x, int y) {
        if (!AnimalFixOptions.cellCustody()) {
            return;
        }
        CELLS.put(ApopCellFiles.key(x, y), cell);
    }

    /**
     * Runs after {@code AnimalCell.load(String)} read the cell's file.
     *
     * @return true when this cell's animals changed, so its file must be saved again
     */
    public static boolean loaded(Object cell, int x, int y, Object[] chunks) {
        if (GROUP_ANIMALS == null || chunks == null || !AnimalFixOptions.cellCustody()) {
            return false;
        }
        try {
            long key = ApopCellFiles.key(x, y);
            CELLS.put(key, cell);
            Load load = new Load(cell, x, y, chunks);
            for (Object chunkRef : chunks) {
                if (chunkRef instanceof AnimalChunk chunk) {
                    for (VirtualAnimal group : new ArrayList<>(chunk.getVirtualAnimals())) {
                        for (IsoAnimal animal : new ArrayList<>(animals(group))) {
                            if (load.dropIncoming(animal)) {
                                removeFromGroup(chunk, group, animal);
                                load.emptied.add(chunk);
                                load.dirty = true;
                            } else {
                                load.found.put(animal, spot(key, group));
                            }
                        }
                    }
                }
            }
            if (!load.reids.isEmpty() || ApopReidLedger.isActive()) {
                try {
                    load.relink();
                } catch (Throwable t) {
                    warnOnce("relink", "Apop mother relink failed after a cell load", t);
                }
            }
            for (AnimalChunk chunk : load.emptied) {
                releaseIfEmpty(cell, chunk);
            }
            CUSTODY.loaded(key, load.found);
            return load.dirty;
        } catch (Throwable t) {
            warnOnce("load", "Apop animal dedupe failed for a cell load", t);
            return false;
        }
    }

    /** One cell load's dedupe state. */
    private static final class Load {
        final Object cell;
        final int x;
        final int y;
        final Object[] chunks;
        final Map<IsoAnimal, Spot> found = new IdentityHashMap<>();
        final Set<AnimalChunk> emptied = Collections.newSetFromMap(new IdentityHashMap<>());
        final List<Reid> reids = new ArrayList<>();
        Map<Integer, IsoAnimal> live;
        boolean dirty;

        Load(Object cell, int x, int y, Object[] chunks) {
            this.cell = cell;
            this.x = x;
            this.y = y;
            this.chunks = chunks;
        }

        /** Resolves an animalId clash; returns true when the incoming animal must be dropped. */
        boolean dropIncoming(IsoAnimal incoming) {
            int id = incoming.getAnimalID();
            short incomingOid = AnimalOidContinuity.savedId(incoming);
            short existingSaved = AnimalOidContinuity.NO_SAVED_ID;
            IsoAnimal existing = null;
            Located located = null;
            Indexed indexed;
            synchronized (INDEX) {
                indexed = INDEX.get(id);
            }
            if (indexed != null) {
                IsoAnimal candidate = indexed.ref().get();
                if (candidate != null
                        && candidate != incoming
                        && candidate.getAnimalID() == id
                        && !candidate.isDead()) {
                    located = locate(candidate, chunks);
                    if (located != null || isRegistered(candidate)) {
                        existing = candidate;
                        existingSaved = indexed.savedOid();
                    }
                }
            }
            if (existing == null) {
                existing = liveById(id, incoming);
            }
            if (existing == null) {
                index(id, incoming, incomingOid);
                return false;
            }

            boolean registered = isRegistered(existing);
            short existingCurrent =
                    registered ? existing.getOnlineID() : AnimalOidContinuity.NO_SAVED_ID;
            boolean same =
                    ApopLoadDedupe.sameAnimal(
                            incoming.getAnimalType(),
                            existing.getAnimalType(),
                            ApopLoadDedupe.oidMatches(incomingOid, existingSaved, existingCurrent),
                            ApopLoadDedupe.genomeMatches(genome(incoming), genome(existing)));
            boolean liveRemovable =
                    registered
                            && existing.getCurrentSquare() != null
                            && MainThreadQueue.isMainThread();
            Action action =
                    ApopLoadDedupe.decide(
                            same,
                            incoming.getHoursSurvived(),
                            existing.getHoursSurvived(),
                            located != null || liveRemovable);
            switch (action) {
                case REID -> {
                    int fresh = IsoAnimalWideIdAdvice.allocate();
                    incoming.setAnimalID(fresh);
                    index(fresh, incoming, incomingOid);
                    reids.add(new Reid(id, incoming, fresh, existing, located));
                    ApopReidLedger.record(id, incoming, fresh, existing);
                    dirty = true;
                    AnimalSpawnMetrics.recordLoadDedupe("reid");
                    LOGGER.info(
                            "Animal cell {},{}: {} animalId {} clashes with a different {} ({});"
                                    + " gave the loaded one animalId {}",
                            x,
                            y,
                            incoming.getAnimalType(),
                            id,
                            existing.getAnimalType(),
                            where(existing, located),
                            fresh);
                    return false;
                }
                case DROP_EXISTING -> {
                    String place = where(existing, located);
                    if (located != null) {
                        removeVirtual(located, existing);
                    } else {
                        existing.remove();
                    }
                    CUSTODY.forget(existing);
                    index(id, incoming, incomingOid);
                    AnimalSpawnMetrics.recordLoadDedupe("dropped_stale");
                    LOGGER.info(
                            "Animal cell {},{}: dropped a stale copy of {} animalId {} ({}, {} h);"
                                    + " kept the loaded copy ({} h)",
                            x,
                            y,
                            existing.getAnimalType(),
                            id,
                            place,
                            existing.getHoursSurvived(),
                            incoming.getHoursSurvived());
                    return false;
                }
                default -> {
                    AnimalSpawnMetrics.recordLoadDedupe("dropped_stale");
                    LOGGER.info(
                            "Animal cell {},{}: dropped the loaded stale copy of {} animalId {}"
                                    + " ({} h); kept the copy {} ({} h)",
                            x,
                            y,
                            incoming.getAnimalType(),
                            id,
                            incoming.getHoursSurvived(),
                            where(existing, located),
                            existing.getHoursSurvived());
                    return true;
                }
            }
        }

        /** Relinks the babies of this load's re-ids, then checks this file against the ledger. */
        void relink() {
            long start = System.nanoTime();
            int[] counts = new int[5];
            Set<IsoAnimal> done = Collections.newSetFromMap(new IdentityHashMap<>());
            if (!reids.isEmpty()) {
                Relink pass = new Relink(counts, done);
                for (IsoAnimal animal : new ArrayList<>(found.keySet())) {
                    pass.consider(animal, null);
                }
                for (Object other : CELLS.values()) {
                    if (other != cell) {
                        forEachGroup(
                                chunksOf(other),
                                group -> {
                                    for (IsoAnimal animal : animals(group)) {
                                        pass.consider(animal, other);
                                    }
                                });
                    }
                }
                for (IsoAnimal animal : AnimalInstanceManager.getInstance().getAnimals()) {
                    pass.consider(animal, LIVE);
                }
            }
            if (ApopReidLedger.isActive()) {
                ledgerPass(counts, done);
            }
            if (!reids.isEmpty()) {
                LOGGER.info(
                        "Animal cell {},{}: relinked {} baby(ies) of {} re-id'd animal(s); {} kept,"
                                + " {} ambiguous, {} deferred, {} from earlier re-ids, {} ms",
                        x,
                        y,
                        counts[0],
                        reids.size(),
                        counts[1],
                        counts[2],
                        counts[3],
                        counts[4],
                        (System.nanoTime() - start) / 1_000_000L);
            }
        }

        /** Babies in this file whose saved mother id was re-id'd earlier this session. */
        private void ledgerPass(int[] counts, Set<IsoAnimal> done) {
            for (IsoAnimal baby : new ArrayList<>(found.keySet())) {
                int oldId = baby.attachBackToMother;
                if (oldId <= 0 || baby.isDead() || done.contains(baby)) {
                    continue;
                }
                List<ApopReidLedger.Entry> entries = ApopReidLedger.get(oldId);
                if (entries.isEmpty()) {
                    continue;
                }
                IsoAnimal mother = baby.mother;
                if (mother != null
                        && !(mother.getAnimalID() == oldId && found.containsKey(mother))) {
                    continue;
                }
                done.add(baby);
                Candidate winner =
                        ApopMotherRelink.decide(
                                ApopMotherRelink.babyAlleles(baby),
                                baby.getAnimalType(),
                                ApopMotherRelink.candidates(entries));
                if (winner == null) {
                    tally(counts, 2, "reid_relink_ambiguous");
                } else if (ApopMotherRelink.link(baby, winner) == Outcome.RELINKED) {
                    dirty = true;
                    tally(counts, 4, "reid_relink_late");
                } else {
                    tally(counts, 1, "reid_relink_kept");
                }
            }
        }

        /** One batched walk over every loaded and live animal for this load's re-ids. */
        private final class Relink {
            final int[] counts;
            final Set<IsoAnimal> done;
            final Map<Integer, List<Candidate>> byOldId = new HashMap<>();
            final Map<IsoAnimal, Integer> holders = new IdentityHashMap<>();
            final Set<IsoAnimal> untrustedLinks =
                    Collections.newSetFromMap(new IdentityHashMap<>());

            Relink(int[] counts, Set<IsoAnimal> done) {
                this.counts = counts;
                this.done = done;
                Map<Integer, Map<Integer, Candidate>> merged = new HashMap<>();
                for (Reid reid : reids) {
                    Map<Integer, Candidate> byId =
                            merged.computeIfAbsent(reid.oldId(), id -> new LinkedHashMap<>());
                    for (Candidate known :
                            ApopMotherRelink.candidates(ApopReidLedger.get(reid.oldId()))) {
                        byId.putIfAbsent(known.id(), known);
                    }
                    byId.putIfAbsent(reid.newId(), Candidate.of(reid.incoming(), reid.newId()));
                    byId.putIfAbsent(reid.oldId(), Candidate.of(reid.existing(), reid.oldId()));
                    holders.put(reid.incoming(), reid.oldId());
                    holders.put(reid.existing(), reid.oldId());
                    if (reid.located() != null && reid.located().cell() == null) {
                        untrustedLinks.add(reid.incoming());
                    }
                }
                for (Map.Entry<Integer, Map<Integer, Candidate>> entry : merged.entrySet()) {
                    byOldId.put(entry.getKey(), new ArrayList<>(entry.getValue().values()));
                }
            }

            /** {@code where} is null for this file, {@link #LIVE}, or the other cell. */
            void consider(IsoAnimal baby, Object where) {
                if (baby == null || baby.isDead()) {
                    return;
                }
                if (where == LIVE
                        && baby.getSquare() == null
                        && baby.getVehicle() == null
                        && baby.itemId == 0) {
                    return;
                }
                Integer oldId = oldIdOf(baby);
                if (oldId == null || !done.add(baby)) {
                    return;
                }
                Candidate winner =
                        ApopMotherRelink.decide(
                                ApopMotherRelink.babyAlleles(baby),
                                baby.getAnimalType(),
                                byOldId.get(oldId));
                if (winner == null) {
                    tally(counts, 2, "reid_relink_ambiguous");
                    IsoAnimal mother = baby.mother;
                    if (where == null && mother != null && untrustedLinks.contains(mother)) {
                        ApopMotherRelink.unlink(baby, mother, oldId);
                        dirty = true;
                    }
                    return;
                }
                if (where == LIVE && Thread.currentThread() != GameServer.mainThread) {
                    defer(baby, winner);
                    tally(counts, 3, "reid_relink_deferred");
                    return;
                }
                if (ApopMotherRelink.link(baby, winner) == Outcome.RELINKED) {
                    if (where == null) {
                        dirty = true;
                    } else if (where != LIVE) {
                        markDirty(where);
                    }
                    tally(counts, 0, "reid_relinked");
                } else {
                    tally(counts, 1, "reid_relink_kept");
                }
            }

            private Integer oldIdOf(IsoAnimal baby) {
                if (byOldId.containsKey(baby.attachBackToMother)) {
                    return baby.attachBackToMother;
                }
                if (byOldId.containsKey(baby.motherId)) {
                    return baby.motherId;
                }
                return baby.mother == null ? null : holders.get(baby.mother);
            }
        }

        private void removeVirtual(Located located, IsoAnimal animal) {
            removeFromGroup(located.chunk(), located.group(), animal);
            if (located.cell() == null) {
                found.remove(animal);
                emptied.add(located.chunk());
                dirty = true;
            } else {
                releaseIfEmpty(located.cell(), located.chunk());
                markDirty(located.cell());
            }
        }

        private IsoAnimal liveById(int id, IsoAnimal incoming) {
            if (live == null) {
                live = new HashMap<>();
                for (IsoAnimal animal : AnimalInstanceManager.getInstance().getAnimals()) {
                    if (animal != null && !animal.isDead()) {
                        live.putIfAbsent(animal.getAnimalID(), animal);
                    }
                }
            }
            IsoAnimal animal = live.get(id);
            return animal == incoming ? null : animal;
        }

        private String where(IsoAnimal existing, Located located) {
            if (located == null) {
                return "live";
            }
            if (located.cell() == null) {
                return "in the same file";
            }
            Spot spot = CUSTODY.home(existing);
            return spot == null
                    ? "virtual in another cell"
                    : "virtual in cell " + (int) (spot.cell() >> 32) + "," + (int) spot.cell();
        }
    }

    /** Finds the virtual group holding {@code animal}: this load first, then its home, then all. */
    private static Located locate(IsoAnimal animal, Object[] loadingChunks) {
        Located here = find(null, loadingChunks, animal);
        if (here != null) {
            return here;
        }
        Spot spot = CUSTODY.home(animal);
        Object home = spot == null ? null : CELLS.get(spot.cell());
        if (home != null) {
            Located found = find(home, chunksOf(home), animal);
            if (found != null) {
                return found;
            }
        }
        for (Object cell : CELLS.values()) {
            if (cell != home) {
                Object[] chunks = chunksOf(cell);
                if (chunks != loadingChunks) {
                    Located found = find(cell, chunks, animal);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private static Located find(Object cell, Object[] chunks, IsoAnimal animal) {
        if (chunks == null) {
            return null;
        }
        for (Object chunkRef : chunks) {
            if (chunkRef instanceof AnimalChunk chunk) {
                for (VirtualAnimal group : chunk.getVirtualAnimals()) {
                    for (IsoAnimal member : animals(group)) {
                        if (member == animal) {
                            return new Located(cell, chunk, group);
                        }
                    }
                }
            }
        }
        return null;
    }

    private static Set<IsoAnimal> virtualAnimals(long excludeKey) {
        Set<IsoAnimal> out = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Map.Entry<Long, Object> entry : CELLS.entrySet()) {
            if (entry.getKey() != excludeKey) {
                forEachGroup(chunksOf(entry.getValue()), group -> out.addAll(animals(group)));
            }
        }
        return out;
    }

    private static void forEachGroup(Object[] chunks, Consumer<VirtualAnimal> action) {
        if (chunks == null) {
            return;
        }
        for (Object chunkRef : chunks) {
            if (chunkRef instanceof AnimalChunk chunk) {
                for (VirtualAnimal group : chunk.getVirtualAnimals()) {
                    action.accept(group);
                }
            }
        }
    }

    private static void collect(long key, VirtualAnimal group, Map<IsoAnimal, Spot> into) {
        Spot spot = spot(key, group);
        for (IsoAnimal animal : animals(group)) {
            into.put(animal, spot);
        }
    }

    private static Spot spot(long key, VirtualAnimal group) {
        return new Spot(key, group.getX(), group.getY(), group.getZ());
    }

    private static VirtualAnimal heldGroup(IsoAnimal animal, Spot spot) {
        VirtualAnimal group = new VirtualAnimal();
        group.setX(spot.x());
        group.setY(spot.y());
        group.setZ(spot.z());
        group.id = animal.virtualId;
        group.migrationGroup = animal.migrationGroup;
        animals(group).add(animal);
        return group;
    }

    private static void removeFromGroup(AnimalChunk chunk, VirtualAnimal group, IsoAnimal animal) {
        List<IsoAnimal> members = animals(group);
        members.remove(animal);
        if (members.isEmpty()) {
            chunk.getVirtualAnimals().remove(group);
        }
    }

    private static void releaseIfEmpty(Object cell, AnimalChunk chunk) {
        try {
            RELEASE_CHUNK_IF_EMPTY.invoke(cell, chunk);
        } catch (Throwable t) {
            warnOnce("release", "Failed to release an emptied animal chunk", t);
        }
    }

    private static void markDirty(Object cell) {
        if (cell == null) {
            return;
        }
        try {
            CELL_DATA_CHANGED.setBoolean(cell, true);
        } catch (Throwable t) {
            warnOnce("dirty", "Failed to mark an animal cell for saving", t);
        }
    }

    private static void tally(int[] counts, int slot, String label) {
        counts[slot]++;
        AnimalSpawnMetrics.recordLoadDedupe(label);
    }

    /** Applies a live baby's relink on the main thread, unless its links changed meanwhile. */
    private static void defer(IsoAnimal baby, Candidate winner) {
        IsoAnimal mother = baby.mother;
        int attach = baby.attachBackToMother;
        int motherId = baby.motherId;
        StormServerTaskQueue.submit(
                () -> {
                    try {
                        if (baby.mother == mother
                                && baby.attachBackToMother == attach
                                && baby.motherId == motherId
                                && ApopMotherRelink.link(baby, winner) == Outcome.RELINKED) {
                            AnimalSpawnMetrics.recordLoadDedupe("reid_relinked");
                        }
                    } catch (Throwable t) {
                        warnOnce("relink-live", "Apop mother relink failed for a live baby", t);
                    }
                    return null;
                });
    }

    private static Object[] chunksOf(Object cell) {
        try {
            return (Object[]) CELL_CHUNKS.get(cell);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<IsoAnimal> animals(VirtualAnimal group) {
        try {
            return (List<IsoAnimal>) GROUP_ANIMALS.get(group);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isRegistered(IsoAnimal animal) {
        return AnimalInstanceManager.getInstance().get(animal.getOnlineID()) == animal;
    }

    private static Map<String, Integer> genome(IsoAnimal animal) {
        Map<String, AnimalGene> genes = animal.getFullGenome();
        if (genes == null || genes.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> out = new HashMap<>();
        for (Map.Entry<String, AnimalGene> entry : genes.entrySet()) {
            if (entry.getValue() != null) {
                out.put(entry.getKey(), entry.getValue().id);
            }
        }
        return out;
    }

    private static void index(int id, IsoAnimal animal, short savedOid) {
        synchronized (INDEX) {
            INDEX.put(id, new Indexed(new WeakReference<>(animal), savedOid));
        }
    }

    private static void warnOnce(String key, String message, Throwable t) {
        if (WARNED.add(key)) {
            LOGGER.error(message, t);
        }
    }

    /** Forgets every cell and animal. */
    static void reset() {
        ApopReidLedger.reset();
        ApopMotherRelink.reset();
        CUSTODY.clear();
        CELLS.clear();
        synchronized (INDEX) {
            INDEX.clear();
        }
    }

    static boolean isMember(int x, int y, IsoAnimal animal) {
        return CUSTODY.isMember(ApopCellFiles.key(x, y), animal);
    }
}
