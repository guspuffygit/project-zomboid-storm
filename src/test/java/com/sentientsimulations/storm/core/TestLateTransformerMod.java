package com.sentientsimulations.storm.core;

import io.pzstorm.storm.core.StormClassTransformer;
import io.pzstorm.storm.mod.ZomboidMod;
import java.util.List;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.pool.TypePool;

/** A test {@link ZomboidMod} whose transformer targets {@link #TARGET_CLASS}. */
public class TestLateTransformerMod implements ZomboidMod {

    public static final String TARGET_CLASS = "com.sentientsimulations.storm.core.TestLateTarget";

    public static class LateTransformer extends StormClassTransformer {

        public LateTransformer() {
            super(TARGET_CLASS);
        }

        @Override
        public DynamicType.Builder<Object> dynamicType(
                ClassFileLocator locator, TypePool typePool, DynamicType.Builder<Object> builder) {
            return builder;
        }
    }

    @Override
    public void registerEventHandlers() {}

    @Override
    public List<StormClassTransformer> getClassTransformers() {
        return List.of(new LateTransformer());
    }
}
