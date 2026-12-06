package io.pzstorm.storm.patch.fixes;

import java.util.Map;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.animals.datas.AnimalData;
import zombie.core.math.PZMath;
import zombie.iso.objects.IsoHutch;
import zombie.network.GameClient;
import zombie.network.packets.character.AnimalPacket;

/**
 * Keeps a client's {@code nestBox} index and coop position in step with the hen's real slot.
 *
 * <p>Vanilla blanks the coop position named by the hen's own client {@code hutchPosition} without
 * checking who sits there, in three places in {@code NetworkPlayerAI.parse(AnimalPacket)}. The
 * location-1 branch puts null at that position before it places her. A location other than 1 calls
 * {@code IsoHutch.removeAnimal}, which removes the position and its dead body. The nest branch
 * never clears the position, so a hen that entered a nest box keeps a stale one, and a later update
 * blanks whichever hen took it. The same branch empties the nest slot her {@code nestBox} names but
 * never resets {@code nestBox}, so every later update empties that slot again, even after another
 * hen has taken it. The client then stops showing the other hen until her own next update.
 *
 * <p>{@link #releaseStaleSlots} runs first and resolves the coop vanilla is about to touch. For
 * each slot, a hen that leaves her own slot empties it and drops her index. A hen whose slot holds
 * another animal only drops her index, so vanilla never touches the slot. On a location-1 packet
 * for a different coop, the old coop also drops her from the position she still holds there.
 *
 * <p>{@code NestBox.load} builds a fresh hen from the chunk bytes even on a client, where {@code
 * IsoHutch.load} already skips the coop's inside animals. That copy never joins the client's animal
 * manager, so it stays in the slot after the real hen arrives elsewhere and the client shows her
 * twice. {@link #dropLoadedNestHen} puts the slot back to what it held before the load. The
 * server's update for the hen places her in the slot, because every location-1 packet and response
 * carries her nest box index.
 */
public final class HutchNestBoxClientSync {

    /** What to do with the animal's nest slot or coop position before vanilla parses the packet. */
    public enum Action {
        /** The slot is hers and she stays in it; vanilla handles it. */
        KEEP,
        /** The slot is hers and she leaves it: empty it and drop her index. */
        LEAVE,
        /** The slot is not hers: drop her index and leave the slot alone. */
        FORGET
    }

    private static volatile int positionForgot;
    private static volatile int positionLeft;

    private HutchNestBoxClientSync() {}

    public static Action decide(boolean ownsSlot, boolean leaving) {
        if (!ownsSlot) {
            return Action.FORGET;
        }
        return leaving ? Action.LEAVE : Action.KEEP;
    }

    /** Position-half counters, for eval. */
    public static Map<String, Integer> stats() {
        return Map.of("positionForgot", positionForgot, "positionLeft", positionLeft);
    }

    /** Enter advice of {@code NetworkPlayerAI.parse(AnimalPacket)}. Client main thread. */
    public static void releaseStaleSlots(Object playerRef, Object packetRef) {
        if (!(playerRef instanceof IsoAnimal animal)
                || !(packetRef instanceof AnimalPacket packet)
                || !GameClient.client) {
            return;
        }
        releaseSlots(animal, packet);
    }

    static void releaseSlots(IsoAnimal animal, AnimalPacket packet) {
        IsoHutch target;
        AnimalData data;
        boolean nest;
        boolean position;
        try {
            nest = packet.location == 1 && animal.nestBox != -1;
            data = animal.getData();
            position =
                    data != null
                            && data.getHutchPosition() != -1
                            && !packet.isDead()
                            && !animal.isDead();
            if (!nest && !position) {
                return;
            }
            target =
                    packet.location == 1
                            ? IsoHutch.getHutch(
                                    PZMath.fastfloor(packet.prediction.x),
                                    PZMath.fastfloor(packet.prediction.y),
                                    PZMath.fastfloor(packet.prediction.z))
                            : animal.hutch;
            if (target == null) {
                return;
            }
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "slot-client-sync", "HutchNestBoxClientSync: resolving a hen's coop failed", t);
            return;
        }
        if (nest) {
            try {
                releaseNest(animal, packet, target);
            } catch (Throwable t) {
                AnimalOidContinuity.logThrottled(
                        "nest-client-sync",
                        "HutchNestBoxClientSync: checking a hen's nest box failed",
                        t);
            }
        }
        if (position) {
            try {
                releasePosition(animal, data, packet, target);
            } catch (Throwable t) {
                AnimalOidContinuity.logThrottled(
                        "slot-client-sync",
                        "HutchNestBoxClientSync: checking a hen's coop position failed",
                        t);
            }
        }
    }

    static void releaseNest(IsoAnimal animal, AnimalPacket packet, IsoHutch target) {
        IsoHutch.NestBox box = target.getNestBox(animal.nestBox);
        switch (decide(box != null && box.animal == animal, packet.hutchPosition != -1)) {
            case LEAVE:
                box.animal = null;
                animal.nestBox = -1;
                break;
            case FORGET:
                animal.nestBox = -1;
                break;
            case KEEP:
            default:
                break;
        }
    }

    static void releasePosition(
            IsoAnimal animal, AnimalData data, AnimalPacket packet, IsoHutch target) {
        int pos = data.getHutchPosition();
        boolean entering = packet.location == 1;
        boolean leaving = entering && packet.hutchPosition == -1;
        IsoHutch previous = animal.hutch;
        if (entering
                && previous != null
                && previous != target
                && previous.animalInside.get(pos) == animal) {
            previous.animalInside.remove(pos);
        }
        switch (decide(target.animalInside.get(pos) == animal, leaving)) {
            case LEAVE:
                target.animalInside.remove(pos);
                data.setHutchPosition(-1);
                positionLeft++;
                break;
            case FORGET:
                data.setHutchPosition(-1);
                positionForgot++;
                break;
            case KEEP:
            default:
                break;
        }
    }

    /** Exit advice of {@code IsoHutch.NestBox.load}. {@code prior} is the slot before the load. */
    public static void dropLoadedNestHen(Object boxRef, Object prior) {
        if (!(boxRef instanceof IsoHutch.NestBox box)
                || box.animal == null
                || box.animal == prior
                || !GameClient.client) {
            return;
        }
        try {
            restoreSlot(box, prior);
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "nest-client-load",
                    "HutchNestBoxClientSync: dropping a loaded nest hen failed",
                    t);
        }
    }

    static void restoreSlot(IsoHutch.NestBox box, Object prior) {
        box.animal = prior instanceof IsoAnimal hen ? hen : null;
    }
}
