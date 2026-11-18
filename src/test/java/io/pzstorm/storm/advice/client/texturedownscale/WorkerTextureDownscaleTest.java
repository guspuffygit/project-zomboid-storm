package io.pzstorm.storm.advice.client.texturedownscale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import zombie.core.textures.ImageData;

class WorkerTextureDownscaleTest {

    @Test
    void imageWithinTheLimitIsReturnedUntouched() {
        ImageData data = new ImageData(64, 64);

        assertSame(data, WorkerTextureDownscale.shrink(data, 64));
        data.dispose();
    }

    @Test
    void oversizedImageIsHalvedUntilItFits() {
        ImageData data = new ImageData(256, 128);

        ImageData shrunk = WorkerTextureDownscale.shrink(data, 64);

        assertNotSame(data, shrunk);
        assertEquals(64, shrunk.getWidth());
        assertEquals(32, shrunk.getHeight());
        assertTrue(shrunk.alphaPaddingDone);
        assertNull(data.data);
        assertSame(shrunk, WorkerTextureDownscale.shrink(shrunk, 64));
        shrunk.dispose();
    }

    @Test
    void pathWithoutRememberedFlagsPassesThrough() {
        Object result = new Object();

        assertSame(result, WorkerTextureDownscale.shrink("never/started.png", result));
        assertNull(WorkerTextureDownscale.shrink("never/started.png", null));
    }
}
