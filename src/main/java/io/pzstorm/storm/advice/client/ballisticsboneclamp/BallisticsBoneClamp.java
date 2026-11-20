package io.pzstorm.storm.advice.client.ballisticsboneclamp;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import java.util.concurrent.atomic.AtomicLong;
import zombie.core.skinnedmodel.model.SkeletonBone;

/**
 * Caps the bone count a {@code BallisticsTarget} hands to the native skeleton update. Counts every
 * capped target and logs the first one.
 */
public class BallisticsBoneClamp {

    /** Targets whose model carried more bones than the native bone table holds. */
    public static final AtomicLong CLAMPED = new AtomicLong();

    public static int clamp(int numberOfBones) {
        int max = SkeletonBone.count();
        if (numberOfBones <= max) {
            return numberOfBones;
        }
        if (CLAMPED.incrementAndGet() == 1) {
            LOGGER.warn(
                    "BallisticsTargetBoneCountClampPatch: a ballistics target's model has {}"
                            + " bones; capped the count passed to PZBullet at {} so the native"
                            + " skeleton update stays inside its bone table",
                    numberOfBones,
                    max);
        }
        return max;
    }
}
