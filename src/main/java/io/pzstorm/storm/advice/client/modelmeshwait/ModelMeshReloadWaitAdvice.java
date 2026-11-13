package io.pzstorm.storm.advice.client.modelmeshwait;

import net.bytebuddy.asm.Advice;
import zombie.network.GameClient;

/**
 * Hooks on {@code ModelManager.initAnimationMeshes(boolean)}. The entry hook queues the meshes
 * ahead of pending texture loads on both passes. The boot pass ({@code false}) already waits inside
 * the method, so only the reload pass needs the exit wait.
 */
public class ModelMeshReloadWaitAdvice {

    @Advice.OnMethodEnter
    public static void onEnter() {
        AnimationMeshLoadFirst.queue();
    }

    @Advice.OnMethodExit
    public static void onExit(@Advice.Argument(0) boolean reloading) {
        if (!reloading || !GameClient.client) {
            return;
        }
        ModelMeshReloadWait.waitForMeshes();
    }
}
