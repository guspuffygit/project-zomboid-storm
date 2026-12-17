package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Connects a loading chunk to its neighbours without repeating finished work.
 *
 * <p>{@code IsoChunk.loadInMainThread} rebuilds the properties of border squares and tests the same
 * pairs of squares several times. {@link #chunk()} marks when that pass runs, and {@link #square()}
 * lets {@link io.pzstorm.storm.advice.neighbourpass.NeighbourPass} skip a repeat.
 *
 * <p>Why a client bytecode patch: the pass is Java on the client's game thread, and no Lua, event
 * or server change reaches it.
 *
 * <p>Fails soft. Either half alone does nothing, so a changed class shape leaves vanilla behaviour.
 *
 * <p>Re-validate on each game update: the list in {@code NeighbourPass}.
 */
public class NeighbourPassPatch extends StormClassTransformer {

    static final String CHUNK = "zombie.iso.IsoChunk";
    static final String SQUARE = "zombie.iso.IsoGridSquare";
    static final String PKG = "io.pzstorm.storm.advice.neighbourpass.";
    static final String HELPER_INTERNAL = "io/pzstorm/storm/advice/neighbourpass/NeighbourPass";
    static final String GETTER_DESC = "(Lzombie/iso/IsoGridSquare$GetSquare;)V";
    static final String PAIR_DESC =
            "(Lzombie/iso/IsoGridSquare;Lzombie/iso/IsoGridSquare$GetSquare;)V";

    static final String LINK_DESC = "(Lzombie/iso/IsoGridSquare;Lzombie/iso/IsoDirections;I)V";

    record Hook(String method, String descriptor, String advice, String helper) {}

    private final Hook[] hooks;

    private NeighbourPassPatch(String target, Hook... hooks) {
        super(target);
        this.hooks = hooks;
    }

    public static NeighbourPassPatch chunk() {
        return new NeighbourPassPatch(
                CHUNK,
                new Hook("loadInMainThread", "()V", "PassAdvice", "begin"),
                new Hook("EnsureSurroundNotNull", "(III)V", "SquareCreatedAdvice", "squareCreated"),
                new Hook("RecalcAllWithNeighbour", LINK_DESC, "LinkAdvice", "linkWritten"));
    }

    public static NeighbourPassPatch square() {
        return new NeighbourPassPatch(
                SQUARE,
                new Hook("RecalcPropertiesIfNeeded", "()V", "PropertiesAdvice", "skipProperties"),
                new Hook("ReCalculateCollide", PAIR_DESC, "CollideAdvice", "skipCollide"),
                new Hook("ReCalculatePathFind", PAIR_DESC, "PathAdvice", "skipPath"),
                new Hook("ReCalculateVisionBlocked", PAIR_DESC, "VisionAdvice", "skipVision"),
                new Hook("setBlockedGridPointers", GETTER_DESC, "PointersAdvice", "skipPointers"));
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("NeighbourPassPatch: {}; leaving the class vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    void requireShape(byte[] woven) {
        for (Hook hook : hooks) {
            WeaveCheck.require(
                    woven, hook.method, hook.descriptor, HELPER_INTERNAL, hook.helper, 1);
        }
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        for (Hook hook : hooks) {
            TypeDescription advice = typePool.describe(PKG + hook.advice).resolve();
            builder =
                    builder.visit(
                            Advice.to(advice, locator)
                                    .on(
                                            ElementMatchers.named(hook.method)
                                                    .and(
                                                            ElementMatchers.hasDescriptor(
                                                                    hook.descriptor))));
        }
        return builder;
    }
}
