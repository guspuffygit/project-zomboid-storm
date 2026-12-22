package io.pzstorm.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.launcher.VulkanProbe.Result;
import io.pzstorm.launcher.VulkanProbe.Status;
import java.util.List;
import org.junit.jupiter.api.Test;

class VulkanProbeTest {

    private static final int API_1_2 = (1 << 22) | (2 << 12);
    private static final int API_1_4 = (1 << 22) | (4 << 12) | 303;
    private static final long GB = 1L << 30;

    private static String gpu(int api, int type, long bytes, String name) {
        return "gpu\t" + api + "\t" + type + "\t" + bytes + "\t" + name;
    }

    @Test
    void aDiscreteCardWithEightGigabytesIsRecommended() {
        Result result =
                VulkanProbe.judge(
                        List.of(
                                gpu(API_1_4, 1, 512L << 20, "Integrated"),
                                gpu(API_1_4, 2, 8 * GB - (64L << 20), "Big Card"),
                                "done"));
        assertEquals(Status.RECOMMENDED, result.status());
        assertEquals("Big Card", result.gpu().name());
        assertTrue(result.allowsRenderer());
    }

    @Test
    void anIntegratedOrSmallCardIsSupportedOnly() {
        assertEquals(
                Status.SUPPORTED,
                VulkanProbe.judge(List.of(gpu(API_1_4, 1, 16 * GB, "Integrated"), "done"))
                        .status());
        assertEquals(
                Status.SUPPORTED,
                VulkanProbe.judge(List.of(gpu(API_1_4, 2, 6 * GB, "Small"), "done")).status());
    }

    @Test
    void aCardBelowVulkanOneThreeIsRefused() {
        Result result = VulkanProbe.judge(List.of(gpu(API_1_2, 2, 8 * GB, "Old Card"), "done"));
        assertEquals(Status.UNSUPPORTED, result.status());
        assertFalse(result.allowsRenderer());
        assertTrue(VulkanProbe.describe(result).contains("Old Card (Vulkan 1.2, 8 GB)"));
    }

    @Test
    void aSoftwareDeviceDoesNotCount() {
        assertEquals(
                Status.UNSUPPORTED,
                VulkanProbe.judge(List.of(gpu(API_1_4, 4, 8 * GB, "llvmpipe"), "done")).status());
    }

    @Test
    void aUsableCardBeatsAnOlderOneWithMoreMemory() {
        Result result =
                VulkanProbe.judge(
                        List.of(
                                gpu(API_1_2, 2, 8 * GB, "Old Card"),
                                gpu(API_1_4, 1, GB, "Integrated"),
                                "done"));
        assertEquals("Integrated", result.gpu().name());
    }

    @Test
    void noLoaderOrNoDeviceMeansNoVulkan() {
        assertEquals(Status.NO_VULKAN, VulkanProbe.judge(List.of("no-vulkan")).status());
        assertEquals(Status.NO_VULKAN, VulkanProbe.judge(List.of("done")).status());
    }

    @Test
    void aChildThatDiedLeavesTheChoiceToThePlayer() {
        Result result = VulkanProbe.judge(List.of(gpu(API_1_4, 2, 8 * GB, "Card")));
        assertEquals(Status.UNKNOWN, result.status());
        assertTrue(result.allowsRenderer());
        assertEquals(Status.UNKNOWN, VulkanProbe.judge(null).status());
    }

    @Test
    void junkLinesAreSkipped() {
        assertNull(VulkanProbe.parseGpu("gpu\tnope\t2\t1\tCard"));
        assertNull(VulkanProbe.parseGpu("WARNING: something"));
        assertEquals("A Card", VulkanProbe.parseGpu(gpu(API_1_4, 2, GB, "A Card")).name());
    }

    @Test
    void platformsFollowTheEngine() {
        assertNull(VulkanProbe.platformResult("windows-x64"));
        assertNull(VulkanProbe.platformResult("linux-x64"));
        assertEquals(Status.SUPPORTED, VulkanProbe.platformResult("macos-arm64").status());
        assertEquals(Status.UNSUPPORTED_PLATFORM, VulkanProbe.platformResult("macos-x64").status());
    }
}
