package io.pzstorm.storm.advice.client.texturecompress;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pzstorm.storm.UnitTest;
import org.junit.jupiter.api.Test;

/** Verifies which OpenGL vendor and renderer strings count as an AMD card. */
class StormTextureCompressVendorTest implements UnitTest {

    @Test
    void amdDriversAreDetected() {
        assertTrue(StormTextureCompress.isAmd("ATI Technologies Inc.", "AMD Radeon RX 6800 XT"));
        assertTrue(StormTextureCompress.isAmd("ATI Technologies Inc.", null));
        assertTrue(StormTextureCompress.isAmd("AMD", "AMD Custom GPU 0405 (radeonsi, vangogh)"));
        assertTrue(StormTextureCompress.isAmd("Advanced Micro Devices, Inc.", ""));
        assertTrue(StormTextureCompress.isAmd("X.Org", "AMD Radeon RX 580 Series (polaris10)"));
        assertTrue(StormTextureCompress.isAmd(null, "Radeon RX 570 Series"));
    }

    @Test
    void otherDriversAreNot() {
        assertFalse(
                StormTextureCompress.isAmd(
                        "NVIDIA Corporation", "NVIDIA GeForce RTX 5090/PCIe/SSE2"));
        assertFalse(StormTextureCompress.isAmd("Intel", "Intel(R) UHD Graphics 630"));
        assertFalse(StormTextureCompress.isAmd("Apple", "Apple M1 Pro"));
        assertFalse(StormTextureCompress.isAmd(null, null));
    }
}
