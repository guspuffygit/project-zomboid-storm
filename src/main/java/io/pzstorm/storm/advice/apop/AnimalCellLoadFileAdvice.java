package io.pzstorm.storm.advice.apop;

import java.util.ArrayList;
import net.bytebuddy.asm.Advice;

/**
 * Advice on {@code AnimalCell.load(String)}. Entry sizes the per-thread read buffer to a file
 * larger than 10 MB. A file that loads goes to {@link ApopAnimalTracker#loaded}, which dedupes its
 * animals and marks the cell dirty when it dropped a stale copy or re-id'd an animal. A failed load
 * of an existing file goes to {@link ApopCellFiles#onLoadFailed} and then reports success, so
 * {@code AnimalCell.load()} does not spawn wild animals over a cell whose saved animals are still
 * on disk.
 */
public class AnimalCellLoadFileAdvice {

    @Advice.OnMethodEnter
    public static void enter(@Advice.Argument(0) String fileName) {
        ApopCellFiles.beforeLoad(fileName);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void exit(
            @Advice.This Object cell,
            @Advice.Argument(0) String fileName,
            @Advice.Return(readOnly = false) boolean loaded,
            @Advice.Thrown Throwable thrown,
            @Advice.FieldValue("x") int x,
            @Advice.FieldValue("y") int y,
            @Advice.FieldValue("chunks") Object[] chunks,
            @Advice.FieldValue(value = "animalListToReattach", readOnly = false)
                    ArrayList<?> animalListToReattach,
            @Advice.FieldValue(value = "dataChanged", readOnly = false) boolean dataChanged) {
        ApopCellFiles.afterLoad();
        ApopAnimalTracker.seen(cell, x, y);
        if (thrown != null) {
            return;
        }
        if (loaded) {
            if (ApopAnimalTracker.loaded(cell, x, y, chunks)) {
                dataChanged = true;
            }
        } else if (ApopCellFiles.onLoadFailed(fileName, x, y, chunks)) {
            animalListToReattach = null;
            loaded = true;
        }
    }
}
