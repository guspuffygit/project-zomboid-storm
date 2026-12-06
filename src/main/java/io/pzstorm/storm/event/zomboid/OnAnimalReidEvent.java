package io.pzstorm.storm.event.zomboid;

import io.pzstorm.storm.event.core.ZomboidEvent;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import zombie.characters.animals.IsoAnimal;

/**
 * Dispatched on the server, on the main thread, when Storm moves a registered animal from one
 * onlineID to another to settle an id conflict. Clients drop {@code oldId} and request the animal
 * again under {@code newId}, so a log keyed by onlineID needs this event to follow the animal.
 *
 * <p>{@link #getReason()} is one of:
 *
 * <ul>
 *   <li>{@code adopt-evict}: a held or crated animal took back its saved id, and this world animal
 *       held it.
 *   <li>{@code collision-evict}: a held animal kept its id, and this world animal held it too.
 *   <li>{@code map-collision}: this animal found another animal under its id and moved off it.
 * </ul>
 *
 * <p>{@link #getClaimant()} is the animal that keeps {@code oldId}. Storm does not fire this event
 * when it first assigns an id to an animal that never had one, or when it restores a saved id into
 * a free slot.
 */
@RequiredArgsConstructor
public class OnAnimalReidEvent implements ZomboidEvent {

    public static final String ADOPT_EVICT = "adopt-evict";
    public static final String COLLISION_EVICT = "collision-evict";
    public static final String MAP_COLLISION = "map-collision";

    @Getter private final IsoAnimal animal;
    @Getter private final short oldId;
    @Getter private final short newId;
    @Getter private final String reason;
    @Getter private final IsoAnimal claimant;

    @Override
    public String getName() {
        return "OnAnimalReid";
    }
}
