package io.pzstorm.storm.advice.retainedtrees;

import gnu.trove.map.hash.TIntIntHashMap;
import java.util.ArrayList;
import net.bytebuddy.asm.Advice;
import zombie.core.textures.Texture;
import zombie.iso.objects.ObjectRenderEffects;

/** Exit advice for {@code FBORenderTrees.addTree}, after vanilla queued the tree. */
public class RetainedTreesAddTreeAdvice {

    @Advice.OnMethodExit
    @SuppressWarnings("rawtypes")
    public static void onExit(
            @Advice.FieldValue("trees") ArrayList trees,
            @Advice.FieldValue("depthDone") TIntIntHashMap depthDone,
            @Advice.FieldValue("s_treePool") Object treePool,
            @Advice.Argument(0) Texture texture,
            @Advice.Argument(1) Texture texture2,
            @Advice.Argument(2) float x,
            @Advice.Argument(3) float y,
            @Advice.Argument(4) float z,
            @Advice.Argument(5) float r,
            @Advice.Argument(6) float g,
            @Advice.Argument(7) float b,
            @Advice.Argument(8) float a,
            @Advice.Argument(9) ObjectRenderEffects ore,
            @Advice.Argument(10) boolean useStencil,
            @Advice.Argument(12) boolean transparent) {
        RetainedTrees.onAddTree(
                trees,
                depthDone,
                treePool,
                texture,
                texture2,
                x,
                y,
                z,
                r,
                g,
                b,
                a,
                ore,
                useStencil,
                transparent);
    }
}
