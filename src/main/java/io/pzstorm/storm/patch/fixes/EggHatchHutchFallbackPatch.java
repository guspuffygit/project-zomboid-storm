package io.pzstorm.storm.patch.fixes;

/**
 * A chick hatching from a nest-box egg goes into the world when the coop has no free position,
 * instead of being dropped. Server-only.
 */
public class EggHatchHutchFallbackPatch extends HutchAddFallbackPatch {

    public EggHatchHutchFallbackPatch() {
        super("zombie.inventory.types.Food", "checkEggHatch");
    }
}
