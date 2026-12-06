package io.pzstorm.storm.advice.apop;

import java.util.ArrayList;
import net.bytebuddy.asm.Advice;
import zombie.characters.animals.VirtualAnimal;

/**
 * Replaces {@code AnimalCell.save()} with {@link ApopCellFiles#save}. A failed save leaves the cell
 * dirty, so the next save pass retries it.
 */
public class AnimalCellSaveAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean enter(
            @Advice.This Object cell,
            @Advice.FieldValue("loaded") boolean loaded,
            @Advice.FieldValue("x") int x,
            @Advice.FieldValue("y") int y,
            @Advice.FieldValue("chunks") Object[] chunks,
            @Advice.FieldValue(value = "saveRealAnimalHack", readOnly = false)
                    ArrayList<VirtualAnimal> hack,
            @Advice.FieldValue(value = "dataChanged", readOnly = false) boolean dataChanged) {
        if (hack == null) {
            hack = new ArrayList<>();
        }
        int result = ApopCellFiles.save(cell, loaded, x, y, chunks, hack);
        if (result == ApopCellFiles.VANILLA) {
            return false;
        }
        hack = null;
        if (result == ApopCellFiles.FAILED) {
            dataChanged = true;
        }
        return true;
    }
}
