package io.pzstorm.storm.advice.client.farbuildingrelight;

import io.pzstorm.storm.client.FarBuildingRelightGate;
import java.util.List;
import net.bytebuddy.asm.Advice;
import zombie.iso.LightingJNI;

/**
 * Exit advice for {@code WorldRegionToMetaGrid.clientProcessBuildings}. Runs the relight the patch
 * deferred, unless the rebuild re-stamped no loaded chunk.
 */
public class ClientProcessBuildingsExitAdvice {

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit(
            @Advice.FieldValue("updateChunks") List<?> updateChunks,
            @Advice.Thrown Throwable thrown) {
        if (FarBuildingRelightGate.shouldRelight(updateChunks, thrown)) {
            LightingJNI.buildingsChanged();
        }
    }
}
