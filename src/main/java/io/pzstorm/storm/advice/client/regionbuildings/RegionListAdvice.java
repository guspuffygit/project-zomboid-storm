package io.pzstorm.storm.advice.client.regionbuildings;

import java.util.ArrayList;
import net.bytebuddy.asm.Advice;

/** Constructor advice for {@code WorldRegionToMetaGrid}. */
public class RegionListAdvice {

    @Advice.OnMethodExit
    public static void onExit(
            @Advice.FieldValue(value = "allWorldRegions", readOnly = false)
                    ArrayList allWorldRegions) {
        allWorldRegions = new IndexedRegionList();
    }
}
