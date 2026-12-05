package io.pzstorm.storm.advice.apop;

import net.bytebuddy.asm.Advice;

/** Replaces {@code AnimalCell.save()} with {@link ApopCellFiles#save}. */
public class AnimalCellSaveAdvice {

    @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
    public static boolean enter(
            @Advice.This Object cell,
            @Advice.FieldValue("loaded") boolean loaded,
            @Advice.FieldValue("x") int x,
            @Advice.FieldValue("y") int y,
            @Advice.FieldValue(value = "dataChanged", readOnly = false) boolean dataChanged) {
        int result = ApopCellFiles.save(cell, loaded, x, y);
        if (result == ApopCellFiles.FAILED) {
            dataChanged = true;
        }
        return result != ApopCellFiles.VANILLA;
    }
}
