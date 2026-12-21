package io.pzstorm.launcher;

import java.nio.file.Path;

/** The client-only Vulkan renderer mod, which the launcher's option adds to {@link ClientMods}. */
public final class VulkanRenderer {

    public static final ClientMods.Entry MOD =
            new ClientMods.Entry("3849289731", "vulkan-renderer-b42");

    /** Starts the engine and locks the in-game option. Owned by the mod's {@code StormVulkan}. */
    public static final String ENGINE_PROPERTY = "storm.vulkan";

    private VulkanRenderer() {}

    /**
     * Whether to offer the renderer unasked. That takes a card the probe recommends, a Storm that
     * can load the mod, and a player who has neither turned it on nor answered the offer before.
     */
    public static boolean shouldOffer(LauncherConfig config, VulkanProbe.Result probe) {
        if (config.vulkanRenderer
                || config.vulkanRendererOffered
                || probe.status() != VulkanProbe.Status.RECOMMENDED) {
            return false;
        }
        Path bootstrapDir = config.resolveBootstrapDir(config.resolveGameDir());
        return bootstrapDir != null
                && ClientMods.blocker(StormInstallVersion.find(bootstrapDir)) == null;
    }
}
