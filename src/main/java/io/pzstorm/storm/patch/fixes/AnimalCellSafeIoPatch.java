package io.pzstorm.storm.patch.fixes;

import static io.pzstorm.storm.logging.StormLogger.LOGGER;

import io.pzstorm.storm.core.StormClassTransformer;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;

/**
 * Makes {@code apop_x_y.bin} saves atomic and stops a failed load of an existing file from turning
 * into a wild respawn. See {@link io.pzstorm.storm.advice.apop.ApopCellFiles} for the behaviour.
 *
 * <p>Vanilla's {@code AnimalCell.save()} truncates the live file before serializing and catches
 * only {@code IOException}, so any other throw leaves a 0-byte file. A failed {@code load(String)}
 * returns {@code false}, which vanilla treats as "no save file" and answers with migration-zone
 * spawning, replacing the saved herd with wild animals at the next save.
 *
 * <p>Vanilla serializes into the 10 MB {@code SliceY.SliceBuffer} and reads a file back with one
 * read into the same-sized array, so a cell past 10 MB can neither save nor load. Storm retries the
 * save in bigger heap buffers and sizes the read buffer to the file.
 *
 * <p>Vanilla saves cells one by one, so an animal that crossed from cell A to cell B leaves A's
 * file before B's file holds it. A crash or a failed B save between the two loses it, and a
 * crossing that only B saves leaves a stale copy in A. {@link
 * io.pzstorm.storm.advice.apop.ApopAnimalTracker} keeps the animal in A's file until B's file holds
 * it and dedupes pen animals as files load.
 *
 * <p>PZ-update re-validation: {@code save()} and {@code load(String)} signatures, {@code
 * load(String)} still reading the whole file in one read into the slice buffer, the {@code x},
 * {@code y}, {@code loaded}, {@code dataChanged}, {@code chunks}, {@code saveRealAnimalHack} and
 * {@code animalListToReattach} fields, {@code releaseChunkIfEmpty(AnimalChunk)}, {@code
 * VirtualAnimal.animals}, {@code save(ByteBuffer)} still writing {@code saveRealAnimalHack}, and
 * {@code load()} still being the only caller that spawns on a {@code false} return.
 */
public class AnimalCellSafeIoPatch extends StormClassTransformer {

    private static final String PKG = "io.pzstorm.storm.advice.apop.";

    public AnimalCellSafeIoPatch() {
        super("zombie.characters.animals.AnimalCell");
    }

    @Override
    public byte[] transform(byte[] rawClass) {
        try {
            return super.transform(rawClass);
        } catch (Throwable t) {
            LOGGER.error("AnimalCellSafeIoPatch failed; apop saves and loads stay vanilla", t);
            return rawClass;
        }
    }

    @Override
    public DynamicType.Builder<Object> dynamicType(
            ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
        return builder.visit(
                        Advice.to(
                                        typePool.describe(PKG + "AnimalCellSaveAdvice").resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named("save")
                                                .and(ElementMatchers.takesArguments(0))
                                                .and(ElementMatchers.returns(void.class))))
                .visit(
                        Advice.to(
                                        typePool.describe(PKG + "AnimalCellLoadFileAdvice")
                                                .resolve(),
                                        locator)
                                .on(
                                        ElementMatchers.named("load")
                                                .and(
                                                        ElementMatchers.takesArguments(
                                                                String.class))));
    }
}
