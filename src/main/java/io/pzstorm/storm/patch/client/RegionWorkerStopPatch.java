package io.pzstorm.storm.patch.client;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Client-only. Stops the minutes-long freeze when a player leaves a large server seconds after
 * joining it.
 *
 * <p>Quitting to the menu runs {@code GameClient.doDisconnect}, which clears {@code
 * GameClient.client} before {@code IngameState.exit}. The {@code IsoRegionWorker} thread reads that
 * flag live. If it is still working through the region data sent on join, its second cycle takes
 * the single-player branch and writes one {@code datachunk_x_y.bin} file per region chunk into the
 * client's save folder. {@code IsoRegionWorker.stop()} meanwhile spins on the main thread until the
 * worker ends. The worker can also raise its swap request after {@code stop()} cleared it, and then
 * neither thread ever moves again.
 *
 * <p>Four hooks, all driven by a flag latched in {@code IsoRegionWorker.create()} (see {@code
 * io.pzstorm.storm.advice.client.regionworkerstop.RegionWorkerShutdown}):
 *
 * <ul>
 *   <li>{@link #worker()} latches the flag, and on {@code stop()} waits for the worker while
 *       clearing the swap request on every pass.
 *   <li>{@link #applyJob()} makes {@code JobApplyChanges.isSaveToDisk()} false in a client world.
 *   <li>{@link #chunkJob()} and {@link #dataRoot()} skip region work once the stop has begun.
 * </ul>
 *
 * <p>Why a client bytecode patch: the flag flip, the worker loop and the spin are all private
 * vanilla Java on the client, with no Lua event between them. Fail-soft: single-player worlds keep
 * vanilla behaviour, and a failed wait falls through to vanilla's own loop. Re-validate on a game
 * update: the {@code thread}, {@code finished} and {@code isRequestingBufferSwap} fields and the
 * four hooked method names.
 */
public class RegionWorkerStopPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.client.regionworkerstop.";

    private static final String REGION_PKG = "zombie.iso.areas.isoregion.";

    private final String[][] hooks;

    private RegionWorkerStopPatch(String target, String[]... hooks) {
        super(target);
        this.hooks = hooks;
    }

    public static RegionWorkerStopPatch worker() {
        return new RegionWorkerStopPatch(
                REGION_PKG + "IsoRegionWorker",
                new String[] {"create", "RegionWorkerCreateAdvice"},
                new String[] {"stop", "RegionWorkerStopAdvice"});
    }

    public static RegionWorkerStopPatch applyJob() {
        return new RegionWorkerStopPatch(
                REGION_PKG + "jobs.JobApplyChanges",
                new String[] {"isSaveToDisk", "RegionSaveSkipAdvice"});
    }

    public static RegionWorkerStopPatch chunkJob() {
        return new RegionWorkerStopPatch(
                REGION_PKG + "jobs.JobChunkUpdate",
                new String[] {"readChunksPacket", "RegionWorkSkipAdvice"});
    }

    public static RegionWorkerStopPatch dataRoot() {
        return new RegionWorkerStopPatch(
                REGION_PKG + "data.DataRoot",
                new String[] {"processDirtyChunks", "RegionWorkSkipAdvice"});
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        for (String[] hook : hooks) {
            builder =
                    builder.visit(
                            Advice.to(typePool.describe(PKG + hook[1]).resolve(), locator)
                                    .on(ElementMatchers.named(hook[0])));
        }
        return builder;
    }
}
