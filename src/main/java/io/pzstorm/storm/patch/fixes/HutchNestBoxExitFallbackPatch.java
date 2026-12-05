package io.pzstorm.storm.patch.fixes;

/**
 * A hen leaving a nest box after laying goes back into the world when the coop has no free
 * position, instead of being dropped. {@link HutchNestBoxStayPatch} keeps her in the nest until a
 * position is free, so this only fires if that check and {@code addAnimalInside} disagree.
 * Releasing her then leaves a nest ghost on clients, which beats losing her. Server-only.
 */
public class HutchNestBoxExitFallbackPatch extends HutchAddFallbackPatch {

    public HutchNestBoxExitFallbackPatch() {
        super(HUTCH, "removeAnimalFromNestBox");
    }
}
