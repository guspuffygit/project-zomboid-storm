package io.pzstorm.launcher;

/** The client-only Vulkan renderer mod, which the launcher's option adds to {@link ClientMods}. */
public final class VulkanRenderer {

    public static final ClientMods.Entry MOD =
            new ClientMods.Entry("3849289731", "vulkan-renderer-b42");

    /** Starts the engine and locks the in-game option. Owned by the mod's {@code StormVulkan}. */
    public static final String ENGINE_PROPERTY = "storm.vulkan";

    private VulkanRenderer() {}
}
