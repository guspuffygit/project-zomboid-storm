package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.field.FieldDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Lets a live switch bound how far along a wall line a fence or exterior wall lowers.
 *
 * <p>{@code FBORenderCutaways.checkExteriorWalls} asks every exterior wall segment of every
 * on-screen chunk at the player's level whether a point of interest stands just in front of it.
 * Vanilla bounds only the distance in front of the wall, so a long fence lowers across the whole
 * screen, and crossing its line redraws every chunk it runs through. Exit advice on {@code
 * CutawayWall.shouldCutawayFence(IsoGridSquare, int)} sends a vanilla yes to {@link
 * io.pzstorm.storm.advice.fencecutaway.FenceCutawayLimit}, which also bounds the distance along the
 * wall. The limit defaults to zero, which is vanilla, and takes effect on the next frame.
 *
 * <p>Why a client bytecode patch: the cutaway test is package-private Java on the game thread. No
 * Lua, event or server change reaches it.
 *
 * <p>Fails soft. A changed class shape logs and leaves the class vanilla, and a throwable in the
 * helper latches it off.
 *
 * <p>Re-validate on each game update: {@code shouldCutawayFence(IsoGridSquare, int)} still the
 * per-point test {@code shouldCutawayFence()} calls; the fields {@code x1, y1, x2, y2} still ints
 * with {@code x2}/{@code y2} exclusive and {@code isHorizontal()} still {@code y1 == y2}; {@code
 * checkExteriorWalls} still the only caller and still invalidating with {@code CUTAWAYS} when the
 * answer flips.
 */
public class FenceCutawayLimitPatch extends StormClassTransformer {

    static final String TARGET = "zombie.iso.fboRenderChunk.FBORenderCutaways$CutawayWall";
    static final String TARGET_INTERNAL = "zombie/iso/fboRenderChunk/FBORenderCutaways$CutawayWall";
    static final String ADVICE = "io.pzstorm.storm.advice.fencecutaway.FenceCutawayLimitAdvice";
    static final String HELPER_INTERNAL = "io/pzstorm/storm/advice/fencecutaway/FenceCutawayLimit";
    static final String METHOD = "shouldCutawayFence";
    static final String METHOD_DESC = "(Lzombie/iso/IsoGridSquare;I)Z";

    public FenceCutawayLimitPatch() {
        super(TARGET);
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("FenceCutawayLimitPatch: {}; leaving CutawayWall vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    static void requireShape(byte[] woven) {
        WeaveCheck.require(woven, METHOD, METHOD_DESC, HELPER_INTERNAL, "within", 1);
        WeaveCheck.require(woven, null, null, HELPER_INTERNAL, "within", 1);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            TypeDescription wall = typePool.describe(TARGET).resolve();
            boolean hasMethod =
                    !wall.getDeclaredMethods()
                            .filter(
                                    ElementMatchers.named(METHOD)
                                            .and(ElementMatchers.hasDescriptor(METHOD_DESC)))
                            .isEmpty();
            boolean hasFields =
                    intField(wall, "x1")
                            && intField(wall, "y1")
                            && intField(wall, "x2")
                            && intField(wall, "y2");
            if (!hasMethod || !hasFields) {
                LOGGER.error(
                        "FenceCutawayLimitPatch is off: CutawayWall changed shape. Fences lower"
                                + " as vanilla.");
                return builder;
            }
            return builder.visit(
                    Advice.to(typePool.describe(ADVICE).resolve(), locator)
                            .on(
                                    ElementMatchers.named(METHOD)
                                            .and(ElementMatchers.hasDescriptor(METHOD_DESC))));
        } catch (Throwable t) {
            LOGGER.error("FenceCutawayLimitPatch is off; fences lower as vanilla", t);
            return builder;
        }
    }

    private static boolean intField(TypeDescription type, String name) {
        for (FieldDescription.InDefinedShape field : type.getDeclaredFields()) {
            if (field.getName().equals(name) && field.getType().represents(int.class)) {
                return !field.isStatic();
            }
        }
        return false;
    }
}
