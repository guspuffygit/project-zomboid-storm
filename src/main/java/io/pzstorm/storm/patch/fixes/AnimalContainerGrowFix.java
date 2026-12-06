package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import zombie.characters.CharacterStat;
import zombie.characters.IsoGameCharacter;
import zombie.characters.animals.AnimalDefinitions;
import zombie.characters.animals.AnimalGene;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.datas.AnimalBreed;
import zombie.characters.animals.datas.AnimalData;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.AnimalInventoryItem;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.popman.animal.AnimalInstanceManager;

/**
 * Container branch of {@code AnimalData.grow(String)}, called from {@code
 * AnimalDataGrowWaterGuardAdvice}.
 *
 * <p>Vanilla builds the grown animal at the parent's stale position, removes the parent's {@code
 * AnimalInventoryItem} and deletes the parent. The constructor registers the grown animal in the
 * cell at that position, so it turns up on the ground where the parent was last put down. When the
 * position is (0,0,0), as for a chick hatched in a crate, the constructor registers nothing and the
 * grown animal is gone at the next save.
 *
 * <p>This builds the grown animal at (0,0,0) so the constructor never puts it in the world, applies
 * vanilla's field copies, wraps it in a new {@code Base.Animal} item the way {@code
 * ISPickupAnimal:complete} does, and swaps it for the old item in the same container. Hands follow
 * the swap, and the server sends one {@code ReplaceInventoryItemInContainer} to the clients that
 * see the container.
 *
 * <p>Nothing changes until the new item is in the container. Any failure before the parent is
 * deleted puts the old item and hands back, discards the grown animal and leaves the parent to try
 * again at its next stage check.
 *
 * <p>An animal that is back in the world can still point at the container that once held it, for
 * example a hand-carried chick released from a coop. When no item in that container holds it and it
 * sits on a square or in the cell's object lists, this clears the stale link and skips the grow for
 * one tick, so vanilla's world branch grows it on the next stage check.
 */
public final class AnimalContainerGrowFix {

    private static final long LOG_INTERVAL_MS = 10L * 60L * 1000L;
    private static final ConcurrentHashMap<Integer, Long> LAST_LOG = new ConcurrentHashMap<>();
    private static volatile Field stageField;

    private AnimalContainerGrowFix() {}

    /**
     * Returns {@code true} when {@code grow} must skip its body: the parent sits in a container and
     * this method either grew it or kept it. Returns {@code false} for every other animal.
     */
    public static boolean handle(IsoAnimal parent, String newType) {
        if (!AnimalFixOptions.heldFixes()) {
            return false;
        }
        ItemContainer container = parent.getContainer();
        if (container == null || parent.getVehicle() != null) {
            return false;
        }

        // The server owns contained animals and sends the swap; a client copy must never grow.
        if (GameClient.client) {
            return true;
        }

        AnimalInventoryItem oldItem = findItem(container, parent);
        if (oldItem == null) {
            if (isLoose(parent)) {
                parent.container = null;
                if (shouldLog(parent.getAnimalID())) {
                    LOGGER.info(
                            "AnimalContainerGrowFix: animalId={} is in the world but still points"
                                    + " at a {} container that does not hold it; cleared the"
                                    + " link, grows next tick",
                            parent.getAnimalID(),
                            container.getType());
                }
                return true;
            }
            warn(parent, newType, "no item in its " + container.getType() + " container holds it");
            return true;
        }

        IsoAnimal grown = null;
        AnimalInventoryItem newItem = null;
        IsoGameCharacter chr = null;
        boolean primary = false;
        boolean secondary = false;
        boolean added = false;
        boolean removed = false;
        boolean committed = false;
        try {
            grown = construct(parent, newType, container);
            if (grown.getData() == null) {
                grown = null;
                warn(parent, newType, "the grown animal failed to initialise");
                return true;
            }
            copyState(parent, grown);

            newItem = InventoryItemFactory.CreateItem("Base.Animal");
            newItem.setAnimal(grown);
            grown.setWild(false);

            chr = container.getCharacter();
            primary = chr != null && chr.isPrimaryHandItem(oldItem);
            secondary = chr != null && chr.isSecondaryHandItem(oldItem);

            if (container.AddItem(newItem) != newItem) {
                throw new IllegalStateException("container refused the grown animal's item");
            }
            added = true;
            if (primary) {
                chr.setPrimaryHandItem(newItem);
            }
            if (secondary) {
                chr.setSecondaryHandItem(newItem);
            }
            container.Remove(oldItem);
            removed = true;

            parent.delete();
            IsoAnimalMapInvariant.retire(parent);
            committed = true;

            IsoCell.getInstance().addToProcessItemsRemove(oldItem);
            grown.container = container;
            if (parent.mother != null && parent.mother.getBabies() != null) {
                parent.mother.getBabies().remove(parent);
            }
            if (GameServer.server) {
                GameServer.sendReplaceItemInContainer(container, oldItem, newItem);
            }
            LOGGER.info(
                    "AnimalContainerGrowFix: animalId={} {} grew to {} in {} container,"
                            + " item {} -> {}{}",
                    grown.getAnimalID(),
                    parent.getAnimalType(),
                    newType,
                    container.getType(),
                    oldItem.getID(),
                    newItem.getID(),
                    primary || secondary ? " (held)" : "");
            return true;
        } catch (Throwable t) {
            if (committed) {
                LOGGER.error(
                        "AnimalContainerGrowFix: animalId={} grew to {} but finishing the swap failed",
                        parent.getAnimalID(),
                        newType,
                        t);
                return true;
            }
            rollback(container, chr, oldItem, newItem, grown, primary, secondary, added, removed);
            if (shouldLog(parent.getAnimalID())) {
                LOGGER.error(
                        "AnimalContainerGrowFix: grow to {} failed for animalId={} {};"
                                + " kept it in its {} container",
                        newType,
                        parent.getAnimalID(),
                        parent.getAnimalType(),
                        container.getType(),
                        t);
            }
            return true;
        }
    }

    /**
     * True when the animal is in the world rather than held. {@code AnimalInventoryItem.update}
     * nulls a held animal's square before it ticks it, and a held animal is never in the cell's
     * object or add list.
     */
    static boolean isLoose(boolean onSquare, boolean inCellLists) {
        return onSquare || inCellLists;
    }

    private static boolean isLoose(IsoAnimal animal) {
        IsoCell cell = animal.getCell();
        boolean inCellLists =
                cell != null
                        && (cell.getObjectList().contains(animal)
                                || cell.getAddList().contains(animal));
        return isLoose(animal.getSquare() != null, inCellLists);
    }

    private static AnimalInventoryItem findItem(ItemContainer container, IsoAnimal animal) {
        ArrayList<InventoryItem> items = container.getItems();
        for (int i = 0; i < items.size(); i++) {
            InventoryItem item = items.get(i);
            if (item instanceof AnimalInventoryItem animalItem
                    && animalItem.getAnimal() == animal) {
                return animalItem;
            }
        }
        return null;
    }

    /**
     * Builds the grown animal at (0,0,0), which the {@code IsoGameCharacter} constructor leaves out
     * of the cell, then moves it to the container's position for the item save.
     */
    private static IsoAnimal construct(IsoAnimal parent, String newType, ItemContainer container) {
        AnimalData data = parent.getData();
        AnimalBreed breed = AnimalDefinitions.getDef(newType).getBreedByName(data.breed.getName());
        IsoAnimal grown = new IsoAnimal(parent.getCell(), 0, 0, 0, newType, breed);
        IsoGridSquare square = container.getSquare();
        float x = square != null ? square.getX() + 0.5F : parent.getX();
        float y = square != null ? square.getY() + 0.5F : parent.getY();
        float z = square != null ? square.getZ() : parent.getZ();
        grown.setX(grown.setLastX(grown.setNextX(x)));
        grown.setY(grown.setLastY(grown.setNextY(y)));
        grown.setZ(grown.setLastZ(z));
        return grown;
    }

    /** Mirrors vanilla {@code grow}'s copies onto the replacement, in vanilla's order. */
    private static void copyState(IsoAnimal parent, IsoAnimal grown) throws Exception {
        AnimalData data = parent.getData();
        AnimalData grownData = grown.getData();
        Field stage = stageField();
        grownData.setAge(data.getAge());
        grown.setHoursSurvived(data.getAge() * 24);
        stage.setInt(grownData, stage.getInt(data) + 1);
        grownData.setAttachedPlayer(data.getAttachedPlayer());
        grownData.setAttachedTree(data.getAttachedTree());
        grown.getStats().set(CharacterStat.HUNGER, parent.getStats().get(CharacterStat.HUNGER));
        grown.getStats().set(CharacterStat.THIRST, parent.getStats().get(CharacterStat.THIRST));
        grown.playerAcceptanceList = parent.playerAcceptanceList;
        grown.stressLevel = parent.stressLevel;
        grown.fullGenome = parent.fullGenome;
        AnimalGene.checkGeneticDisorder(grown);
        grownData.initSize();
        grown.setCustomName(parent.getCustomName());
        grown.setFemale(parent.isFemale());
        grown.setAnimalID(parent.getAnimalID());

        float sizeDelta =
                (data.getSize() - data.getMinSize()) / (data.getMaxSize() - data.getMinSize());
        if (sizeDelta > 0.7) {
            sizeDelta -= 0.7F;
            grownData.setSize(grownData.getSize() * (1.0F + sizeDelta));
        }
        grown.setIsInvincible(parent.isInvincible());
    }

    private static Field stageField() throws NoSuchFieldException {
        Field f = stageField;
        if (f == null) {
            f = AnimalData.class.getDeclaredField("currentStageNbr");
            f.setAccessible(true);
            stageField = f;
        }
        return f;
    }

    private static void rollback(
            ItemContainer container,
            IsoGameCharacter chr,
            AnimalInventoryItem oldItem,
            AnimalInventoryItem newItem,
            IsoAnimal grown,
            boolean primary,
            boolean secondary,
            boolean added,
            boolean removed) {
        try {
            if (removed) {
                container.AddItem(oldItem);
            }
            if (primary) {
                chr.setPrimaryHandItem(oldItem);
            }
            if (secondary) {
                chr.setSecondaryHandItem(oldItem);
            }
            if (added) {
                container.Remove(newItem);
                IsoCell.getInstance().addToProcessItemsRemove(newItem);
            }
        } catch (Throwable t) {
            LOGGER.error("AnimalContainerGrowFix: restoring the container failed", t);
        }
        if (grown != null) {
            AnimalInstanceManager.getInstance().remove(grown);
        }
    }

    private static void warn(IsoAnimal parent, String newType, String reason) {
        if (!shouldLog(parent.getAnimalID())) {
            return;
        }
        LOGGER.warn(
                "AnimalContainerGrowFix: deferring grow to {} for animalId={} {}: {}",
                newType,
                parent.getAnimalID(),
                parent.getAnimalType(),
                reason);
    }

    private static boolean shouldLog(int animalId) {
        long now = System.currentTimeMillis();
        Long last = LAST_LOG.get(animalId);
        if (last != null && now - last < LOG_INTERVAL_MS) {
            return false;
        }
        LAST_LOG.put(animalId, now);
        return true;
    }
}
