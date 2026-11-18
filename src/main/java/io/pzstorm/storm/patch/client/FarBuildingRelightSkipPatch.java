package io.pzstorm.storm.patch.client;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.client.FarBuildingRelightGate;
import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Skips the full-area relight when another player's building change is nowhere near
 * the loaded area.
 *
 * <p>The server sends every region change to every client with no distance gate. Each one makes
 * {@code WorldRegionToMetaGrid.clientProcessBuildings} rebuild the player-built rooms of the
 * changed cells and call {@code LightingJNI.buildingsChanged()}, which two frames later relights
 * and redraws every loaded chunk.
 *
 * <p>The rebuild already works out which loaded chunks it touched. {@code updateSquares} fills
 * {@code updateChunks} with every loaded chunk that held a removed or re-created building. Room and
 * building ids are numbered per cell and only the rebuilt cells renumber, so when {@code
 * updateChunks} is empty no loaded square changed room and native lighting holds no stale id. The
 * patch replaces the {@code buildingsChanged()} call with a flag and exit advice makes the call
 * only when {@code updateChunks} is not empty.
 *
 * <p>Fails soft. If the method, field or call is gone the patch logs and leaves the class vanilla.
 */
public class FarBuildingRelightSkipPatch extends StormClassTransformer {

    private static final String TARGET =
            "zombie.iso.areas.isoregion.metagrid.WorldRegionToMetaGrid";
    private static final String ADVICE =
            "io.pzstorm.storm.advice.client.farbuildingrelight.ClientProcessBuildingsExitAdvice";

    public FarBuildingRelightSkipPatch() {
        super(TARGET);
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        try {
            TypeDescription target = typePool.describe(TARGET).resolve();
            boolean hasField =
                    !target.getDeclaredFields()
                            .filter(ElementMatchers.named("updateChunks"))
                            .isEmpty();
            boolean hasMethod =
                    !target.getDeclaredMethods()
                            .filter(ElementMatchers.named("clientProcessBuildings"))
                            .isEmpty();
            boolean hasCall =
                    !typePool.describe("zombie.iso.LightingJNI")
                            .resolve()
                            .getDeclaredMethods()
                            .filter(
                                    ElementMatchers.named("buildingsChanged")
                                            .and(ElementMatchers.takesArguments(0)))
                            .isEmpty();
            if (!hasField || !hasMethod || !hasCall) {
                LOGGER.error(
                        "FarBuildingRelightSkipPatch is off: WorldRegionToMetaGrid or LightingJNI"
                                + " changed shape. Far building changes relight as vanilla."
                                + " Re-verify against the current game source.");
                return builder;
            }
            return builder.visit(
                            MemberSubstitution.relaxed()
                                    .method(
                                            ElementMatchers.named("buildingsChanged")
                                                    .and(
                                                            ElementMatchers.isDeclaredBy(
                                                                    ElementMatchers.named(
                                                                            "zombie.iso.LightingJNI"))))
                                    .replaceWith(
                                            FarBuildingRelightGate.class.getDeclaredMethod("defer"))
                                    .on(ElementMatchers.named("clientProcessBuildings")))
                    .visit(
                            Advice.to(typePool.describe(ADVICE).resolve(), locator)
                                    .on(ElementMatchers.named("clientProcessBuildings")));
        } catch (Throwable t) {
            LOGGER.error(
                    "FarBuildingRelightSkipPatch is off; far building changes relight as vanilla",
                    t);
            return builder;
        }
    }
}
