package io.pzstorm.storm.advice.apop;

import java.util.ArrayList;
import net.bytebuddy.asm.Advice;

/**
 * Exit advice on {@code AnimalCell.load(String)}. A failed load of an existing file goes to {@link
 * ApopCellFiles#onLoadFailed} and then reports success, so {@code AnimalCell.load()} does not spawn
 * wild animals over a cell whose saved animals are still on disk.
 */
public class AnimalCellLoadFileAdvice {

    @Advice.OnMethodExit
    public static void exit(
            @Advice.Argument(0) String fileName,
            @Advice.Return(readOnly = false) boolean loaded,
            @Advice.FieldValue("x") int x,
            @Advice.FieldValue("y") int y,
            @Advice.FieldValue("chunks") Object[] chunks,
            @Advice.FieldValue(value = "animalListToReattach", readOnly = false)
                    ArrayList<?> animalListToReattach) {
        if (!loaded && ApopCellFiles.onLoadFailed(fileName, x, y, chunks)) {
            animalListToReattach = null;
            loaded = true;
        }
    }
}
