package io.pzstorm.storm.advice.apop;

import static io.pzstorm.storm.advice.apop.ApopGenomes.KIT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import io.pzstorm.storm.advice.apop.ApopMotherRelink.Candidate;
import io.pzstorm.storm.advice.reattachbacktomom.FilterVehicleAnimalsAdvice;
import io.pzstorm.storm.patch.fixes.AnimalFixOptions;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.AnimalGene;
import zombie.characters.animals.IsoAnimal;
import zombie.core.random.RandStandard;
import zombie.network.GameServer;

class ApopMotherRelinkTest implements UnitTest {

    private static final int SEEDS = 1_000;

    @BeforeAll
    static void seedEngineRandom() {
        RandStandard.INSTANCE.init();
    }

    private boolean savedServerFlag;

    @BeforeEach
    void setUp() {
        savedServerFlag = GameServer.server;
        AnimalFixOptions.setAll(true);
        GameServer.server = true;
        ApopGenomes.install();
        ApopAnimalTracker.reset();
    }

    @AfterEach
    void tearDown() {
        ApopAnimalTracker.reset();
        ApopGenomes.restore();
        AnimalFixOptions.setAll(false);
        GameServer.server = savedServerFlag;
    }

    @Test
    void babyMatchesItsMotherOnEveryScoredGene() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            Random random = new Random(seed);
            IsoAnimal mother = doe(7, ApopGenomes.founder(random));
            HashMap<String, AnimalGene> baby =
                    ApopGenomes.child(mother.fullGenome, ApopGenomes.founder(random));

            int[] score =
                    ApopMotherRelink.maternalScore(alleles(baby), ApopMotherRelink.alleles(mother));
            assertTrue(score[0] >= ApopMotherRelink.threshold(score[1]), "seed " + seed);
            assertEquals(
                    7,
                    ApopMotherRelink.decide(alleles(baby), KIT, List.of(Candidate.of(mother, 7)))
                            .id());
        }
    }

    @Test
    void unrelatedFemaleScoresBelowHalfTheThreshold() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            Random random = new Random(seed);
            HashMap<String, AnimalGene> baby =
                    ApopGenomes.child(ApopGenomes.founder(random), ApopGenomes.founder(random));
            IsoAnimal stranger = doe(8, ApopGenomes.founder(random));

            int[] score =
                    ApopMotherRelink.maternalScore(
                            alleles(baby), ApopMotherRelink.alleles(stranger));
            assertTrue(score[0] * 2 < ApopMotherRelink.threshold(score[1]), "seed " + seed);
        }
    }

    @Test
    void mothersFullSisterNeverWins() throws Exception {
        for (int seed = 0; seed < SEEDS; seed++) {
            Random random = new Random(seed);
            HashMap<String, AnimalGene> granddam = ApopGenomes.founder(random);
            HashMap<String, AnimalGene> grandsire = ApopGenomes.founder(random);
            IsoAnimal mother = doe(7, ApopGenomes.child(granddam, grandsire));
            IsoAnimal aunt = doe(9, ApopGenomes.child(granddam, grandsire));
            HashMap<String, AnimalGene> baby =
                    ApopGenomes.child(mother.fullGenome, ApopGenomes.founder(random));

            Candidate winner =
                    ApopMotherRelink.decide(
                            alleles(baby),
                            KIT,
                            List.of(Candidate.of(aunt, 9), Candidate.of(mother, 7)));
            assertTrue(winner == null || winner.id() == 7, "seed " + seed);
        }
    }

    @Test
    void everyMutationStepStillMatches() {
        Map<String, float[]> mother = Map.of("g", new float[] {0.4f, 0.31f});
        for (float offset : new float[] {0f, 0.05f, -0.05f, 0.2f, 0.15f, 0.25f}) {
            float value = 0.4f;
            if (offset == 0.25f) {
                value = value + 0.05f + 0.2f;
            } else if (offset == 0.15f) {
                value = value - 0.05f + 0.2f;
            } else {
                value += offset;
            }
            assertEquals(
                    1,
                    ApopMotherRelink.maternalScore(Map.of("g", value), mother)[0],
                    "offset " + offset);
        }
        assertEquals(0, ApopMotherRelink.maternalScore(Map.of("g", 0.5f), mother)[0]);
    }

    @Test
    void flooredAllelesAreNotScored() {
        Map<String, float[]> mother =
                Map.of("a", new float[] {0.05f, 0.05f}, "b", new float[] {0.3f, 0.3f});
        int[] score = ApopMotherRelink.maternalScore(Map.of("a", 0.05f, "b", 0.3f), mother);
        assertEquals(1, score[0]);
        assertEquals(1, score[1]);
    }

    @Test
    void malesAndOtherBreedsAreNotPlausible() throws Exception {
        IsoAnimal mother = doe(7, ApopGenomes.founder(new Random(1)));
        assertTrue(ApopMotherRelink.plausible(Candidate.of(mother, 7), KIT));
        assertFalse(ApopMotherRelink.plausible(Candidate.of(mother, 7), "lamb"));

        IsoAnimal buck = doe(8, mother.fullGenome);
        ApopGenomes.male(buck);
        assertFalse(ApopMotherRelink.plausible(Candidate.of(buck, 8), KIT));

        IsoAnimal noBabies = doe(9, mother.fullGenome);
        noBabies.adef = null;
        assertFalse(ApopMotherRelink.plausible(Candidate.of(noBabies, 9), KIT));

        HashMap<String, AnimalGene> baby = ApopGenomes.child(mother.fullGenome, null);
        assertNull(
                ApopMotherRelink.decide(
                        alleles(baby),
                        KIT,
                        List.of(Candidate.of(buck, 8), Candidate.of(noBabies, 9))));
    }

    @Test
    void lonePlausibleCandidateWithoutAGenomeMatchIsAmbiguous() throws Exception {
        Random random = new Random(3);
        IsoAnimal stranger = doe(8, ApopGenomes.founder(random));
        HashMap<String, AnimalGene> baby =
                ApopGenomes.child(ApopGenomes.founder(random), ApopGenomes.founder(random));
        assertNull(ApopMotherRelink.decide(alleles(baby), KIT, List.of(Candidate.of(stranger, 8))));
    }

    @Test
    void emptyGenomeIsAmbiguous() throws Exception {
        IsoAnimal mother = doe(7, ApopGenomes.founder(new Random(4)));
        List<Candidate> candidates = List.of(Candidate.of(mother, 7));
        assertNull(ApopMotherRelink.decide(Map.of(), KIT, candidates));
        assertNull(ApopMotherRelink.decide(null, KIT, candidates));
        IsoAnimal bare = kit(50, null);
        assertNull(ApopMotherRelink.decide(ApopMotherRelink.babyAlleles(bare), KIT, candidates));
    }

    @Test
    void hatchedBabySearchesForTheReidMother() throws Exception {
        Family family = family();
        IsoAnimal chick = kit(50, ApopGenomes.child(family.incoming.fullGenome, null));
        chick.attachBackToMother = 7;

        FilterVehicleAnimalsAdvice.onEnter(chick);

        assertEquals(family.newId, chick.attachBackToMother);
        assertNull(chick.mother);
    }

    @Test
    void motherIdFallbackRewritesBothIds() throws Exception {
        Family family = family();
        IsoAnimal calf = kit(50, ApopGenomes.child(family.incoming.fullGenome, null));
        calf.motherId = 7;

        ApopMotherRelink.beforeReattach(calf);

        assertEquals(family.newId, calf.attachBackToMother);
        assertEquals(family.newId, calf.motherId);
    }

    @Test
    void wrongMotherLetsTheBabyGo() throws Exception {
        Family family = family();
        IsoAnimal calf = kit(50, ApopGenomes.child(family.incoming.fullGenome, null));
        calf.setMother(family.kept);
        calf.attachBackToMother = 7;

        ApopMotherRelink.beforeReattach(calf);

        assertNull(calf.mother);
        assertFalse(family.kept.getBabies().contains(calf));
        assertEquals(family.newId, calf.attachBackToMother);
    }

    @Test
    void babyOfTheKeptHolderStays() throws Exception {
        Family family = family();
        IsoAnimal calf = kit(50, ApopGenomes.child(family.kept.fullGenome, null));
        calf.attachBackToMother = 7;

        ApopMotherRelink.beforeReattach(calf);

        assertEquals(7, calf.attachBackToMother);
    }

    @Test
    void decidedBabyIsNotDecidedAgain() throws Exception {
        Family family = family();
        IsoAnimal calf = kit(50, ApopGenomes.founder(new Random(99)));
        calf.attachBackToMother = 7;
        ApopMotherRelink.beforeReattach(calf);
        assertEquals(7, calf.attachBackToMother);

        calf.fullGenome = ApopGenomes.child(family.incoming.fullGenome, null);
        ApopMotherRelink.beforeReattach(calf);

        assertEquals(7, calf.attachBackToMother);
    }

    @Test
    void inactiveLedgerLeavesTheBabyAlone() throws Exception {
        Family family = family();
        IsoAnimal calf = kit(50, ApopGenomes.child(family.incoming.fullGenome, null));
        calf.attachBackToMother = 7;
        ApopReidLedger.reset();

        ApopMotherRelink.beforeReattach(calf);

        assertFalse(ApopReidLedger.isActive());
        assertEquals(7, calf.attachBackToMother);
    }

    @Test
    void clientAndSinglePlayerNeverRelink() throws Exception {
        Family family = family();
        IsoAnimal calf = kit(50, ApopGenomes.child(family.incoming.fullGenome, null));
        calf.attachBackToMother = 7;
        GameServer.server = false;

        FilterVehicleAnimalsAdvice.onEnter(calf);

        assertEquals(7, calf.attachBackToMother);
    }

    @Test
    void ledgerKeepsDistinctCandidatesInOrder() throws Exception {
        Family family = family();
        IsoAnimal third = doe(7, ApopGenomes.founder(new Random(5)));
        ApopReidLedger.record(7, third, 900_002, family.kept);

        List<Candidate> candidates = ApopMotherRelink.candidates(ApopReidLedger.get(7));

        assertEquals(
                List.of(family.newId, 7, 900_002), candidates.stream().map(Candidate::id).toList());
        assertSame(family.kept, candidates.get(1).animal());
    }

    private record Family(IsoAnimal kept, IsoAnimal incoming, int newId) {}

    /** Two does that held id 7; the incoming one was re-id'd. */
    private static Family family() throws Exception {
        Random random = new Random(11);
        IsoAnimal kept = doe(7, ApopGenomes.founder(random));
        IsoAnimal incoming = doe(900_001, ApopGenomes.founder(random));
        ApopReidLedger.record(7, incoming, 900_001, kept);
        return new Family(kept, incoming, 900_001);
    }

    private static Map<String, Float> alleles(HashMap<String, AnimalGene> genome) throws Exception {
        IsoAnimal holder = kit(0, genome);
        return ApopMotherRelink.babyAlleles(holder);
    }

    static IsoAnimal doe(int id, HashMap<String, AnimalGene> genome) throws Exception {
        IsoAnimal animal = animal(id, "rabdoe", genome);
        ApopGenomes.breeder(animal);
        return animal;
    }

    static IsoAnimal kit(int id, HashMap<String, AnimalGene> genome) throws Exception {
        return animal(id, KIT, genome);
    }

    private static IsoAnimal animal(int id, String type, HashMap<String, AnimalGene> genome)
            throws Exception {
        IsoAnimal animal = ApopGenomes.allocate(IsoAnimal.class);
        animal.setAnimalID(id);
        Field typeField = IsoAnimal.class.getDeclaredField("type");
        typeField.setAccessible(true);
        typeField.set(animal, type);
        Field health = IsoGameCharacter.class.getDeclaredField("health");
        health.setAccessible(true);
        health.set(animal, 1f);
        animal.fullGenome = genome;
        return animal;
    }
}
