package io.pzstorm.storm.advice.ondeath;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.animal.AnimalFatalDrop;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.IsoAnimal;

/**
 * Records, per animal, the call that first took its health from above zero to zero or below. Every
 * vanilla animal health drain goes through {@code IsoAnimal.setHealth(float)} or, for fire, {@code
 * IsoGameCharacter.applyDamage(float)}. The death event fires later from the state machine, after
 * the caller is gone, so {@code AnimalDeathCauses} reads the stored drop instead.
 *
 * <p>The stack is walked only on the fatal transition. Only the first drop is kept; a revival
 * (health back above zero) forgets it. The map is weak-keyed, so entries vanish with the animal.
 *
 * <p>Methods take {@code Object} and cast inside, so the inlined advice encodes no game-class
 * checkcasts and never loads a target early.
 */
public final class AnimalFatalDrops {

    public static final int MAX_FRAMES = 12;

    private static final String SELF = AnimalFatalDrops.class.getName();

    /** Frames that relay the drop rather than decide it; skipped before the site frame. */
    private static final Set<String> SEAMS =
            Set.of(
                    "zombie.characters.animals.IsoAnimal.setHealth",
                    "zombie.characters.IsoGameCharacter.applyDamage",
                    "zombie.CombatManager.applyDamage",
                    "zombie.iso.objects.IsoHutch.killAnimal");

    private static final Map<IsoAnimal, Entry> DROPS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final AtomicBoolean FAILURE_LOGGED = new AtomicBoolean();

    private AnimalFatalDrops() {}

    private static final class Entry {
        final AnimalFatalDrop drop;
        volatile IsoGameCharacter killer;

        Entry(AnimalFatalDrop drop) {
            this.drop = drop;
        }
    }

    /** Health at entry of a draining call; {@code NaN} for anything but an animal. */
    public static float healthBefore(Object animalObj) {
        return animalObj instanceof IsoAnimal animal ? animal.getHealth() : Float.NaN;
    }

    /** Records a fatal transition, or forgets the record when the animal comes back to life. */
    public static void afterChange(Object animalObj, float before) {
        if (before != before || !(animalObj instanceof IsoAnimal animal)) {
            return;
        }
        float after = animal.getHealth();
        if (before > 0.0F && after <= 0.0F) {
            record(animal, before, after);
        } else if (before <= 0.0F && after > 0.0F) {
            DROPS.remove(animal);
        }
    }

    /**
     * {@code IsoHutch.killAnimal} entry. A live animal here dies from the caller's decision (the
     * predator roll or a Lua kill), so the caller becomes the site before {@code setHealth(0)}
     * runs.
     */
    public static void beforeHutchKill(Object animalObj) {
        if (animalObj instanceof IsoAnimal animal && animal.getHealth() > 0.0F) {
            record(animal, animal.getHealth(), 0.0F);
        }
    }

    /** Names the killer of the recorded drop unless one is named already. */
    public static void nameKiller(Object animalObj, Object killerObj) {
        if (animalObj instanceof IsoAnimal animal && killerObj instanceof IsoGameCharacter killer) {
            Entry entry = DROPS.get(animal);
            if (entry != null && entry.killer == null) {
                entry.killer = killer;
            }
        }
    }

    /** The recorded fatal drop, or {@code null} when none was seen. */
    public static AnimalFatalDrop get(Object animalObj) {
        Entry entry = animalObj instanceof IsoAnimal animal ? DROPS.get(animal) : null;
        return entry == null ? null : entry.drop;
    }

    /** The killer named for the recorded drop, or {@code null}. */
    public static IsoGameCharacter namedKiller(Object animalObj) {
        Entry entry = animalObj instanceof IsoAnimal animal ? DROPS.get(animal) : null;
        return entry == null ? null : entry.killer;
    }

    private static void record(IsoAnimal animal, float before, float after) {
        if (DROPS.containsKey(animal)) {
            return;
        }
        try {
            List<StackWalker.StackFrame> frames =
                    StackWalker.getInstance()
                            .walk(
                                    s ->
                                            s.dropWhile(AnimalFatalDrops::isSeamFrame)
                                                    .limit(MAX_FRAMES)
                                                    .collect(Collectors.toList()));
            String siteClass = frames.isEmpty() ? "" : frames.get(0).getClassName();
            String path =
                    frames.isEmpty()
                            ? "none"
                            : frames.stream()
                                    .map(AnimalFatalDrops::describe)
                                    .collect(Collectors.joining(" <- "));
            AnimalFatalDrop drop =
                    new AnimalFatalDrop(
                            before,
                            after,
                            animal.getHunger(),
                            animal.getThirst(),
                            animal.isGeriatric(),
                            siteClass,
                            path);
            DROPS.putIfAbsent(animal, new Entry(drop));
        } catch (Throwable t) {
            if (FAILURE_LOGGED.compareAndSet(false, true)) {
                LOGGER.error("Recording an animal's fatal health drop failed", t);
            }
        }
    }

    private static boolean isSeamFrame(StackWalker.StackFrame frame) {
        String cls = frame.getClassName();
        return cls.equals(SELF) || SEAMS.contains(cls + "." + frame.getMethodName());
    }

    private static String describe(StackWalker.StackFrame frame) {
        String cls = frame.getClassName();
        String simple = cls.substring(cls.lastIndexOf('.') + 1);
        int line = frame.getLineNumber();
        return line > 0
                ? simple + "." + frame.getMethodName() + ":" + line
                : simple + "." + frame.getMethodName();
    }
}
