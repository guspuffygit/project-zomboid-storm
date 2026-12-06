package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.util.function.IntPredicate;
import zombie.characters.animals.IsoAnimal;
import zombie.core.random.Rand;
import zombie.iso.objects.IsoHutch;
import zombie.network.GameServer;

/**
 * Keeps a laying hen in her nest box while the coop has no position for her, the way vanilla keeps
 * any nest-box hen inside.
 *
 * <p>{@code IsoHutch.addEgg} lays the egg and then calls {@code removeAnimalFromNestBox}, which
 * empties the nest slot and calls {@code addAnimalInside}. When every position is taken, that call
 * fails and vanilla drops the hen. Releasing her to a square instead leaves a ghost on clients,
 * because {@code IsoHutch.sync} carries no occupancy and the client's {@code NetworkPlayerAI} only
 * clears {@code animalInside} when an animal changes location, never the nest slot or {@code
 * nestBox}.
 *
 * <p>So {@link #holdInNest} runs before {@code addEgg}. While there is no position, the hen lays
 * nothing, keeps her nest slot and tries again after a fresh nest-box timer. She lays and leaves
 * once a position frees, so a wait never adds an extra egg.
 */
public final class HutchNestBoxStay {

    /** Same range vanilla draws {@code eggTimerInHutch} from in {@code addAnimalInNestBox}. */
    static final int RETRY_MIN = 350;

    static final int RETRY_MAX = 600;

    private static long lastLogMs;

    private HutchNestBoxStay() {}

    /**
     * Enter advice of {@code IsoHutch.addEgg(IsoAnimal)}. Returns true to skip the method.
     *
     * @param hutchRef the {@code IsoHutch}
     * @param animalRef the {@code IsoAnimal} about to lay
     */
    public static boolean holdInNest(Object hutchRef, Object animalRef) {
        if (!GameServer.server || !AnimalFixOptions.coopFixes()) {
            return false;
        }
        try {
            IsoHutch hutch = (IsoHutch) hutchRef;
            IsoAnimal hen = (IsoAnimal) animalRef;
            IsoHutch.NestBox box = hen.nestBox > -1 ? hutch.getNestBox(hen.nestBox) : null;
            if (box == null || box.animal != hen || hutch.animalInside.containsValue(hen)) {
                return false;
            }
            if (hasPositionFor(
                    hen.getData().getPreferredHutchPosition(),
                    hutch.getMaxAnimals(),
                    position -> isOccupied(hutch, hen, position))) {
                return false;
            }
            hen.eggTimerInHutch = Rand.Next(RETRY_MIN, RETRY_MAX);
            logThrottled(hutch, hen);
            return true;
        } catch (Throwable t) {
            LOGGER.error("HutchNestBoxStay: checking the coop for a laying hen failed", t);
            return false;
        }
    }

    /**
     * Mirrors {@code IsoHutch.addAnimalInside}. It keeps the preferred position when that is free
     * and otherwise takes any free position, so it fails only when neither exists. A preferred
     * position of -1 means vanilla draws one at random.
     */
    static boolean hasPositionFor(int preferred, int maxAnimals, IntPredicate occupied) {
        if (preferred >= 0 && !occupied.test(preferred)) {
            return true;
        }
        for (int i = 0; i < maxAnimals; i++) {
            if (!occupied.test(i)) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code IsoHutch.isHutchPositionOccupied}, except that the hen's own nest-box reservation does
     * not count, because {@code removeAnimalFromNestBox} empties her slot before adding her.
     */
    private static boolean isOccupied(IsoHutch hutch, IsoAnimal hen, int position) {
        if (hutch.animalInside.get(position) != null
                || hutch.deadBodiesInside.get(position) != null) {
            return true;
        }
        for (int i = 0; i < hutch.getMaxNestBox() + 1; i++) {
            IsoHutch.NestBox box = hutch.getNestBox(i);
            IsoAnimal other = box != null ? box.animal : null;
            if (other != null
                    && other != hen
                    && other.getData().getPreferredHutchPosition() == position) {
                return true;
            }
        }
        return false;
    }

    private static void logThrottled(IsoHutch hutch, IsoAnimal hen) {
        long now = System.currentTimeMillis();
        if (now - lastLogMs < 60_000L) {
            return;
        }
        lastLogMs = now;
        LOGGER.info(
                "Hutch at {},{},{} has no free position; {} (id {}) stays in nest box {}",
                hutch.savedX,
                hutch.savedY,
                hutch.savedZ,
                hen.getAnimalType(),
                hen.getOnlineID(),
                hen.nestBox);
    }
}
