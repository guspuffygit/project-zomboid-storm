package io.pzstorm.storm.advice.apop;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import sun.misc.Unsafe;
import zombie.characters.IsoGameCharacter;
import zombie.characters.SurvivorDesc;
import zombie.characters.animals.AnimalAllele;
import zombie.characters.animals.AnimalDefinitions;
import zombie.characters.animals.AnimalGene;
import zombie.characters.animals.AnimalGenomeDefinitions;
import zombie.characters.animals.IsoAnimal;

/** Genomes, breeds and sexes for apop relink tests, using vanilla's own inheritance. */
final class ApopGenomes {

    static final String KIT = "rabkitten";
    static final String[] GENES = {
        "maxSize", "meatRatio", "maxWeight", "lifeExpectancy", "resistance", "strength",
        "milkAmount", "eggSize", "fertility", "aggressiveness", "stress", "feather"
    };

    private static HashMap<String, AnimalGenomeDefinitions> savedDefs;
    private static ArrayList<String> savedDisorders;

    private ApopGenomes() {}

    /** Gives {@code initGenesFromParents} the definitions it reads, without ratios. */
    static void install() {
        savedDefs = AnimalGenomeDefinitions.fullGenomeDef;
        savedDisorders = AnimalGenomeDefinitions.geneticDisorder;
        HashMap<String, AnimalGenomeDefinitions> defs = new HashMap<>();
        for (String name : GENES) {
            defs.put(name, new AnimalGenomeDefinitions());
        }
        AnimalGenomeDefinitions.fullGenomeDef = defs;
        AnimalGenomeDefinitions.geneticDisorder = new ArrayList<>(List.of("dwarfism"));
    }

    static void restore() {
        AnimalGenomeDefinitions.fullGenomeDef = savedDefs;
        AnimalGenomeDefinitions.geneticDisorder = savedDisorders;
    }

    static HashMap<String, AnimalGene> founder(Random random) {
        HashMap<String, AnimalGene> genome = new HashMap<>();
        for (String name : GENES) {
            genome.put(
                    name,
                    gene(name, 0.2f + random.nextFloat() * 0.4f, 0.2f + random.nextFloat() * 0.4f));
        }
        return genome;
    }

    static AnimalGene gene(String name, float first, float second) {
        AnimalGene gene = new AnimalGene();
        gene.name = name;
        gene.allele1 = allele(name, first);
        gene.allele2 = allele(name, second);
        return gene;
    }

    static HashMap<String, AnimalGene> child(
            HashMap<String, AnimalGene> mother, HashMap<String, AnimalGene> sire) {
        return AnimalGene.initGenesFromParents(mother, sire);
    }

    /** A doe whose babies are {@link #KIT}s. */
    static void breeder(IsoAnimal animal) throws Exception {
        AnimalDefinitions adef = allocate(AnimalDefinitions.class);
        adef.babyType = KIT;
        animal.adef = adef;
    }

    static void male(IsoAnimal animal) throws Exception {
        SurvivorDesc desc = allocate(SurvivorDesc.class);
        Field gender = SurvivorDesc.class.getDeclaredField("characterGender");
        gender.setAccessible(true);
        gender.set(desc, enumConstant(gender.getType(), "MALE"));
        Field descriptor = IsoGameCharacter.class.getDeclaredField("descriptor");
        descriptor.setAccessible(true);
        descriptor.set(animal, desc);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumConstant(Class<?> type, String name) {
        return Enum.valueOf((Class) type, name);
    }

    private static AnimalAllele allele(String name, float value) {
        AnimalAllele allele = new AnimalAllele();
        allele.name = name;
        allele.currentValue = value;
        return allele;
    }

    @SuppressWarnings("unchecked")
    static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (T) ((Unsafe) field.get(null)).allocateInstance(type);
    }
}
