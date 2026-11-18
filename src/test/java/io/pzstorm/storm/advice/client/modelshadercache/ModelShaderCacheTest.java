package io.pzstorm.storm.advice.client.modelshadercache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class ModelShaderCacheTest {

    @Test
    void staticAndAnimatedShadersOfOneNameGetSeparateKeys() {
        assertNotEquals(
                ModelShaderCache.key("basicEffect", true),
                ModelShaderCache.key("basicEffect", false));
        assertEquals("s|vehicle", ModelShaderCache.key("vehicle", true));
    }

    @Test
    void missesAndBadInputFallThroughToVanilla() {
        assertNull(ModelShaderCache.get("neverResolved", true));
        assertNull(ModelShaderCache.get(null, true));

        ModelShaderCache.put("neverResolved", true, null);
        ModelShaderCache.put("neverResolved", true, "not a shader");

        assertNull(ModelShaderCache.get("neverResolved", true));
    }
}
