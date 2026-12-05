package io.pzstorm.storm.patch.fixes;

/**
 * A hen leaving a nest box after laying goes back into the world when the coop has no free
 * position, instead of being dropped. Server-only.
 */
public class HutchNestBoxExitFallbackPatch extends HutchAddFallbackPatch {

    public HutchNestBoxExitFallbackPatch() {
        super(HUTCH, "removeAnimalFromNestBox");
    }
}
