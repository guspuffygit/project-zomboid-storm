package io.pzstorm.storm.advice.client.ballisticsboneclamp;

import net.bytebuddy.asm.Advice;

/**
 * Exit advice for {@code BallisticsTarget.initialize()} that caps the private {@code numberOfBones}
 * field at the ragdoll bone count. {@code suppress} leaves the vanilla count in place when the
 * advice fails.
 */
public class BallisticsTargetBoneCountClampAdvice {

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(
            @Advice.FieldValue(value = "numberOfBones", readOnly = false) int numberOfBones) {
        numberOfBones = BallisticsBoneClamp.clamp(numberOfBones);
    }
}
