package io.pzstorm.storm.patch.performance;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;
import static net.bytebuddy.matcher.ElementMatchers.isDeclaredBy;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Spreads a loading chunk's per-square Lua work over several frames.
 *
 * <p>{@link #chunk()} and {@link #map()} route the Lua calls of {@code IsoChunk.doLoadGridsquare}
 * and the queue reads of {@code IsoChunkMap.updateInternal} to {@link
 * io.pzstorm.storm.advice.chunkslice.ChunkLoadSlicer}.
 *
 * <p>Why a client bytecode patch: the drain is Java on the client's game thread. Lua can only slow
 * it down, and no server change reaches it.
 *
 * <p>Fails soft. The chunk half does nothing until the map half opens a drain, and the map half
 * does nothing without a pending chunk. A changed class shape leaves that class vanilla.
 *
 * <p>Re-validate on each game update: {@code doLoadGridsquare} still calls {@code
 * MapObjects.loadGridSquare} directly before the {@code LoadGridsquare} event for each square with
 * objects; the steps after the square loop read objects only through state that {@code
 * PolygonalMap2.squareChanged} and the chunk texture refresh; {@code loadGridSquareIfNeeded} is
 * still called only there and still only guards {@code LoadGridsquarePerformanceWorkaround}; {@code
 * updateInternal} still treats a null poll as an empty queue.
 */
public class ChunkLoadSlicePatch extends StormClassTransformer {

    static final String CHUNK = "zombie.iso.IsoChunk";
    static final String MAP = "zombie.iso.IsoChunkMap";
    static final String PKG = "io.pzstorm.storm.advice.chunkslice.";
    static final String HELPER = PKG + "ChunkLoadSlicer";
    static final String HELPER_INTERNAL = "io/pzstorm/storm/advice/chunkslice/ChunkLoadSlicer";
    static final String QUEUE_INTERNAL = "zombie/util/CappedConcurrentQueue";
    static final String LOAD = "doLoadGridsquare";
    static final String DRAIN = "updateInternal";

    private final boolean map;

    private ChunkLoadSlicePatch(String target, boolean map) {
        super(target);
        this.map = map;
    }

    public static ChunkLoadSlicePatch chunk() {
        return new ChunkLoadSlicePatch(CHUNK, false);
    }

    public static ChunkLoadSlicePatch map() {
        return new ChunkLoadSlicePatch(MAP, true);
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        byte[] woven = super.transform(rawClass);
        try {
            requireShape(woven);
        } catch (IllegalStateException e) {
            LOGGER.error("ChunkLoadSlicePatch: {}; leaving the class vanilla", e.getMessage());
            return rawClass;
        }
        return woven;
    }

    void requireShape(byte[] woven) {
        if (map) {
            require(woven, DRAIN, "queue", 2);
            require(woven, DRAIN, "beginDrain", 1);
            require(woven, "processAllLoadGridSquare", "finishPending", 1);
            WeaveCheck.require(woven, DRAIN, "()V", QUEUE_INTERNAL, "size", 1);
            WeaveCheck.require(woven, DRAIN, "()V", QUEUE_INTERNAL, "poll", 1);
        } else {
            require(woven, LOAD, "beginChunk", 1);
            require(woven, LOAD, "loadSquare", 1);
            require(woven, LOAD, "event", 2);
            require(woven, "loadGridSquareIfNeeded", "deferOverlay", 1);
            require(woven, "removeFromWorld", "beforeRemove", 1);
        }
    }

    private static void require(byte[] woven, String method, String callee, int count) {
        WeaveCheck.require(woven, method, null, HELPER_INTERNAL, callee, count);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        MethodList<MethodDescription.InDefinedShape> helpers =
                typePool.describe(HELPER).resolve().getDeclaredMethods();
        if (map) {
            return builder.visit(
                            MemberSubstitution.relaxed()
                                    .field(named("loadGridSquare").and(isDeclaredBy(named(CHUNK))))
                                    .onRead()
                                    .replaceWith(helpers.filter(named("queue")).getOnly())
                                    .on(named(DRAIN).and(takesArguments(0))))
                    .visit(advice(typePool, locator, "DrainAdvice", DRAIN, 0))
                    .visit(
                            advice(
                                    typePool,
                                    locator,
                                    "DrainAllAdvice",
                                    "processAllLoadGridSquare",
                                    0));
        }
        return builder.visit(
                        MemberSubstitution.relaxed()
                                .method(
                                        named("loadGridSquare")
                                                .and(isDeclaredBy(named("zombie.Lua.MapObjects"))))
                                .replaceWith(helpers.filter(named("loadSquare")).getOnly())
                                .on(named(LOAD).and(takesArguments(0))))
                .visit(
                        MemberSubstitution.relaxed()
                                .method(
                                        named("triggerEvent")
                                                .and(takesArguments(2))
                                                .and(
                                                        isDeclaredBy(
                                                                named(
                                                                        "zombie.Lua.LuaEventManager"))))
                                .replaceWith(helpers.filter(named("event")).getOnly())
                                .on(named(LOAD).and(takesArguments(0))))
                .visit(advice(typePool, locator, "LoadAdvice", LOAD, 0))
                .visit(advice(typePool, locator, "OverlayAdvice", "loadGridSquareIfNeeded", 1))
                .visit(advice(typePool, locator, "RemoveAdvice", "removeFromWorld", 0));
    }

    private static AsmVisitorWrapper advice(
            TypePool typePool, ClassFileLocator locator, String advice, String method, int args) {
        return Advice.to(typePool.describe(PKG + advice).resolve(), locator)
                .on(named(method).and(takesArguments(args)));
    }
}
