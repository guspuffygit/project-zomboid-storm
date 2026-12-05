package io.pzstorm.storm.patch.fixes;

import zombie.characters.animals.IsoAnimal;
import zombie.core.math.PZMath;
import zombie.iso.objects.IsoHutch;
import zombie.network.GameClient;
import zombie.network.packets.character.AnimalPacket;

/**
 * Keeps a client's {@code nestBox} index in step when a hen leaves her nest box for a coop
 * position.
 *
 * <p>The location-1 branch of {@code NetworkPlayerAI.parse(AnimalPacket)} empties the nest slot the
 * animal's {@code nestBox} names, then places her at the packet's coop position, but never resets
 * {@code nestBox}. The packet's {@code hutchNestBox = -1} is ignored on that branch. Every later
 * update for the hen then empties that slot again, even after another hen has taken it, and the
 * client stops showing the other hen until her own next update.
 *
 * <p>{@link #releaseStaleNest} runs first. A hen that moves inside leaves her own slot and drops
 * her index. A hen whose slot holds another animal only drops her index, so vanilla never touches
 * the slot.
 *
 * <p>{@code NestBox.load} builds a fresh hen from the chunk bytes even on a client, where {@code
 * IsoHutch.load} already skips the coop's inside animals. That copy never joins the client's animal
 * manager, so it stays in the slot after the real hen arrives elsewhere and the client shows her
 * twice. {@link #dropLoadedNestHen} puts the slot back to what it held before the load. The
 * server's update for the hen places her in the slot, because every location-1 packet and response
 * carries her nest box index.
 */
public final class HutchNestBoxClientSync {

    /** What to do with the animal's {@code nestBox} before vanilla parses the packet. */
    public enum Action {
        /** The slot is hers and she stays in a nest box; vanilla handles it. */
        KEEP,
        /** The slot is hers and she moves inside: empty it and drop her index. */
        LEAVE,
        /** The slot is not hers: drop her index and leave the slot alone. */
        FORGET
    }

    private HutchNestBoxClientSync() {}

    public static Action decide(boolean ownsSlot, boolean movingInside) {
        if (!ownsSlot) {
            return Action.FORGET;
        }
        return movingInside ? Action.LEAVE : Action.KEEP;
    }

    /** Enter advice of {@code NetworkPlayerAI.parse(AnimalPacket)}. Client main thread. */
    public static void releaseStaleNest(Object playerRef, Object packetRef) {
        if (!(playerRef instanceof IsoAnimal animal)
                || !(packetRef instanceof AnimalPacket packet)
                || animal.nestBox == -1
                || packet.location != 1
                || !GameClient.client) {
            return;
        }
        try {
            IsoHutch hutch =
                    IsoHutch.getHutch(
                            PZMath.fastfloor(packet.prediction.x),
                            PZMath.fastfloor(packet.prediction.y),
                            PZMath.fastfloor(packet.prediction.z));
            if (hutch == null) {
                return;
            }
            IsoHutch.NestBox box = hutch.getNestBox(animal.nestBox);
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
        } catch (Throwable t) {
            AnimalOidContinuity.logThrottled(
                    "nest-client-sync",
                    "HutchNestBoxClientSync: checking a hen's nest box failed",
                    t);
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
