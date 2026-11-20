package io.pzstorm.storm.patch.client;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Stops the native crash at {@code PZBullet64.dll+0x269fd} when the player aims a
 * firearm at a zombie whose model has more bones than the ragdoll skeleton.
 *
 * <p>{@code BallisticsTarget.initialize()} sets {@code numberOfBones} to the length of the
 * animation player's {@code boneTransforms}, and {@code updateSkeleton()} passes that count to
 * {@code Bullet.updateBallisticsTargetSkeleton}. The native {@code
 * PZBallisticsTarget::updateSkeletonBoneTransforms} loops that many times over a bone table with
 * {@code SkeletonBone.count()} entries and never checks the bound. The vanilla skeleton body models
 * ({@code Male_Skeleton.x}, {@code Female_Skeleton.x}) carry 45 bones against a 35-entry table, so
 * the loop reads past the table and follows garbage indices.
 *
 * <p>The data array is safe to truncate. {@code getBoneTransforms()} writes exactly {@code
 * SkeletonBone.count()} entries, one per {@code SkeletonBone}, so every entry past that count is
 * stale data the native side has no slot for.
 *
 * <p>Why a client bytecode patch: the count is a private field written in a private method and
 * consumed by a JNI call on the same object, with no Lua event or server-observable state between
 * them. Fail-soft: {@code suppress = Throwable.class} leaves the vanilla count in place when the
 * advice fails, and a missing {@code initialize()} or {@code numberOfBones} fails the transform at
 * weave time (logged, class left vanilla). Remove once the native loop is bounded upstream.
 */
public class BallisticsTargetBoneCountClampPatch extends StormClassTransformer {

    private static final String TARGET = "zombie.core.physics.BallisticsTarget";
    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.ballisticsboneclamp."
                    + "BallisticsTargetBoneCountClampAdvice";
    private static final String METHOD = "initialize";
    private static final String FIELD = "numberOfBones";

    public BallisticsTargetBoneCountClampPatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        TypeDescription target = typePool.describe(TARGET).resolve();
        ElementMatcher.Junction<MethodDescription> initialize =
                ElementMatchers.named(METHOD).and(ElementMatchers.takesArguments(0));
        if (target.getDeclaredMethods().filter(initialize).isEmpty()) {
            throw gone("the no-arg " + METHOD + " method");
        }
        if (target.getDeclaredFields().filter(ElementMatchers.named(FIELD)).isEmpty()) {
            throw gone("the " + FIELD + " field");
        }
        return builder.visit(
                Advice.to(typePool.describe(ADVICE).resolve(), locator).on(initialize));
    }

    private static IllegalStateException gone(String description) {
        return new IllegalStateException(
                "BallisticsTargetBoneCountClampPatch: BallisticsTarget no longer declares "
                        + description
                        + " — the clamp would silently no-op and reintroduce the native"
                        + " out-of-bounds read. Re-verify the patch against the current game"
                        + " source.");
    }
}
