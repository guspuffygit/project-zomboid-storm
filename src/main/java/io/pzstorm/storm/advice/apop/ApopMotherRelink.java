package io.pzstorm.storm.advice.apop;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.metrics.AnimalSpawnMetrics;
import io.pzstorm.storm.patch.fixes.AnimalFixOptions;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import zombie.characters.animals.AnimalGene;
import zombie.characters.animals.IsoAnimal;

/**
 * Picks a baby's mother among the animals that held one clashing {@code animalId}.
 *
 * <p>A baby's first allele of every gene is a copy of one of its mother's two alleles, shifted at
 * most by one mutation step ({@code AnimalGene.initGenesFromParents}, {@code doMutation}). Founder
 * values are random floats, so an unrelated female almost never matches. A candidate wins only when
 * it matches most genes and no other candidate comes close; anything else is ambiguous.
 *
 * <p>{@link #beforeReattach} runs at the start of {@code IsoAnimal.reattachBackToMom} on the
 * server, before vanilla searches by id, so a crate drop, a trailer unload or a hatched chick still
 * carrying a re-id'd mother's old id finds the right mother.
 */
public final class ApopMotherRelink {

    static final float TOLERANCE = 1e-4f;
    static final float FLOOR = 0.05f;
    private static final float[] OFFSETS = {0f, 0.05f, -0.05f, 0.2f, 0.15f, 0.25f};

    private static final Map<IsoAnimal, Integer> DECIDED = new WeakHashMap<>();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    /** A possible mother, as she was when the ledger saw her. */
    record Candidate(
            int id,
            boolean female,
            String babyType,
            Map<String, float[]> alleles,
            WeakReference<IsoAnimal> ref) {

        static Candidate of(IsoAnimal animal, int id) {
            return new Candidate(
                    id,
                    animal.isFemale(),
                    animal.adef == null ? null : animal.adef.babyType,
                    ApopMotherRelink.alleles(animal),
                    new WeakReference<>(animal));
        }

        IsoAnimal animal() {
            return ref == null ? null : ref.get();
        }
    }

    /** What happened to one dependent. */
    enum Outcome {
        RELINKED,
        KEPT,
        AMBIGUOUS
    }

    private ApopMotherRelink() {}

    static boolean plausible(Candidate candidate, String babyAnimalType) {
        return candidate.female()
                && candidate.babyType() != null
                && candidate.babyType().equals(babyAnimalType);
    }

    /**
     * @return {matched, scored} over the genes both genomes carry, skipping floored baby alleles
     */
    static int[] maternalScore(Map<String, Float> baby, Map<String, float[]> mother) {
        int matched = 0;
        int scored = 0;
        for (Map.Entry<String, Float> gene : baby.entrySet()) {
            float[] pair = mother.get(gene.getKey());
            Float value = gene.getValue();
            if (pair == null || value == null || value <= FLOOR + TOLERANCE) {
                continue;
            }
            scored++;
            if (matches(value, pair)) {
                matched++;
            }
        }
        return new int[] {matched, scored};
    }

    private static boolean matches(float value, float[] pair) {
        for (float allele : pair) {
            for (float offset : OFFSETS) {
                if (Math.abs(value - (allele + offset)) <= TOLERANCE) {
                    return true;
                }
            }
        }
        return false;
    }

    static int threshold(int scored) {
        return Math.max(3, (int) Math.ceil(0.7 * scored));
    }

    /**
     * @return the one candidate whose genome marks her as the mother, or null when none does
     */
    static Candidate decide(Map<String, Float> baby, String babyType, List<Candidate> candidates) {
        if (baby == null || baby.isEmpty()) {
            return null;
        }
        Candidate winner = null;
        int winnerNeed = 0;
        List<int[]> others = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (!plausible(candidate, babyType)) {
                continue;
            }
            int[] score = maternalScore(baby, candidate.alleles());
            int need = threshold(score[1]);
            if (score[0] >= need) {
                if (winner != null) {
                    return null;
                }
                winner = candidate;
                winnerNeed = need;
            } else {
                others.add(score);
            }
        }
        if (winner == null) {
            return null;
        }
        for (int[] score : others) {
            if (score[0] * 2 >= winnerNeed) {
                return null;
            }
        }
        return winner;
    }

    /** Distinct candidates for {@code oldId}, by id, in ledger order. */
    static List<Candidate> candidates(List<ApopReidLedger.Entry> entries) {
        Map<Integer, Candidate> byId = new LinkedHashMap<>();
        for (ApopReidLedger.Entry entry : entries) {
            byId.putIfAbsent(entry.incoming().id(), entry.incoming());
            if (entry.kept() != null) {
                byId.putIfAbsent(entry.kept().id(), entry.kept());
            }
        }
        return new ArrayList<>(byId.values());
    }

    /**
     * Links {@code baby} to {@code winner}. A mother with the winner's id stays; any other mother
     * lets the baby go.
     */
    static Outcome link(IsoAnimal baby, Candidate winner) {
        IsoAnimal mother = baby.mother;
        IsoAnimal target =
                mother != null && mother.getAnimalID() == winner.id() && !mother.isDead()
                        ? mother
                        : winner.animal();
        if (target != null && (target.isDead() || target.getAnimalID() != winner.id())) {
            target = null;
        }
        boolean hadAttach = baby.attachBackToMother != 0;
        boolean changed = false;
        if (mother != null && mother != target) {
            mother.removeBaby(baby);
            baby.mother = null;
            changed = true;
        }
        if (target != null && baby.mother != target) {
            baby.setMother(target);
            changed = true;
        }
        if (baby.motherId != winner.id()) {
            baby.motherId = winner.id();
        }
        if ((hadAttach || baby.mother == null) && baby.attachBackToMother != winner.id()) {
            baby.attachBackToMother = winner.id();
            changed = true;
        }
        return changed ? Outcome.RELINKED : Outcome.KEPT;
    }

    /** Puts a baby that vanilla's in-file map tied to {@code linked} back on {@code oldId}. */
    static void unlink(IsoAnimal baby, IsoAnimal linked, int oldId) {
        linked.removeBaby(baby);
        baby.mother = null;
        baby.attachBackToMother = oldId;
    }

    /**
     * Entry of {@code IsoAnimal.reattachBackToMom} on the server. Rewrites the id the baby is about
     * to search for when that id was re-id'd this session and the genome names the mother.
     */
    public static void beforeReattach(IsoAnimal baby) {
        if (baby == null || !ApopReidLedger.isActive() || !AnimalFixOptions.cellCustody()) {
            return;
        }
        try {
            boolean fromMotherId = false;
            int target;
            if (baby.attachBackToMother > 0) {
                target = baby.attachBackToMother;
            } else if ((baby.mother == null || !baby.mother.isExistInTheWorld())
                    && baby.motherId > 0) {
                target = baby.motherId;
                fromMotherId = true;
            } else {
                return;
            }
            List<ApopReidLedger.Entry> entries = ApopReidLedger.get(target);
            if (entries.isEmpty()) {
                return;
            }
            synchronized (DECIDED) {
                Integer seen = DECIDED.get(baby);
                if (seen != null && seen == target) {
                    return;
                }
                DECIDED.put(baby, target);
            }
            Candidate winner = decide(babyAlleles(baby), baby.getAnimalType(), candidates(entries));
            if (winner == null) {
                AnimalSpawnMetrics.recordLoadDedupe("reid_relink_ambiguous");
                return;
            }
            boolean changed = false;
            IsoAnimal mother = baby.mother;
            if (mother != null && mother.getAnimalID() != winner.id()) {
                mother.removeBaby(baby);
                baby.mother = null;
                changed = true;
            }
            if (winner.id() != target) {
                baby.attachBackToMother = winner.id();
                if (fromMotherId) {
                    baby.motherId = winner.id();
                }
                changed = true;
            }
            if (changed) {
                AnimalSpawnMetrics.recordLoadDedupe("reid_relink_late");
            }
        } catch (Throwable t) {
            warnOnce("live", "Apop mother relink failed for a baby searching for its mother", t);
        }
    }

    static Map<String, Float> babyAlleles(IsoAnimal animal) {
        Map<String, AnimalGene> genes = animal.getFullGenome();
        if (genes == null || genes.isEmpty()) {
            return Map.of();
        }
        Map<String, Float> out = new HashMap<>();
        for (Map.Entry<String, AnimalGene> entry : genes.entrySet()) {
            AnimalGene gene = entry.getValue();
            if (gene != null && gene.allele1 != null) {
                out.put(entry.getKey(), gene.allele1.currentValue);
            }
        }
        return out;
    }

    static Map<String, float[]> alleles(IsoAnimal animal) {
        Map<String, AnimalGene> genes = animal.getFullGenome();
        if (genes == null || genes.isEmpty()) {
            return Map.of();
        }
        Map<String, float[]> out = new HashMap<>();
        for (Map.Entry<String, AnimalGene> entry : genes.entrySet()) {
            AnimalGene gene = entry.getValue();
            if (gene != null && gene.allele1 != null && gene.allele2 != null) {
                out.put(
                        entry.getKey(),
                        new float[] {gene.allele1.currentValue, gene.allele2.currentValue});
            }
        }
        return out;
    }

    static void warnOnce(String key, String message, Throwable t) {
        if (WARNED.add(key)) {
            LOGGER.error(message, t);
        }
    }

    static void reset() {
        synchronized (DECIDED) {
            DECIDED.clear();
        }
        WARNED.clear();
    }
}
