package io.pzstorm.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.launcher.ClientMods.Entry;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClientModsTest {

    @Test
    void aLineIsAWorkshopIdThenAModId() {
        assertEquals(new Entry("3000000001", "my-mod"), ClientMods.parse(" 3000000001  my-mod "));
        assertEquals(new Entry("3000000001", "my-mod"), ClientMods.parse("3000000001=my-mod"));
        assertEquals(new Entry("3000000001", "My Mod"), ClientMods.parse("3000000001 My Mod"));
        assertNull(ClientMods.parse("my-mod"));
        assertNull(ClientMods.parse("3000000001"));
        assertNull(ClientMods.parse("3000000001 a;b"));
    }

    @Test
    void theActiveListSkipsJunkAndRepeatsAndEndsWithTheRenderer() {
        LauncherConfig config = new LauncherConfig();
        config.clientMods.add("3000000001 my-mod");
        config.clientMods.add("junk");
        config.clientMods.add("3000000002 my-mod");
        config.clientMods.add(VulkanRenderer.MOD.line());
        assertEquals(
                List.of(new Entry("3000000001", "my-mod"), VulkanRenderer.MOD),
                ClientMods.active(config));

        config.vulkanRenderer = true;
        assertEquals(2, ClientMods.active(config).size());

        LauncherConfig rendererOnly = new LauncherConfig();
        assertEquals(List.of(), ClientMods.active(rendererOnly));
        rendererOnly.vulkanRenderer = true;
        assertEquals(List.of(VulkanRenderer.MOD), ClientMods.active(rendererOnly));
    }

    @Test
    void anOlderStormCannotLoadClientMods() {
        assertNull(ClientMods.blocker(null));
        assertNull(ClientMods.blocker(installed(ClientMods.MIN_STORM, false)));
        assertNull(ClientMods.blocker(installed("2.17.0", true)));
        assertTrue(ClientMods.blocker(installed("2.17.10", false)).contains("without them"));
    }

    private static StormInstallVersion.Installed installed(String storm, boolean snapshot) {
        return new StormInstallVersion.Installed("42.23.0", storm, snapshot, null);
    }
}
